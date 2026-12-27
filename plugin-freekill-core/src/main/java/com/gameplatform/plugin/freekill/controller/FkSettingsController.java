package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkConfigService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 服务器配置接口（菜单 /settings）
 *
 * <p>读写 {@code freekill.server.config.json}，保存后可选下发 {@code reloadconf} 热生效
 * （<b>不需要重启</b>）。
 *
 * <p><b>配置里没有的东西</b>（这些坑写在 {@link FkConfigService#status} 里回给前端）：
 * 没有端口项（端口只能靠 {@code -p} 命令行参数）、没有管理密码项（服务端无管理密码）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/settings")
@RequiredArgsConstructor
public class FkSettingsController {

    private final FkConfigService configService;

    /** 读取配置 */
    @GetMapping
    public Result<Map<String, Object>> read(@PathVariable long instanceId) {
        return Result.success(configService.readConfig(instanceId));
    }

    /** 综合状态（UDP 详情 / 控制台自检 / 版本提示 / 端口提示） */
    @GetMapping("/status")
    public Result<Map<String, Object>> status(@PathVariable long instanceId) {
        return Result.success(configService.status(instanceId));
    }

    /**
     * 保存配置。
     * <p>
     * 只覆盖请求体里出现的、且在 {@link FkConfigService#EDITABLE_FIELDS} 白名单内的键；
     * 其它键（含未来版本新增字段）原样保留。
     */
    @PostMapping
    public Result<Map<String, Object>> save(@PathVariable long instanceId,
                                            @RequestBody SaveRequest request) {
        if (request == null || request.getConfig() == null || request.getConfig().isEmpty()) {
            throw new IllegalArgumentException("没有需要保存的配置项");
        }
        return Result.success(configService.saveConfig(instanceId, request.getConfig(),
                request.getReload() == null || request.getReload()));
    }

    /** 保存请求体 */
    @Data
    public static class SaveRequest {
        private Map<String, Object> config;
        /** 是否保存后热重载，默认 true */
        private Boolean reload;
    }
}
