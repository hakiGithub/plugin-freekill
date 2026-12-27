package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.util.FkCommandGuard;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 拓展包管理服务（install / remove / enable / disable / upgrade / syncpkgs）
 *
 * <h3>最重要的一条：这些操作会踢人</h3>
 * {@code shell.cpp} 里 {@code install}/{@code remove}/{@code enable}/{@code disable}/{@code upgrade}
 * 都会调用 {@code Server::_refreshMd5()}（重新计算拓展包清单摘要）。而
 * <b>md5 一变，所有「未开始」房间的玩家立即被踢</b>（{@code room->isOutdated()} → kick），
 * 已开始的房间收到 {@code #RoomOutdated} 飘字提示。这不是 bug，是协议设计：
 * 客户端必须和服务端的包清单逐字节一致才能进游戏。
 * <p>
 * 因此：
 * <ul>
 *   <li>后端把这条警告作为<b>结构化字段</b>塞进每个写操作的响应
 *       （{@link #refreshImpact()}），前端据此弹二次确认；</li>
 *   <li>前端不允许「一键安装并启用」，也不提供批量操作，减少误触面。</li>
 * </ul>
 *
 * <h3>{@code install <url>} 的语义澄清</h3>
 * 这条命令是<b>服务器管理员在服务端控制台</b>敲的，是 libgit2 {@code git_clone} 到
 * {@code packages/<从 url 提取的目录名>}，然后写 {@code packages.db}、立即 {@code refreshMd5()}。
 * <b>客户端没有 install 能力</b>，客户端只是被动在 md5 不匹配时收到 {@code UpdatePackage}
 * 然后去 clone 服务端已启用的包。所以本方法的语义就是「在服务端控制台 clone 一个 git 仓库」。
 *
 * <h3>官方必须包</h3>
 * 官方文档：<b>必须安装 {@code freekill-core}，否则无法游玩</b>；绝大多数包还依赖 {@code utility}。
 * 两者都是 Gitee 上的独立 git 仓库。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkPackageService {

    /** 官方必装包：freekill-core（否则无法游玩） */
    public static final String CORE_PACK_URL = "https://gitee.com/Qsgs-Fans/freekill-core";

    /** 官方常用前置包：utility */
    public static final String UTILITY_PACK_URL = "https://gitee.com/notify-ctrl/utility";

    /** 官方必装包清单（前端「一键安装基础包」用） */
    public static final List<Map<String, String>> REQUIRED_PACKS = List.of(
            pack("freekill-core", CORE_PACK_URL, "官方核心包，不装无法游玩"),
            pack("utility", UTILITY_PACK_URL, "绝大多数拓展包的前置依赖")
    );

    private final FkConsoleService consoleService;

    public FkPackageService(FkConsoleService consoleService) {
        this.consoleService = consoleService;
    }

    /**
     * 已安装拓展包列表（{@code pkgs} 命令）。
     *
     * @param instanceId 实例 ID
     * @return 包行列表；解析不出内容时返回空列表（配套 {@link #overview} 的 unknown 标记）
     */
    public List<FkConsoleParser.PackageRow> listPackages(long instanceId) {
        String output = consoleService.executeSilent(instanceId, "pkgs");
        return FkConsoleParser.parsePackages(output);
    }

    /**
     * 安装拓展包（git clone）。
     * <p>
     * <b>会触发 refreshMd5 → 踢掉所有未开始房间的玩家。</b>
     *
     * @param instanceId 实例 ID
     * @param gitUrl     仓库地址（http/https/git，禁空白与元字符）
     * @return 命令输出
     */
    public String install(long instanceId, String gitUrl) {
        String url = FkCommandGuard.requireGitUrl(gitUrl);
        log.warn("FreeKill 拓展包安装（会踢掉未开始房间的玩家）: instanceId={}, url={}", instanceId, url);
        return consoleService.executeRaw(instanceId, "install " + url, FreekillConstants.CONSOLE_LONG_TIMEOUT_MS);
    }

    /**
     * 启用拓展包。
     * <p>
     * <b>会触发 refreshMd5 → 踢掉所有未开始房间的玩家。</b>
     *
     * @param instanceId 实例 ID
     * @param packName   包名（= packages/ 下的目录名）
     * @return 命令输出
     */
    public String enable(long instanceId, String packName) {
        String name = FkCommandGuard.requireIdentifier(packName, "拓展包名");
        log.warn("FreeKill 拓展包启用（会踢掉未开始房间的玩家）: instanceId={}, pack={}", instanceId, name);
        return consoleService.execute(instanceId, "enable " + name);
    }

    /**
     * 禁用拓展包。
     * <p>
     * <b>会触发 refreshMd5 → 踢掉所有未开始房间的玩家。</b>
     *
     * @param instanceId 实例 ID
     * @param packName   包名
     * @return 命令输出
     */
    public String disable(long instanceId, String packName) {
        String name = FkCommandGuard.requireIdentifier(packName, "拓展包名");
        log.warn("FreeKill 拓展包禁用（会踢掉未开始房间的玩家）: instanceId={}, pack={}", instanceId, name);
        return consoleService.execute(instanceId, "disable " + name);
    }

    /**
     * 升级拓展包（libgit2 pull + checkout master）。
     * <p>
     * <b>会触发 refreshMd5 → 踢掉所有未开始房间的玩家。</b>
     *
     * @param instanceId 实例 ID
     * @param packName   包名
     * @return 命令输出
     */
    public String upgrade(long instanceId, String packName) {
        String name = FkCommandGuard.requireIdentifier(packName, "拓展包名");
        log.warn("FreeKill 拓展包升级（会踢掉未开始房间的玩家）: instanceId={}, pack={}", instanceId, name);
        return consoleService.executeRaw(instanceId, "upgrade " + name,
                FreekillConstants.CONSOLE_LONG_TIMEOUT_MS);
    }

    /**
     * 删除拓展包（会 {@code remove_all("packages/<name>")}）。
     * <p>
     * <b>会触发 refreshMd5 → 踢掉所有未开始房间的玩家。</b>
     *
     * @param instanceId 实例 ID
     * @param packName   包名
     * @return 命令输出
     */
    public String remove(long instanceId, String packName) {
        String name = FkCommandGuard.requireIdentifier(packName, "拓展包名");
        log.warn("FreeKill 拓展包删除（会踢掉未开始房间的玩家）: instanceId={}, pack={}", instanceId, name);
        return consoleService.execute(instanceId, "remove " + name);
    }

    /**
     * 从文件系统重算包 hash 写入库（修「包在但 md5 对不上」的常见故障）。
     * <p>
     * {@code syncpkgs} 同样会更新清单摘要，但它是「以文件系统为准」的修复动作，
     * 变更风险取决于实际差异，仍按踢人处理。
     *
     * @param instanceId 实例 ID
     * @return 命令输出
     */
    public String syncPackages(long instanceId) {
        return consoleService.executeRaw(instanceId, "syncpkgs", FreekillConstants.CONSOLE_LONG_TIMEOUT_MS);
    }

    /**
     * 热重载服务器配置（{@code reloadconf}，<b>不需要重启</b>）。
     * <p>
     * 与拓展包操作不同，{@code reloadconf} 只重读 {@code freekill.server.config.json}，
     * <b>不</b>触发 refreshMd5，因此不会踢人。
     *
     * @param instanceId 实例 ID
     * @return 命令输出
     */
    public String reloadConfig(long instanceId) {
        return consoleService.execute(instanceId, "reloadconf");
    }

    /**
     * 服务器统计（{@code stat}：uptime、登录人数、每个 RoomThread 的房间数）。
     *
     * @param instanceId 实例 ID
     * @return 命令输出
     */
    public String stat(long instanceId) {
        return consoleService.executeSilent(instanceId, "stat");
    }

    /**
     * 拓展包总览。
     *
     * @param instanceId 实例 ID
     * @return 含 packages / required / refreshImpact / unknown
     */
    public Map<String, Object> overview(long instanceId) {
        List<FkConsoleParser.PackageRow> rows = listPackages(instanceId);
        List<Map<String, Object>> packages = new ArrayList<>();
        for (FkConsoleParser.PackageRow row : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", row.name());
            m.put("version", row.version());
            m.put("enabled", row.enabled());
            m.put("required", isRequired(row.name()));
            packages.add(m);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("packages", packages);
        result.put("unknown", rows.isEmpty());
        result.put("warning", rows.isEmpty()
                ? "未能从 pkgs 命令解析出拓展包列表（服务端版本可能已变更输出格式）"
                : null);
        result.put("required", REQUIRED_PACKS);
        result.put("refreshImpact", refreshImpact());
        return result;
    }

    /**
     * 拓展包写操作的影响说明（<b>结构化</b>，前端据此弹二次确认，不要在前端硬编码文案）。
     *
     * @return 影响说明
     */
    public static Map<String, Object> refreshImpact() {
        Map<String, Object> impact = new LinkedHashMap<>();
        impact.put("kicksPlayers", true);
        impact.put("scope", "所有未开始房间的玩家会被立即踢出大厅/房间");
        impact.put("startedRooms", "已开始的房间不会踢人，但会收到「房间已过期」提示，对局结束后需重新进房");
        impact.put("reason", "服务端每次改动拓展包都会重算包清单 md5（refreshMd5），客户端必须与服务端清单一致才能进游戏");
        impact.put("recommendation", "建议在低峰期操作，并提前用「广播」通知玩家");
        impact.put("affectedCommands", List.of("install", "remove", "enable", "disable", "upgrade", "syncpkgs"));
        impact.put("unaffectedCommands", List.of("reloadconf", "stat", "lsroom", "lsplayer"));
        return impact;
    }

    private static boolean isRequired(String packName) {
        for (Map<String, String> p : REQUIRED_PACKS) {
            if (p.get("name").equals(packName)) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, String> pack(String name, String url, String description) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("url", url);
        m.put("description", description);
        return m;
    }
}
