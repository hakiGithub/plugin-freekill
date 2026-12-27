package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkConsoleService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 控制台接口（菜单 /console）+ 插件信息接口
 *
 * <p>命令下发前的三道校验（顺序即防线）：
 * <ol>
 *   <li>{@code FkCommandGuard.requireSingleLineCommand}：单行、无控制字符；
 *       换行是唯一能"造出第二条命令"的字符，<b>必须</b>拦；</li>
 *   <li>{@code FkCommandGuard.isAllowedConsoleCommand}：动词必须在白名单内。
 *       故意<b>不含</b> {@code quit}/{@code crash}——关服走平台的实例生命周期；</li>
 *   <li>{@code FkConsoleService.exec} 里再断言一次单行 + POSIX 单引号转义。</li>
 * </ol>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/console")
@RequiredArgsConstructor
public class FkConsoleController {

    private final FkConsoleService consoleService;

    /** 执行一条控制台命令 */
    @PostMapping
    public Result<FkConsoleService.ConsoleEntry> execute(@PathVariable long instanceId,
                                                         @RequestBody ExecuteRequest request) {
        if (request == null || request.getCommand() == null || request.getCommand().isBlank()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        String output = consoleService.execute(instanceId, request.getCommand());
        return Result.success(new FkConsoleService.ConsoleEntry(
                System.currentTimeMillis(), request.getCommand().strip(), output, false));
    }

    /** 命令历史（最新在前） */
    @GetMapping("/history")
    public Result<List<FkConsoleService.ConsoleEntry>> history(@PathVariable long instanceId,
                                                               @RequestParam(defaultValue = "50") int limit) {
        return Result.success(consoleService.history(instanceId, limit));
    }

    /**
     * 控制台通道自检。
     * <p>
     * 下发 {@code help} 看有无响应：失败几乎总是因为 compose 漏了
     * {@code tty: true} / {@code stdin_open: true}，或容器没在跑（风险 R2）。
     */
    @GetMapping("/test")
    public Result<FkConsoleService.ChannelStatus> test(@PathVariable long instanceId) {
        return Result.success(consoleService.testConnection(instanceId));
    }

    /** 命令执行请求体 */
    @Data
    public static class ExecuteRequest {
        private String command;
    }
}
