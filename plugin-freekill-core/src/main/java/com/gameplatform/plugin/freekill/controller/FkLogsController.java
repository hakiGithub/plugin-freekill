package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkLogService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 日志接口（菜单 /logs）
 *
 * <p>两个数据源必须分开看：
 * <ul>
 *   <li>{@code freekill.log}：应用日志（登录/登出/封禁/版本不匹配），30MB×5 滚动；</li>
 *   <li><b>容器 stdout</b>：C++ 段错误等崩溃栈<b>只在这里</b>，不会进 freekill.log。</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/logs")
@RequiredArgsConstructor
public class FkLogsController {

    private final FkLogService logService;

    /** 应用日志（{@code freekill.log} 末尾 N 行，可选关键字过滤） */
    @GetMapping
    public Result<Map<String, Object>> appLog(@PathVariable long instanceId,
                                             @RequestParam(defaultValue = "300") int lines,
                                             @RequestParam(required = false) String keyword) {
        return Result.success(logService.readAppLog(instanceId, lines, keyword));
    }

    /** 容器日志（{@code docker logs}，崩溃栈只在这里） */
    @GetMapping("/container")
    public Result<Map<String, Object>> containerLog(@PathVariable long instanceId,
                                                   @RequestParam(defaultValue = "300") int lines) {
        return Result.success(logService.readContainerLog(instanceId, lines));
    }

    /** 日志文件清单（含滚动备份与大小） */
    @GetMapping("/files")
    public Result<List<Map<String, Object>>> files(@PathVariable long instanceId) {
        return Result.success(logService.listLogFiles(instanceId));
    }

    /**
     * 从应用日志里提取结构化事件（登录/登出/重连/断线/临时封禁/启动/版本不匹配）。
     * <p>
     * <b>房间创建/销毁、玩家进出房间没有日志事件</b>，这些只能靠 {@code lsroom} 轮询。
     */
    @GetMapping("/events")
    public Result<List<Map<String, Object>>> events(@PathVariable long instanceId,
                                                    @RequestParam(defaultValue = "1000") int lines) {
        return Result.success(logService.readEvents(instanceId, lines));
    }
}
