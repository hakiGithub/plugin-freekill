package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.util.Map;

/**
 * UDP {@code fkGetDetail} 查询服务
 *
 * <h3>这是全项目最划算的接入点</h3>
 * 官方内建、无需鉴权、无副作用、成本≈0，一行 socket 就能拿到
 * 「在线人数 / 容量 / 最低客户端版本 / 描述 / 图标」。TCP 与 UDP <b>共用 9527</b>。
 *
 * <h3>为什么是 UDP 直连，而不是 SSH 隧道</h3>
 * 宿主机上的 9527/udp 由 compose 端口映射暴露，平台直接向
 * {@code hostIp:port} 发 UDP 即可（与游戏客户端走同一条通道）。
 * <b>SSH 本地端口转发只承载 TCP</b>（{@code ssh -L} 没有 UDP 对应物），
 * 曾经尝试「开 SSH 隧道再向本地回环端口发 UDP」的方案在真机 E2E 中必然超时——
 * 本地端口上根本没有 UDP 监听者。因此本服务不再依赖 {@code SshTunnelService}。
 *
 * <p><b>可达性前提</b>：平台所在机器能访问主机的查询端口（UDP）。这与「平台能用 SSH 连上主机」
 * 是两个独立条件；若主机防火墙只放行 TCP，UDP 查询会降级为「未知」而不是报错。
 * 排障可用 {@code GET /api/plugin/freekill/instances/{id}/udp/probe?host=...&port=...} 直连验证。
 *
 * <h3>失败降级</h3>
 * 任何异常（超时、端口不可达、容器没起）都返回 {@link FkDetailParser.Detail#unavailable}，
 * <b>不抛到上层</b>：在线人数是"锦上添花"的数据，不能因为它让整个仪表盘 500。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkQueryService {

    /** UDP 接收缓冲：协议响应很小（<1KB），留足余量 */
    private static final int RECEIVE_BUFFER = 8 * 1024;

    private final InstanceQueryService instanceQueryService;

    public FkQueryService(InstanceQueryService instanceQueryService) {
        this.instanceQueryService = instanceQueryService;
    }

    /**
     * 查询实例的服务器详情。
     *
     * @param instanceId 实例 ID
     * @return 解析结果；不可达时 {@code available()==false}
     */
    public FkDetailParser.Detail queryDetail(long instanceId) {
        InstanceVO vo;
        try {
            vo = instanceQueryService.getInstanceById(instanceId);
        } catch (RuntimeException e) {
            return FkDetailParser.Detail.unavailable("实例查询失败: " + e.getMessage(), 0);
        }
        if (vo == null) {
            return FkDetailParser.Detail.unavailable("实例不存在: " + instanceId, 0);
        }
        String host = vo.getHostIp();
        if (host == null || host.isBlank()) {
            return FkDetailParser.Detail.unavailable("实例缺少主机地址，无法进行 UDP 查询", 0);
        }
        int port = resolvePort(vo);
        try {
            byte[] response = sendAndReceive(host.strip(), port, FkDetailParser.buildRequest());
            FkDetailParser.Detail detail = FkDetailParser.parse(response);
            if (!detail.available()) {
                log.debug("FreeKill UDP 查询返回不可信数据: instanceId={}, reason={}",
                        instanceId, detail.warning());
            }
            return detail;
        } catch (RuntimeException e) {
            log.debug("FreeKill UDP 查询失败: instanceId={}, err={}", instanceId, e.getMessage());
            return FkDetailParser.Detail.unavailable("UDP 查询失败: " + e.getMessage(), 0);
        }
    }

    /**
     * 在线人数（失败返回 null 表示「未知」，调用方据此降级而不是当成 0）。
     *
     * @param instanceId 实例 ID
     * @return 在线人数；不可知返回 null
     */
    public Integer queryOnlinePlayers(long instanceId) {
        FkDetailParser.Detail detail = queryDetail(instanceId);
        return detail.available() ? detail.onlinePlayers() : null;
    }

    /**
     * 直接向指定 host:port 发一次 UDP 探测（不开隧道，用于宿主机本机或直连场景）。
     *
     * @param host 目标主机
     * @param port 目标端口
     * @return 解析结果
     */
    public FkDetailParser.Detail queryDirect(String host, int port) {
        try {
            byte[] response = sendAndReceive(host, port, FkDetailParser.buildRequest());
            return FkDetailParser.parse(response);
        } catch (RuntimeException e) {
            return FkDetailParser.Detail.unavailable("UDP 直连查询失败: " + e.getMessage(), 0);
        }
    }

    /**
     * 解析实例端口：{@code portConfig.game} → {@code configInfo.PORT} → 默认 9527。
     * <p>
     * 与 {@code FreekillDeployConfig} 的变量名 {@code PORT} 对齐；老实例可能只有
     * {@code portConfig}（平台统一端口声明）。非法值一律回落默认端口并记录——
     * 服务端对非法端口是静默随机（R9），这里必须自己兜住。
     *
     * @param vo 实例
     * @return 端口号
     */
    public int resolvePort(InstanceVO vo) {
        Integer fromPortConfig = null;
        Map<String, Object> portConfig = vo.getPortConfig();
        if (portConfig != null) {
            for (String key : new String[]{"game", "port", "tcp", "udp"}) {
                fromPortConfig = asPort(portConfig.get(key));
                if (fromPortConfig != null) {
                    break;
                }
            }
        }
        if (fromPortConfig == null) {
            Map<String, Object> configInfo = vo.getConfigInfo();
            if (configInfo != null) {
                fromPortConfig = asPort(configInfo.get("PORT"));
                if (fromPortConfig == null) {
                    fromPortConfig = asPort(configInfo.get("port"));
                }
            }
        }
        if (fromPortConfig == null || fromPortConfig < FreekillConstants.MIN_PORT
                || fromPortConfig > FreekillConstants.MAX_PORT) {
            if (fromPortConfig != null) {
                log.warn("FreeKill 实例 {} 端口配置非法 ({}), 回落默认 {}", vo.getId(), fromPortConfig,
                        FreekillConstants.DEFAULT_PORT);
            }
            return FreekillConstants.DEFAULT_PORT;
        }
        return fromPortConfig;
    }

    /**
     * 发 UDP 并等一个响应包。
     *
     * @param host    目标主机（实例所属主机的地址）
     * @param port    目标端口（实例的 game/query 端口，TCP/UDP 共用）
     * @param payload 载荷
     * @return 响应字节
     */
    byte[] sendAndReceive(String host, int port, byte[] payload) {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(FreekillConstants.UDP_QUERY_TIMEOUT_MS);
            InetAddress address = InetAddress.getByName(host);
            socket.send(new DatagramPacket(payload, payload.length, new InetSocketAddress(address, port)));
            byte[] buffer = new byte[RECEIVE_BUFFER];
            DatagramPacket response = new DatagramPacket(buffer, buffer.length);
            socket.receive(response);
            byte[] data = new byte[response.getLength()];
            System.arraycopy(response.getData(), response.getOffset(), data, 0, response.getLength());
            return data;
        } catch (SocketTimeoutException e) {
            throw new IllegalStateException("UDP 查询超时（" + FreekillConstants.UDP_QUERY_TIMEOUT_MS
                    + "ms）：请确认 compose 里映射了 \"port:9527/udp\"，且实例正在运行", e);
        } catch (Exception e) {
            throw new IllegalStateException("UDP 查询异常: " + e.getMessage(), e);
        }
    }

    private static Integer asPort(Object raw) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        if (raw instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.strip());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

}
