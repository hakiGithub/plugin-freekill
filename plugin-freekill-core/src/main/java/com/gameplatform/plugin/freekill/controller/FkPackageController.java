package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkPackageService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 拓展包接口（菜单 /packages）
 *
 * <h3>⚠ 每个写接口都会踢人</h3>
 * {@code install}/{@code remove}/{@code enable}/{@code disable}/{@code upgrade}/{@code syncpkgs}
 * 都会让服务端重算拓展包清单 md5（{@code refreshMd5()}），
 * <b>所有「未开始」房间的玩家被立即踢出</b>，已开始房间收到「房间已过期」提示。
 * <p>
 * 因此：
 * <ul>
 *   <li>每个写接口都要求请求体里带 {@code confirmKick=true}，否则直接 400——
 *       这是<b>服务端强制</b>的二次确认，不能只靠前端弹窗（前端可能被绕过或误改）；</li>
 *   <li>响应里回传 {@link FkPackageService#refreshImpact()} 结构化影响说明，
 *       前端据此展示，不硬编码文案。</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/packages")
@RequiredArgsConstructor
public class FkPackageController {

    private final FkPackageService packageService;

    /** 拓展包列表 + 操作影响说明 + 必装包 */
    @GetMapping
    public Result<Map<String, Object>> list(@PathVariable long instanceId) {
        return Result.success(packageService.overview(instanceId));
    }

    /** 安装拓展包（git clone） */
    @PostMapping("/install")
    public Result<Map<String, Object>> install(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.install(instanceId, action.getGitUrl()), "install");
    }

    /** 启用拓展包 */
    @PostMapping("/enable")
    public Result<Map<String, Object>> enable(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.enable(instanceId, action.getPackName()), "enable");
    }

    /** 禁用拓展包 */
    @PostMapping("/disable")
    public Result<Map<String, Object>> disable(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.disable(instanceId, action.getPackName()), "disable");
    }

    /** 升级拓展包（git pull + checkout master） */
    @PostMapping("/upgrade")
    public Result<Map<String, Object>> upgrade(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.upgrade(instanceId, action.getPackName()), "upgrade");
    }

    /** 删除拓展包 */
    @PostMapping("/remove")
    public Result<Map<String, Object>> remove(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.remove(instanceId, action.getPackName()), "remove");
    }

    /** 按文件系统重算包 hash（修 md5 对不上的常见故障） */
    @PostMapping("/sync")
    public Result<Map<String, Object>> sync(@PathVariable long instanceId, @RequestBody PackageAction action) {
        requireConfirmed(action);
        return wrap(packageService.syncPackages(instanceId), "syncpkgs");
    }

    /** 热重载服务器配置（不触发 refreshMd5，<b>不踢人</b>） */
    @PostMapping("/reloadconf")
    public Result<Map<String, Object>> reloadConf(@PathVariable long instanceId) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("command", "reloadconf");
        data.put("output", packageService.reloadConfig(instanceId));
        data.put("refreshImpact", Map.of("kicksPlayers", false,
                "note", "reloadconf 只重读 freekill.server.config.json，不重算包清单，不会踢人"));
        return Result.success(data);
    }

    /** 服务器统计（stat：uptime / 登录人数 / RoomThread 房间数） */
    @GetMapping("/stat")
    public Result<String> stat(@PathVariable long instanceId) {
        return Result.success(packageService.stat(instanceId));
    }

    private static void requireConfirmed(PackageAction action) {
        if (action == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        if (!Boolean.TRUE.equals(action.getConfirmKick())) {
            throw new IllegalArgumentException(
                    "拓展包操作会触发服务端重算包清单 md5，所有未开始房间的玩家会被立即踢出。"
                            + "请在确认影响后带 confirmKick=true 重试");
        }
    }

    private static Result<Map<String, Object>> wrap(String output, String command) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("command", command);
        data.put("output", output);
        data.put("refreshImpact", FkPackageService.refreshImpact());
        return Result.success(data);
    }

    /** 拓展包操作请求体 */
    @Data
    public static class PackageAction {
        /** 包名（= packages/ 下的目录名） */
        private String packName;
        /** 安装用的 git 仓库地址 */
        private String gitUrl;
        /** 是否已确认「会踢掉未开始房间的玩家」 */
        private Boolean confirmKick;
    }
}
