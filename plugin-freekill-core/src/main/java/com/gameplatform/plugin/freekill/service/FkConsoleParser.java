package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.util.AnsiStripper;
import com.gameplatform.plugin.freekill.util.FkCommandGuard;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 控制台文本解析器（风险 R1：输出格式随版本漂移）
 *
 * <h3>输入</h3>
 * 一律是<b>已经过 {@link AnsiStripper#strip(String)} 清洗</b>的文本；本类也会自己再洗一遍
 * （幂等），保证单独调用也不会被控制序列打死。
 *
 * <h3>为什么有两种格式</h3>
 * <pre>
 * 老版（社区面板 FreeKill-Web-Panel 适配的格式，正则 {@code  ([0-9]+) , "(.*)"}）：
 *   lsplayer → 1 , "玩家名"
 *   lsroom   → 1 , "房间名"
 * 新版（freekill-asio master，shell.cpp:113-115 / 143-145）：
 *   lsplayer → 玩家名 {id:12, connId:34, state:2}
 *   lsroom   → 1, 房间名 {mode:1, running=1, pw:0}
 * </pre>
 * 社区面板在新版服务端上已失效，本类<b>两种都认</b>；都不匹配时返回
 * {@link Parsed#unknown()}（"未知"），<b>绝不返回 0 或空列表冒充成功</b>——
 * 「0 个在线玩家」和「解析不出来」是两种完全不同的运维信息。
 *
 * <h3>行过滤</h3>
 * 控制台是 spdlog stdout 与 readline 混流的，抓到的文本里必然夹着日志行
 * （如 {@code 2026-12-24 02:11:02.123456 Shell[I] ...}）。本类用
 * {@link #isLogLine(String)} 丢掉明显是日志的行，再按格式匹配。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FkConsoleParser {

    private FkConsoleParser() {
    }

    // ==================== 正则 ====================

    /** 新版 lsplayer：{@code 玩家名 {id:12, connId:34, state:online}}（state 是 getStateString() 的字符串） */
    private static final Pattern NEW_PLAYER = Pattern.compile(
            "^(?<name>\\S+)\\s*\\{\\s*id:\\s*(?<id>-?\\d+)\\s*,\\s*connId:\\s*(?<connId>-?\\d+)"
                    + "(?:\\s*,\\s*state:\\s*(?<state>[^,}]+))?\\s*}$");

    /** 老版 lsplayer：{@code 1 , "玩家名"} */
    private static final Pattern OLD_PLAYER = Pattern.compile(
            "^(?<id>\\d+)\\s*,\\s*\"(?<name>[^\"]*)\"\\s*$");

    /** 新版 lsroom：{@code 1, 房间名 {mode:1, running=1, pw:0}} */
    private static final Pattern NEW_ROOM = Pattern.compile(
            "^(?<id>\\d+)\\s*,\\s*(?<name>[^{]*?)\\s*\\{\\s*mode:\\s*(?<mode>[^,}]*)\\s*,"
                    + "\\s*running\\s*[=:]\\s*(?<running>[^,}]*)\\s*"
                    + "(?:,\\s*pw\\s*[=:]\\s*(?<pw>[^,}]*))?\\s*}$");

    /** 老版 lsroom：{@code 1 , "房间名"} */
    private static final Pattern OLD_ROOM = Pattern.compile(
            "^(?<id>\\d+)\\s*,\\s*\"(?<name>[^\"]*)\"\\s*$");

    /**
     * spdlog 控制台日志行前缀：{@code 26-12-27 23:41:26.577 Shell[I] No running room.}
     * <p>
     * 注意 {@code %t} 是<b>线程名</b>（{@code thread_name_flag}，见 freekill-asio {@code main.cpp}）：
     * Shell 线程打出来的才是控制台命令的输出；{@code RoomThread}/{@code MainThread} 等其它线程的日志
     * 属于服务端运行日志，不能混进命令结果。时间戳年份是两位（{@code %C-%m-%d}）。
     */
    private static final Pattern LOG_LINE = Pattern.compile(
            "^(?:\\d{2,4}-)?\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?\\s+"
                    + "(?<thread>\\S+?)\\[(?<level>[A-Za-z])\\]\\s?(?<message>.*)$");

    /** lsplayer 空结果（shell.cpp lspCommand） */
    private static final String NO_PLAYER = "No online player.";

    /** lsroom 空结果（shell.cpp lsrCommand） */
    private static final String NO_ROOM = "No running room.";

    /** lsplayer 非空时的表头：{@code Current N online player(s) are:} */
    private static final Pattern PLAYER_HEADER = Pattern.compile("^Current \\d+ online player\\(s\\) are:$");

    /** lsroom 非空时的表头：{@code Current N running rooms are:} */
    private static final Pattern ROOM_HEADER = Pattern.compile("^Current \\d+ running rooms are:$");

    /** spdlog 里 spdlog 之外的常见噪声行（readline 重绘残留、空提示符行） */
    private static final List<String> NOISE_MARKERS = List.of(
            "Welcome to CLI", "Enter 'help' for usage hints", "(To exit, press Ctrl+D or type quit)");

    /** 抓屏里会出现的命令回显（readline 把用户输入回显到 pty 上），不是数据 */
    private static final List<String> ECHO_WORDS = List.of(
            "lsplayer", "lsroom", "pkgs", "stat", "help", "gc", "r", "syncpkgs");

    // ==================== lsplayer ====================

    /**
     * 解析 {@code lsplayer} 输出。
     *
     * @param rawOutput 命令原始输出（可含 ANSI / 日志混流）
     * @return 解析结果；无任何可识别行时为 unknown
     */
    public static Parsed<OnlinePlayer> parsePlayers(String rawOutput) {
        // null ≠ 空串：null 表示「根本没拿到输出」（通道失败），绝不能当成「0 个在线玩家」
        if (rawOutput == null) {
            return Parsed.unknownResult(List.of("（通道未返回任何输出）"));
        }
        List<OnlinePlayer> players = new ArrayList<>();
        List<String> unknownLines = new ArrayList<>();
        boolean explicitEmpty = false;
        for (String line : candidateLines(rawOutput)) {
            if (NO_PLAYER.equals(line)) {
                explicitEmpty = true;
                continue;
            }
            OnlinePlayer p = parsePlayerLine(line);
            if (p != null) {
                players.add(p);
            } else {
                unknownLines.add(line);
            }
        }
        // 服务端明确说「没有在线玩家」→ 已知为空，不是解析失败
        if (explicitEmpty && players.isEmpty()) {
            return Parsed.of(List.of());
        }
        // 全部候选行都解析不了 → 未知；部分解析成功时，未识别行只作为 warnings 返回
        boolean unknown = players.isEmpty() && !unknownLines.isEmpty();
        return new Parsed<>(unknown, players, unknownLines);
    }

    /**
     * 解析单行 lsplayer 输出（两种格式）。
     *
     * @param line 单行（可含 ANSI）
     * @return 玩家；两种格式都不匹配返回 null
     */
    public static OnlinePlayer parsePlayerLine(String line) {
        String s = AnsiStripper.strip(line).strip();
        if (s.isEmpty()) {
            return null;
        }
        Matcher m = NEW_PLAYER.matcher(s);
        if (m.matches()) {
            String name = m.group("name");
            if (!FkCommandGuard.isIdentifier(name)) {
                // 名字过白名单才可信（防止把日志里的 {id:..} 片段误当玩家）
                return null;
            }
            return new OnlinePlayer(
                    name,
                    parseInt(m.group("id")),
                    parseInt(m.group("connId")),
                    m.group("state") == null ? null : m.group("state").strip(),
                    Format.NEW);
        }
        m = OLD_PLAYER.matcher(s);
        if (m.matches()) {
            String name = m.group("name").strip();
            if (name.isEmpty() || !FkCommandGuard.isIdentifier(name)) {
                return null;
            }
            return new OnlinePlayer(name, parseInt(m.group("id")), null, null, Format.LEGACY);
        }
        return null;
    }

    // ==================== lsroom ====================

    /**
     * 解析 {@code lsroom} 输出。
     *
     * @param rawOutput 命令原始输出
     * @return 解析结果；无可识别行时为 unknown
     */
    public static Parsed<Room> parseRooms(String rawOutput) {
        if (rawOutput == null) {
            return Parsed.unknownResult(List.of("（通道未返回任何输出）"));
        }
        List<Room> rooms = new ArrayList<>();
        List<String> unknownLines = new ArrayList<>();
        boolean explicitEmpty = false;
        for (String line : candidateLines(rawOutput)) {
            if (NO_ROOM.equals(line)) {
                explicitEmpty = true;
                continue;
            }
            Room r = parseRoomLine(line);
            if (r != null) {
                rooms.add(r);
            } else {
                unknownLines.add(line);
            }
        }
        // 服务端明确说「没有运行中的房间」→ 已知为空，不是解析失败
        if (explicitEmpty && rooms.isEmpty()) {
            return Parsed.of(List.of());
        }
        boolean unknown = rooms.isEmpty() && !unknownLines.isEmpty();
        return new Parsed<>(unknown, rooms, unknownLines);
    }

    /**
     * 解析单行 lsroom 输出（两种格式）。
     *
     * @param line 单行（可含 ANSI）
     * @return 房间；两种格式都不匹配返回 null
     */
    public static Room parseRoomLine(String line) {
        String s = AnsiStripper.strip(line).strip();
        if (s.isEmpty()) {
            return null;
        }
        Matcher m = NEW_ROOM.matcher(s);
        if (m.matches()) {
            String name = m.group("name").strip();
            String mode = m.group("mode") == null ? null : m.group("mode").strip();
            Boolean running = parseFlag(m.group("running"));
            Boolean password = parsePasswordFlag(m.group("pw"));
            if (name.isEmpty() && mode == null) {
                return null;
            }
            return new Room(parseInt(m.group("id")), name, mode, running, password, Format.NEW);
        }
        m = OLD_ROOM.matcher(s);
        if (m.matches()) {
            String name = m.group("name").strip();
            if (name.isEmpty()) {
                return null;
            }
            return new Room(parseInt(m.group("id")), name, null, null, null, Format.LEGACY);
        }
        return null;
    }

    // ==================== pkgs ====================

    /**
     * 解析 {@code pkgs} 输出（{@code Name\tVersion\tEnabled} 三列制表符分隔，控制台只给 hash 前 8 位）。
     * <p>
     * 该命令在版本间也有过格式变化，所以按「至少两列」宽松解析：
     * 第一列当包名，最后一列若能识别成布尔就是启用状态，中间列拼成版本。
     *
     * @param rawOutput 命令原始输出
     * @return 包列表；无识别行返回空列表
     */
    public static List<PackageRow> parsePackages(String rawOutput) {
        List<PackageRow> rows = new ArrayList<>();
        for (String line : candidateLines(rawOutput)) {
            PackageRow row = parsePackageLine(line);
            if (row != null) {
                rows.add(row);
            }
        }
        return rows;
    }

    /**
     * 解析单行 pkgs 输出。
     *
     * @param line 单行
     * @return 包行；不匹配返回 null
     */
    public static PackageRow parsePackageLine(String line) {
        String s = AnsiStripper.strip(line).strip();
        if (s.isEmpty() || isLogLine(s) || isNoise(s)) {
            return null;
        }
        String[] cols = s.split("\\t|\\s{2,}|\\s*\\|\\s*");
        if (cols.length < 2) {
            return null;
        }
        String name = cols[0].strip();
        if (!FkCommandGuard.isIdentifier(name)) {
            return null;
        }
        String last = cols[cols.length - 1].strip();
        Boolean enabled = parseFlag(last);
        if (enabled == null) {
            return null;
        }
        StringBuilder version = new StringBuilder();
        for (int i = 1; i < cols.length - 1; i++) {
            if (version.length() > 0) {
                version.append(' ');
            }
            version.append(cols[i].strip());
        }
        return new PackageRow(name, version.length() == 0 ? null : version.toString(), enabled);
    }

    // ==================== 通用 ====================

    /**
     * 判断一行是否为 spdlog 日志行（应当被丢弃，不当成数据解析）。
     *
     * @param line 单行（可含 ANSI）
     * @return 是日志行返回 true
     */
    public static boolean isLogLine(String line) {
        String s = AnsiStripper.strip(line).strip();
        return LOG_LINE.matcher(s).matches();
    }

    /**
     * 取出一行里的「控制台输出」文本。
     * <p>
     * freekill-asio 把 Shell 线程的全部命令输出都用 spdlog 打了日志（{@code Shell[I] ...}），
     * 所以真实数据行<b>带前缀</b>；这里剥掉前缀返回消息体。其它线程的日志返回 {@code null}
     * （调用方应当丢弃）。不是日志行的原样返回（兼容旧版/未来不落日志的输出）。
     *
     * @param line 单行（可含 ANSI）
     * @return 控制台消息；非 Shell 线程的日志行返回 null
     */
    public static String consoleMessage(String line) {
        String s = AnsiStripper.strip(line).strip();
        Matcher m = LOG_LINE.matcher(s);
        if (!m.matches()) {
            return s;
        }
        if (!"Shell".equals(m.group("thread"))) {
            return null;
        }
        return m.group("message").strip();
    }

    /**
     * 判断一行是否是启动横幅 / readline 提示之类的噪声。
     *
     * @param line 单行
     * @return 是噪声返回 true
     */
    public static boolean isNoise(String line) {
        String s = AnsiStripper.strip(line).strip();
        if (s.isEmpty()) {
            return true;
        }
        if (s.startsWith("fk-asio>")) {
            return true;
        }
        if (s.equals("read escape sequence")) {
            return true;
        }
        if (s.startsWith("Running command:")) {
            return true;
        }
        if (PLAYER_HEADER.matcher(s).matches() || ROOM_HEADER.matcher(s).matches()) {
            return true;
        }
        for (String marker : NOISE_MARKERS) {
            if (s.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 过滤出「可能是数据」的行：先剥 ANSI，去掉空行、日志行、噪声行，
     * 再去掉纯分隔线（{@code ---}）与中文提示行首句（以「用法」「Usage」开头）。
     *
     * @param rawOutput 原始输出
     * @return 候选数据行
     */
    public static List<String> candidateLines(String rawOutput) {
        List<String> result = new ArrayList<>();
        for (String line : AnsiStripper.stripToLines(rawOutput)) {
            // 真实输出带 `Shell[I]` 前缀：剥前缀；其它线程的日志直接丢弃
            String s = consoleMessage(line);
            if (s == null) {
                continue;
            }
            s = s.strip();
            if (s.isEmpty() || isLogLine(s) || isNoise(s)) {
                continue;
            }
            if (s.matches("^[-=*_]{3,}$")) {
                continue;
            }
            if (ECHO_WORDS.contains(s)) {
                continue;
            }
            if (s.startsWith("Usage") || s.startsWith("用法") || s.startsWith("提示")) {
                continue;
            }
            result.add(s);
        }
        return result;
    }

    /**
     * 解析命令行回显锚点之后的内容。
     * <p>
     * 控制台是混流的：抓到的文本往往形如
     * {@code 日志... fk-asio> lsplayer 日志 玩家1 {...} 日志}。
     * 以「最后一次出现的命令原文」为切分点，只保留其后内容——
     * 这与社区面板 {@code captured.rsplit('lsplayer\n', 1)[1]} 的思路一致，
     * 但能容忍命令与输出在同一行（readline 回显不带换行）。
     *
     * @param rawOutput 原始输出
     * @param command   下发的命令原文
     * @return 命令回显之后的部分；未找到回显时返回原文（后续解析仍可能成功）
     */
    public static String afterEcho(String rawOutput, String command) {
        String text = AnsiStripper.strip(rawOutput);
        if (text.isEmpty() || command == null || command.isBlank()) {
            return text;
        }
        String cmd = command.strip();
        int idx = text.lastIndexOf(cmd);
        if (idx < 0) {
            return text;
        }
        return text.substring(idx + cmd.length());
    }

    /**
     * 计算关键行在垂直方向上的「居中裁剪」窗口大小（保持大文本时不爆内存）。
     *
     * @param totalLines 总行数
     * @param maxLines   目标上限
     * @return 实际需要的行数
     */
    static int windowSize(int totalLines, int maxLines) {
        return Math.min(totalLines, Math.max(0, maxLines));
    }

    private static Integer parseInt(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 布尔旗标解析：true/1/yes/on 与 false/0/no/off */
    private static Boolean parseFlag(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.strip().toLowerCase(java.util.Locale.ROOT);
        if (v.equals("1") || v.equals("true") || v.equals("yes") || v.equals("on")) {
            return Boolean.TRUE;
        }
        if (v.equals("0") || v.equals("false") || v.equals("no") || v.equals("off")) {
            return Boolean.FALSE;
        }
        return null;
    }

    /** 房间密码旗标：新版 pw 字段是「密码原文」，空串表示无密码 */
    private static Boolean parsePasswordFlag(String s) {
        if (s == null) {
            return null;
        }
        String v = s.strip();
        if (v.isEmpty() || v.equals("0") || v.equals("null") || v.equals("nil") || v.equals("<nil>")) {
            return Boolean.FALSE;
        }
        Boolean flag = parseFlag(v);
        if (flag != null) {
            return flag;
        }
        return Boolean.TRUE;
    }

    // ==================== 数据类型 ====================

    /** 输出格式来源 */
    public enum Format {
        /** freekill-asio master 的新结构化格式 */
        NEW,
        /** 老版 {@code 1 , "名"} 格式 */
        LEGACY
    }

    /**
     * 在线玩家
     *
     * @param state 服务端 {@code Player::getStateString()} 的原样文本：
     *              online / trust / run / leave / robot / offline / invalid（不是数字状态码）
     */
    public record OnlinePlayer(String name, Integer id, Integer connId, String state, Format format) {
    }

    /** 房间 */
    public record Room(Integer id, String name, String mode, Boolean running, Boolean hasPassword, Format format) {
    }

    /** 拓展包行 */
    public record PackageRow(String name, String version, Boolean enabled) {
    }

    /**
     * 解析结果：显式区分「解析成功但没有条目」和「解析失败」。
     *
     * @param unknown       是否解析失败（无法识别任何一行）
     * @param items         成功解析出的条目
     * @param unparsedLines 未能识别的候选行（供前端提示"格式可能已变化"）
     * @param <T>           条目类型
     */
    public record Parsed<T>(boolean unknown, List<T> items, List<String> unparsedLines) {

        /** 是否解析成功（可能条目为空，即真的没有玩家/房间） */
        public boolean known() {
            return !unknown;
        }

        /** 解析失败（降级为「未知」）的构造 */
        public static <T> Parsed<T> unknownResult(List<String> unparsedLines) {
            return new Parsed<>(true, List.of(), unparsedLines == null ? List.of() : unparsedLines);
        }

        /** 解析成功的构造 */
        public static <T> Parsed<T> of(List<T> items) {
            return new Parsed<>(false, items == null ? List.of() : items, List.of());
        }

        /** 便捷：转成只含字符串字段的 Map 列表（供 Controller 直接序列化） */
        public List<Map<String, Object>> asMaps() {
            List<Map<String, Object>> list = new ArrayList<>(items.size());
            for (T item : items) {
                Map<String, Object> m = new LinkedHashMap<>();
                if (item instanceof OnlinePlayer p) {
                    m.put("name", p.name());
                    m.put("id", p.id());
                    m.put("connId", p.connId());
                    m.put("state", p.state());
                    m.put("format", p.format().name());
                } else if (item instanceof Room r) {
                    m.put("id", r.id());
                    m.put("name", r.name());
                    m.put("mode", r.mode());
                    m.put("running", r.running());
                    m.put("hasPassword", r.hasPassword());
                    m.put("format", r.format().name());
                } else if (item instanceof PackageRow p) {
                    m.put("name", p.name());
                    m.put("version", p.version());
                    m.put("enabled", p.enabled());
                } else {
                    m.put("value", item);
                }
                list.add(m);
            }
            return list;
        }
    }
}
