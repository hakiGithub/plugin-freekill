package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.extension.ExtensionClient;
import com.gameplatform.plugin.extension.ListOptions;
import com.gameplatform.plugin.freekill.extension.FkPlayerProfile;
import com.gameplatform.plugin.freekill.extension.spec.FkSpecs;
import com.gameplatform.plugin.freekill.util.FkCommandGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 玩家管理服务（控制台命令语义层 + 玩家档案持久化）
 *
 * <h3>命令语义依据（{@code shell.cpp}）</h3>
 * <table>
 *   <tr><th>动作</th><th>命令</th><th>注意</th></tr>
 *   <tr><td>在线列表</td><td>{@code lsplayer}</td><td>格式随版本变，见 {@link FkConsoleParser}</td></tr>
 *   <tr><td>踢人</td><td>{@code kick <名>}</td><td>0.1.10 起按<b>名字</b>而不是 ID</td></tr>
 *   <tr><td>封禁</td><td>{@code ban <名>}</td><td>同时封用户名 + 设备码(UUID)</td></tr>
 *   <tr><td>解封</td><td>{@code unban <名>}</td><td>内部同时 unbanuuid</td></tr>
 *   <tr><td>临时封禁</td><td>{@code tempban <名> <时长>}</td><td>时长 {@code 30m/12h/7d/1mo}</td></tr>
 *   <tr><td>封/解 IP</td><td>{@code banip <名>} / {@code unbanip <名>}</td><td><b>参数是用户名</b>不是 IP</td></tr>
 *   <tr><td>重置密码</td><td>{@code resetpassword <名>}</td><td>重置为 {@code 1234}</td></tr>
 *   <tr><td>广播</td><td>{@code msg <文本>}</td><td>全服;{@code msgroom <id> <文本>} 房间内</td></tr>
 * </table>
 *
 * <h3>安全</h3>
 * 玩家名是玩家自己注册的、{@code shell.cpp} 不做任何转义，所以每个名字都过
 * {@link FkCommandGuard#requireIdentifier}；广播文本过
 * {@link FkCommandGuard#requireBroadcastText}（剔除换行）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkPlayerService {

    private final FkConsoleService consoleService;
    private final ExtensionClient extensionClient;

    public FkPlayerService(FkConsoleService consoleService, ExtensionClient extensionClient) {
        this.consoleService = consoleService;
        this.extensionClient = extensionClient;
    }

    /**
     * 在线玩家列表。
     *
     * @param instanceId 实例 ID
     * @return 解析结果（unknown=true 表示格式无法识别，<b>不要当成 0 人</b>）
     */
    public FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> listOnline(long instanceId) {
        String output = consoleService.executeSilent(instanceId, "lsplayer");
        return FkConsoleParser.parsePlayers(output);
    }

    /**
     * 踢出玩家。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名（白名单校验）
     * @return 命令输出
     */
    public String kick(long instanceId, String playerName) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        return consoleService.execute(instanceId, "kick " + name);
    }

    /**
     * 封禁玩家（同时封设备码）。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @return 命令输出
     */
    public String ban(long instanceId, String playerName) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        return consoleService.execute(instanceId, "ban " + name);
    }

    /**
     * 解除封禁。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @return 命令输出
     */
    public String unban(long instanceId, String playerName) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        return consoleService.execute(instanceId, "unban " + name);
    }

    /**
     * 临时封禁。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @param duration   时长（{@code 30m / 12h / 7d / 1mo}）
     * @return 命令输出
     */
    public String tempBan(long instanceId, String playerName, String duration) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        String d = FkCommandGuard.requireBanDuration(duration);
        return consoleService.execute(instanceId, "tempban " + name + " " + d);
    }

    /**
     * 封 IP（服务端按用户名查 {@code lastLoginIp}，参数是<b>用户名</b>）。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @return 命令输出
     */
    public String banIp(long instanceId, String playerName) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        return consoleService.execute(instanceId, "banip " + name);
    }

    /**
     * 重置密码（服务端重置为 1234）。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @return 命令输出
     */
    public String resetPassword(long instanceId, String playerName) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        return consoleService.execute(instanceId, "resetpassword " + name);
    }

    /**
     * 全服广播。
     *
     * @param instanceId 实例 ID
     * @param text       广播内容（换行与控制字符会被剔除）
     * @return 命令输出
     */
    public String broadcast(long instanceId, String text) {
        String safe = FkCommandGuard.requireBroadcastText(text);
        return consoleService.execute(instanceId, "msg " + safe);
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

    // ==================== 玩家档案（ExtensionClient 持久化） ====================

    /**
     * 记住一个玩家档案（幂等 upsert）。
     * <p>
     * 资源 name 按契约 §4 约定为 {@code {instanceId}-{玩家名}}。
     *
     * @param instanceId 实例 ID
     * @param playerName 玩家名
     * @param state      最近一次看到的 state（可为 null）
     * @return 档案
     */
    public FkPlayerProfile remember(long instanceId, String playerName, Integer state) {
        String name = FkCommandGuard.requireIdentifier(playerName, "玩家名");
        String resourceName = instanceId + "-" + name;
        Optional<FkPlayerProfile> existing = extensionClient.get(FkPlayerProfile.class, resourceName);
        long now = System.currentTimeMillis();
        if (existing.isPresent()) {
            FkPlayerProfile profile = existing.get();
            FkSpecs.PlayerProfile spec = profile.getSpec() == null
                    ? new FkSpecs.PlayerProfile() : profile.getSpec();
            spec.setInstanceId(instanceId);
            spec.setPlayerName(name);
            spec.setState(state);
            spec.setLastSeenAt(now);
            profile.setSpec(spec);
            extensionClient.update(profile);
            return profile;
        }
        FkPlayerProfile profile = new FkPlayerProfile();
        profile.setName(resourceName);
        FkSpecs.PlayerProfile spec = new FkSpecs.PlayerProfile();
        spec.setInstanceId(instanceId);
        spec.setPlayerName(name);
        spec.setState(state);
        spec.setFirstSeenAt(now);
        spec.setLastSeenAt(now);
        profile.setSpec(spec);
        extensionClient.create(profile);
        return profile;
    }

    /**
     * 列出某实例的玩家档案。
     *
     * @param instanceId 实例 ID
     * @param limit      条数上限
     * @return 档案列表
     */
    public List<FkPlayerProfile> listProfiles(long instanceId, int limit) {
        ListOptions options = ListOptions.builder()
                .specFilter("$.instanceId", "=", instanceId)
                .orderBy("creation_timestamp")
                .limit(Math.max(1, limit))
                .build();
        return extensionClient.list(FkPlayerProfile.class, options);
    }

    /**
     * 把在线列表与已存档案合并成前端直接可用的结构。
     *
     * @param instanceId 实例 ID
     * @return 含 online / known 两个视图
     */
    public Map<String, Object> overview(long instanceId) {
        FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = listOnline(instanceId);
        List<Map<String, Object>> online = new ArrayList<>();
        for (FkConsoleParser.OnlinePlayer p : parsed.items()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.name());
            m.put("id", p.id());
            m.put("connId", p.connId());
            m.put("state", p.state());
            m.put("format", p.format().name());
            online.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("unknown", parsed.unknown());
        result.put("online", online);
        result.put("onlineCount", parsed.unknown() ? null : online.size());
        result.put("unparsedLines", parsed.unparsedLines());
        result.put("warning", parsed.unknown()
                ? "无法识别 lsplayer 输出（服务端版本可能已变更输出格式），在线人数与名单显示为未知"
                : null);
        return result;
    }
}
