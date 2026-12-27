package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 仪表盘聚合服务
 *
 * <h3>数据面分层（每层独立容错，互不牵连）</h3>
 * <table>
 *   <tr><th>卡片</th><th>来源</th><th>失败时</th></tr>
 *   <tr><td>运行状态/实例信息</td><td>宿主 {@code InstanceQueryService}</td><td>statusError</td></tr>
 *   <tr><td>在线人数 / 容量 / 客户端版本要求 / 描述 / 图标</td>
 *       <td>UDP {@code fkGetDetail}</td><td>unknown=true，<b>不显示 0</b></td></tr>
 *   <tr><td>玩家数 / 房间数</td><td>{@code lsplayer} / {@code lsroom}（控制台）</td>
 *       <td>unknown=true，<b>不显示 0</b></td></tr>
 *   <tr><td>控制台通道可用性</td><td>{@code help} 探测</td><td>ok=false + 排查提示</td></tr>
 * </table>
 * 单卡片失败不影响整页：这是有意的——运维最怕「一个卡片挂了整页白屏，什么都看不到」。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkDashboardService {

    private final InstanceQueryService instanceQueryService;
    private final FkQueryService queryService;
    private final FkConsoleService consoleService;
    private final FkPlayerService playerService;
    private final FkRoomService roomService;

    public FkDashboardService(InstanceQueryService instanceQueryService, FkQueryService queryService,
                              FkConsoleService consoleService, FkPlayerService playerService,
                              FkRoomService roomService) {
        this.instanceQueryService = instanceQueryService;
        this.queryService = queryService;
        this.consoleService = consoleService;
        this.playerService = playerService;
        this.roomService = roomService;
    }

    /**
     * 仪表盘数据。
     *
     * @param instanceId 实例 ID
     * @param deep       是否做控制台探测（玩家/房间/通道自检）。false 时只走廉价的
 *                   实例状态 + UDP，避免每次页面轮询都发三条控制台命令（每次 attach 约 0.6s）
     * @return 分片数据
     */
    public Map<String, Object> dashboard(long instanceId, boolean deep) {
        Map<String, Object> data = new LinkedHashMap<>();

        // ---------- 1. 实例状态（宿主数据面） ----------
        try {
            InstanceVO vo = instanceQueryService.getInstanceStatus(instanceId);
            if (vo != null) {
                data.put("instanceName", vo.getInstanceName());
                data.put("runStatus", vo.getRunStatus());
                data.put("runStatusDesc", vo.getRunStatusDesc());
                data.put("hostId", vo.getHostId());
                data.put("hostName", vo.getHostName());
                data.put("deployType", vo.getDeployType());
                data.put("port", resolvePortOf(vo));
            }
        } catch (RuntimeException e) {
            data.put("statusError", e.getMessage());
        }

        // ---------- 2. UDP 详情（在线人数/容量/版本要求） ----------
        FkDetailParser.Detail detail = queryService.queryDetail(instanceId);
        Map<String, Object> udp = new LinkedHashMap<>();
        udp.put("available", detail.available());
        udp.put("onlinePlayers", detail.available() ? detail.onlinePlayers() : null);
        udp.put("capacity", detail.available() ? detail.capacity() : null);
        udp.put("minClientVersion", detail.minClientVersion());
        udp.put("description", detail.description());
        udp.put("iconUrl", detail.iconUrl());
        udp.put("warning", detail.warning());
        data.put("udp", udp);

        // ---------- 3. 控制台面（可选，deep 才查） ----------
        if (deep) {
            try {
                data.put("players", playerService.overview(instanceId));
            } catch (RuntimeException e) {
                data.put("players", Map.of("unknown", true, "online", List.of(),
                        "warning", "读取在线玩家失败: " + e.getMessage()));
            }
            try {
                data.put("rooms", roomService.overview(instanceId));
            } catch (RuntimeException e) {
                data.put("rooms", Map.of("unknown", true, "rooms", List.of(),
                        "warning", "读取房间列表失败: " + e.getMessage()));
            }
            data.put("console", consoleService.testConnection(instanceId));
        }

        // ---------- 4. 静态提示（版本强绑定 / 镜像滞后 / 端口坑） ----------
        data.put("notices", notices());
        return data;
    }

    /**
     * 仪表盘常驻提示卡片（版本强绑定、镜像滞后、端口坑、拓展包踢人）。
     *
     * <p>这些提示是<b>后端产出</b>而不是前端硬编码：它们是"关于 FreeKill 这个软件的事实"，
     * 跟着插件版本走，前端只负责渲染。
     *
     * @return 提示列表
     */
    public static List<Map<String, Object>> notices() {
        List<Map<String, Object>> list = new ArrayList<>();

        Map<String, Object> version = new LinkedHashMap<>();
        version.put("level", "warning");
        version.put("title", "服务端与客户端版本强绑定");
        version.put("message", "服务端在握手阶段用 semver 区间硬校验客户端版本，不匹配直接下发错误并断线。"
                + "升级服务端后，旧版客户端全部连不上，必须先通知玩家升级客户端。"
                + "当前要求的最低客户端版本见上方「客户端版本要求」。");
        list.add(version);

        Map<String, Object> image = new LinkedHashMap<>();
        image.put("level", "info");
        image.put("title", "社区 Docker 镜像滞后于上游");
        image.put("message", "官方不提供 Docker 镜像（distro/docker/Dockerfile 只有一行「留作习题」）。"
                + "社区镜像 firfe/freekill 停在 0.1.14，上游已到 0.1.17："
                + "镜像版没有 0.1.16+ 的内建 Admin HTTP API，也不含上游最新修复。"
                + "需要跟上游请自建镜像（官方静态包仅 5MB）。");
        list.add(image);

        Map<String, Object> udp = new LinkedHashMap<>();
        udp.put("level", "info");
        udp.put("title", "UDP 端口必须单独映射");
        udp.put("message", "社区推荐的 compose 只写了 9527:9527（只映射 TCP），"
                + "而在线人数只能通过 UDP 的 fkGetDetail 查询。"
                + "本插件的部署模板同时映射了 TCP 与 UDP，"
                + "若你手工改过 compose，请确认保留了 \"<端口>:9527/udp\"。");
        list.add(udp);

        Map<String, Object> packages = new LinkedHashMap<>();
        packages.put("level", "warning");
        packages.put("title", "拓展包操作会踢人");
        packages.put("message", "安装/删除/启用/禁用/升级拓展包都会触发服务端重算包清单 md5，"
                + "所有「未开始」房间的玩家会被立即踢出。请在低峰期操作。");
        list.add(packages);

        return list;
    }

    private int resolvePortOf(InstanceVO vo) {
        try {
            return queryService.resolvePort(vo);
        } catch (RuntimeException e) {
            return FreekillConstants.DEFAULT_PORT;
        }
    }
}
