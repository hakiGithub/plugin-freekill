package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.extension.InstanceDynamicInfo;
import com.gameplatform.plugin.extension.InstanceInfoProvider;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 实例动态信息提供者（ADR-0017）：在线人数 / 容量
 *
 * <h3>数据来源：UDP {@code fkGetDetail}</h3>
 * 这是全项目最划算的接入点——官方内建、无鉴权、无副作用，一个相位差不到 1ms 的 UDP
 * 往返就能拿到在线人数和容量。替代方案都更差：
 * <ul>
 *   <li>{@code lsplayer} 数行：要经过一整条 docker attach + readline 链路，慢两个数量级；</li>
 *   <li>HTTP {@code /api/lsroom}：端口硬编码、无鉴权、社区镜像不暴露。</li>
 * </ul>
 *
 * <h3>失败降级</h3>
 * 返回 {@code null} 表示「本次不可知」——主应用会用库中存量值兜底，<b>不落库</b>。
 * <b>绝不返回 0</b>：0 和「查不到」在运维上是完全不同的信号，
 * 混为一谈会让「服务器挂了」看起来像「今天没人玩」。
 *
 * <h3>预算</h3>
 * 主应用对实例列表场景有整体查询预算（默认 3s）并做 15s TTL 缓存，
 * 本实现的 UDP 超时是 2s，留足余量；跨网络首次查询可能较慢，此时会被预算截断并降级，
 * 下一次缓存失效后会成功。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Component
public class FkInstanceInfoProvider implements InstanceInfoProvider {

    private final FkQueryService queryService;

    public FkInstanceInfoProvider(FkQueryService queryService) {
        this.queryService = queryService;
    }

    @Override
    public InstanceDynamicInfo getInstanceInfo(long instanceId) {
        FkDetailParser.Detail detail = queryService.queryDetail(instanceId);
        if (!detail.available() || detail.onlinePlayers() == null) {
            // 降级：交给主应用用存量值，不落库
            log.debug("FreeKill 实例 {} 动态信息不可知: {}", instanceId, detail.warning());
            return null;
        }
        Map<String, Object> extras = new LinkedHashMap<>();
        extras.put("source", "udp-fkGetDetail");
        if (detail.minClientVersion() != null) {
            extras.put("minClientVersion", detail.minClientVersion());
            // 版本强绑定（风险 R6）：升级服务端后旧客户端连不上，前端据此提示
            extras.put("clientVersionHint",
                    "服务端要求客户端版本 " + detail.minClientVersion() + " 及以上，旧版客户端会握手失败");
        }
        if (detail.description() != null) {
            extras.put("description", detail.description());
        }
        if (detail.iconUrl() != null) {
            extras.put("iconUrl", detail.iconUrl());
        }
        if (detail.warning() != null) {
            extras.put("warning", detail.warning());
        }
        extras.put("udpElementCount", detail.elementCount());
        return new InstanceDynamicInfo(detail.onlinePlayers(), detail.capacity(), extras);
    }
}
