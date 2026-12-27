package com.gameplatform.plugin.freekill.controller;

import com.gameplatform.common.result.Result;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.service.FkRoomService;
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
 * 房间接口（菜单 /rooms）
 *
 * <p>能力边界：看（{@code lsroom}）、解散（{@code killroom}）、房间内广播（{@code msgroom}）。
 * <b>不能改房间参数</b>——房间由客户端创建，模式/人数上限/密码都在客户端「创建房间」界面里设，
 * 服务端没有对应的配置项（{@code capacity} 是全服总容量）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@RestController
@RequestMapping(FreekillConstants.API_PREFIX + "/instances/{instanceId}/rooms")
@RequiredArgsConstructor
public class FkRoomController {

    private final FkRoomService roomService;

    /** 房间列表（含 unknown 标记：格式解析失败时不要当成 0 个房间） */
    @GetMapping
    public Result<Map<String, Object>> list(@PathVariable long instanceId) {
        return Result.success(roomService.overview(instanceId));
    }

    /** 解散房间（踢光并废弃） */
    @PostMapping("/kill")
    public Result<String> kill(@PathVariable long instanceId, @RequestBody RoomAction action) {
        return Result.success(roomService.killRoom(instanceId, requireRoomId(action)));
    }

    /** 房间内广播 */
    @PostMapping("/broadcast")
    public Result<String> broadcast(@PathVariable long instanceId, @RequestBody RoomAction action) {
        int roomId = requireRoomId(action);
        return Result.success(roomService.broadcastToRoom(instanceId, roomId, action.getMessage()));
    }

    private static int requireRoomId(RoomAction action) {
        if (action == null || action.getRoomId() == null) {
            throw new IllegalArgumentException("房间 ID 不能为空");
        }
        return action.getRoomId();
    }

    /** 房间操作请求体 */
    @Data
    public static class RoomAction {
        private Integer roomId;
        private String message;
    }
}
