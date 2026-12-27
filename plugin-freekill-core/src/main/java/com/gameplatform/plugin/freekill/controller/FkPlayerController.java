package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkPlayerService;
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
import java.util.Map;

/**
 * 玩家管理接口（菜单 /players）
 *
 * <h3>为什么「按名字」而不是「按 ID」</h3>
 * freekill-asio 从 0.1.10 起 {@code kick}/{@code ban} 的定位参数改成<b>玩家名</b>而不是玩家 ID。
 * 玩家名是玩家自己注册的，服务端拼命令时<b>不转义</b>，所以这里的每个名字都要过
 * {@code FkCommandGuard.requireIdentifier} 白名单（{@code [\w\u4e00-\u9fa5-]{1,32}}）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/players")
@RequiredArgsConstructor
public class FkPlayerController {

    private final FkPlayerService playerService;

    /** 在线玩家（含 unknown 标记：格式解析失败时不要当成 0 人） */
    @GetMapping
    public Result<Map<String, Object>> online(@PathVariable long instanceId) {
        return Result.success(playerService.overview(instanceId));
    }

    /** 玩家档案列表（本插件观测过的玩家） */
    @GetMapping("/profiles")
    public Result<List<?>> profiles(@PathVariable long instanceId,
                                    @RequestParam(defaultValue = "200") int limit) {
        return Result.success(playerService.listProfiles(instanceId, limit));
    }

    /** 踢出玩家 */
    @PostMapping("/kick")
    public Result<String> kick(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.kick(instanceId, requireName(action)));
    }

    /** 封禁玩家（同时封设备码） */
    @PostMapping("/ban")
    public Result<String> ban(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.ban(instanceId, requireName(action)));
    }

    /** 解除封禁 */
    @PostMapping("/unban")
    public Result<String> unban(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.unban(instanceId, requireName(action)));
    }

    /** 临时封禁（时长 30m / 12h / 7d / 1mo） */
    @PostMapping("/tempban")
    public Result<String> tempBan(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.tempBan(instanceId, requireName(action), action.getDuration()));
    }

    /** 封 IP（服务端按用户名查 lastLoginIp，参数是用户名） */
    @PostMapping("/banip")
    public Result<String> banIp(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.banIp(instanceId, requireName(action)));
    }

    /** 重置密码（服务端重置为 1234） */
    @PostMapping("/resetpassword")
    public Result<String> resetPassword(@PathVariable long instanceId, @RequestBody PlayerAction action) {
        return Result.success(playerService.resetPassword(instanceId, requireName(action)));
    }

    /** 全服广播（换行会被剔除，防命令注入） */
    @PostMapping("/broadcast")
    public Result<String> broadcast(@PathVariable long instanceId, @RequestBody BroadcastRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("请求体不能为空");
        }
        return Result.success(playerService.broadcast(instanceId, request.getMessage()));
    }

    private static String requireName(PlayerAction action) {
        if (action == null || action.getPlayerName() == null || action.getPlayerName().isBlank()) {
            throw new IllegalArgumentException("玩家名不能为空");
        }
        return action.getPlayerName();
    }

    /** 玩家操作请求体 */
    @Data
    public static class PlayerAction {
        private String playerName;
        private String duration;
    }

    /** 广播请求体 */
    @Data
    public static class BroadcastRequest {
        private String message;
    }
}
