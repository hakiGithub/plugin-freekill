package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.util.FkCommandGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 房间服务
 *
 * <h3>为什么房间只能靠控制台</h3>
 * 房间是<b>客户端创建</b>的：模式、人数上限、密码都在客户端的「创建房间」界面里设，
 * 服务端<b>没有</b>单个房间的配置项（{@code capacity} 是全服总容量，
 * {@code roomCountPerThread} 是每个 Lua 线程承载的房间数）。所以「改房间参数」在服务端无解，
 * 能做的只有看（{@code lsroom}）、踢整个房间（{@code killroom}）、房间内广播（{@code msgroom}）。
 *
 * <h3>格式漂移</h3>
 * 老版 {@code 1 , "房间名"}、新版 {@code 1, 房间名 {mode:1, running=1, pw:0}}，两种都认。
 * <p>
 * <b>附带说明</b>：0.1.16+ 有内建 HTTP {@code /api/lsroom}（结构化 JSON），但端口硬编码 9000、
 * 无鉴权、CORS {@code *}、社区镜像根本没暴露（风险 R4/R5）。本插件<b>刻意不用</b>，
 * 以免为了一个只读接口把玩家名单暴露到公网。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkRoomService {

    private final FkConsoleService consoleService;

    public FkRoomService(FkConsoleService consoleService) {
        this.consoleService = consoleService;
    }

    /**
     * 房间列表。
     *
     * @param instanceId 实例 ID
     * @return 解析结果（unknown=true 表示格式无法识别，不要当成 0 个房间）
     */
    public FkConsoleParser.Parsed<FkConsoleParser.Room> listRooms(long instanceId) {
        String output = consoleService.executeSilent(instanceId, "lsroom");
        return FkConsoleParser.parseRooms(output);
    }

    /**
     * 解散房间（踢光并废弃房间）。
     *
     * @param instanceId 实例 ID
     * @param roomId     房间 ID
     * @return 命令输出
     */
    public String killRoom(long instanceId, int roomId) {
        if (roomId < 0) {
            throw new IllegalArgumentException("房间 ID 不能为负");
        }
        return consoleService.execute(instanceId, "killroom " + roomId);
    }

    /**
     * 房间内广播。
     *
     * @param instanceId 实例 ID
     * @param roomId     房间 ID
     * @param text       广播内容
     * @return 命令输出
     */
    public String broadcastToRoom(long instanceId, int roomId, String text) {
        if (roomId < 0) {
            throw new IllegalArgumentException("房间 ID 不能为负");
        }
        String safe = FkCommandGuard.requireBroadcastText(text);
        return consoleService.execute(instanceId, "msgroom " + roomId + " " + safe);
    }

    /**
     * 房间总览（供前端直接渲染）。
     *
     * @param instanceId 实例 ID
     * @return 含 rooms / unknown / warning
     */
    public Map<String, Object> overview(long instanceId) {
        FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = listRooms(instanceId);
        List<Map<String, Object>> rooms = new ArrayList<>();
        for (FkConsoleParser.Room r : parsed.items()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", r.id());
            m.put("name", r.name());
            m.put("mode", r.mode());
            m.put("running", r.running());
            m.put("hasPassword", r.hasPassword());
            m.put("format", r.format().name());
            rooms.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("unknown", parsed.unknown());
        result.put("rooms", rooms);
        result.put("roomCount", parsed.unknown() ? null : rooms.size());
        result.put("unparsedLines", parsed.unparsedLines());
        result.put("warning", parsed.unknown()
                ? "无法识别 lsroom 输出（服务端版本可能已变更输出格式），房间数据显示为未知"
                : null);
        result.put("note", "房间由客户端创建，服务端无法修改单个房间的模式/人数上限/密码");
        return result;
    }
}
