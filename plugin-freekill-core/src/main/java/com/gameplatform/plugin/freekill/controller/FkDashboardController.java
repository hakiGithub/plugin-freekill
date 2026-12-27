package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkDashboardService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 概览接口（菜单 /dashboard）
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}")
@RequiredArgsConstructor
public class FkDashboardController {

    private final FkDashboardService dashboardService;

    /**
     * 仪表盘数据。
     *
     * @param instanceId 实例 ID
     * @param deep       是否附带控制台面数据（玩家/房间/通道自检）；默认 true，
     *                   前端轮询时可传 false 只刷新廉价卡片
     */
    @GetMapping("/dashboard")
    public Result<Map<String, Object>> dashboard(@PathVariable long instanceId,
                                                @RequestParam(defaultValue = "true") boolean deep) {
        return Result.success(dashboardService.dashboard(instanceId, deep));
    }
}
