package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkDashboardService;
import com.gameplatform.plugin.freekill.service.FkDetailParser;
import com.gameplatform.plugin.freekill.service.FkPackageService;
import com.gameplatform.plugin.freekill.service.FkQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件信息与排障接口（各页面共用的静态元数据）
 * <p>
 * 提示文案（版本强绑定、镜像滞后、拓展包踢人影响）由<b>后端产出</b>而不是前端硬编码：
 * 它们是"关于 FreeKill 这个软件的事实"，应该跟着插件版本走。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX)
@RequiredArgsConstructor
public class FkInfoController {

    private final FkQueryService queryService;
    private final FkDashboardService dashboardService;

    /** 插件信息：通信路线、常驻提示、必装拓展包、拓展包操作影响、端口约束 */
    @GetMapping("/info")
    public Result<Map<String, Object>> info() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("gameCode", FreekillConstants.GAME_CODE);
        data.put("gameName", "新月杀");
        data.put("pluginVersion", "1.0.0");
        data.put("serverPort", FreekillConstants.DEFAULT_PORT);
        data.put("prompt", FreekillConstants.CONSOLE_PROMPT);

        Map<String, Object> channels = new LinkedHashMap<>();
        channels.put("udp", "UDP fkGetDetail（在线人数/容量/客户端版本要求），超时 2s，失败降级为「未知」");
        channels.put("console", "控制台 stdin（宿主机 script + docker attach 容器主 pty），需要 tty + stdin_open");
        channels.put("config", "freekill.server.config.json + reloadconf 热重载");
        channels.put("logs", "freekill.log（30MB×5 滚动）+ 容器 stdout（崩溃栈只在这里）");
        data.put("channels", channels);

        data.put("notices", dashboardService.notices());
        data.put("packageRefreshImpact", FkPackageService.refreshImpact());
        data.put("requiredPacks", FkPackageService.REQUIRED_PACKS);
        data.put("udpTimeoutMs", FreekillConstants.UDP_QUERY_TIMEOUT_MS);
        data.put("portRange", Map.of("min", FreekillConstants.MIN_PORT, "max", FreekillConstants.MAX_PORT));
        data.put("portHint",
                "FreeKill 对 -p 的非法值（<1024 或 >65535）不报错而是随机选端口，部署向导已拦截非法值");
        return Result.success(data);
    }

    /**
     * 直接探测指定 host:port 的 UDP 详情（排障用，不开 SSH 隧道）。
     * <p>
     * 典型场景：怀疑「端口没映射 UDP」时，在平台宿主机上直连一次即可区分
     * 「服务端没在监听」和「compose 没映射 UDP」。
     *
     * @param host 目标主机（仅允许域名/点分 IP 字符）
     * @param port 目标端口
     * @return 详情
     */
    @GetMapping("/udp/probe")
    public Result<Map<String, Object>> probe(@RequestParam String host,
                                             @RequestParam(defaultValue = "9527") int port) {
        if (host == null || host.isBlank() || !host.matches("^[A-Za-z0-9.\\-]{1,253}$")) {
            throw new IllegalArgumentException("host 不合法");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port 必须在 1–65535 之间");
        }
        FkDetailParser.Detail detail = queryService.queryDirect(host, port);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("available", detail.available());
        data.put("onlinePlayers", detail.onlinePlayers());
        data.put("capacity", detail.capacity());
        data.put("minClientVersion", detail.minClientVersion());
        data.put("description", detail.description());
        data.put("iconUrl", detail.iconUrl());
        data.put("elementCount", detail.elementCount());
        data.put("warning", detail.warning());
        return Result.success(data);
    }
}
