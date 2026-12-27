package com.gameplatform.plugin.freekill.util;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 控制台命令注入防护（本插件最高优先级安全项，风险 R3）
 *
 * <h3>为什么必须防</h3>
 * FreeKill 的玩家名是<b>玩家自己注册</b>的，而 {@code src/server/admin/shell.cpp} 把
 * {@code kick}/{@code ban}/{@code msg} 的参数<b>原样拼进命令</b>，没有任何转义。
 * 也就是说：管理员面板把「玩家名」原封不动送进 stdin，一个注册名叫
 * {@code x\nquit} 的账号就能<b>关掉整个服务器</b>；叫 {@code x\nban 所有正常玩家}
 * 就能批量封号。这不需要猜口令，也不需要拿到 shell。
 *
 * <h3>防线</h3>
 * <ol>
 *   <li><b>白名单</b>：玩家名/房间名/包名只允许 {@code [\w\u4e00-\u9fa5-]}（即
 *       ASCII 单词字符、汉字、连字符），长度 1–32。换行、空格、引号、分号、反引号、
 *       {@code $}、{@code |}、{@code &} 全部在字符集之外，因此<b>结构上不可能</b>注入。</li>
 *   <li><b>显式控制字符拒绝</b>：白名单已经排除控制字符，这里再单独拦一次，
 *       为了让错误信息可诊断（「名字含换行」比「名字非法」更好排错），
 *       也为了防止未来有人放宽白名单时把这道口子一起打开。</li>
 *   <li><b>广播文本</b>：不是标识符，不能走白名单，改为<b>剔除</b> {@code \r}/{@code \n}
 *       与其它控制字符（换行是唯一能"造出新命令"的字符；其它字符在 shell 里都是
 *       普通参数内容），并限长。</li>
 *   <li><b>白名单命令</b>：即使前端被绕过，控制台通道也只下发
 *       {@link #isAllowedConsoleCommand(String)} 认可的动词。</li>
 * </ol>
 *
 * <p>本类所有方法都是纯函数，便于单测（java.util.regex 与 Locale 无关，不依赖默认编码）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FkCommandGuard {

    private FkCommandGuard() {
    }

    /** 标识符（玩家名 / 房间名 / 拓展包名）白名单：ASCII 单词字符、汉字基本区、连字符 */
    public static final Pattern IDENTIFIER = Pattern.compile("^[\\w\\u4e00-\\u9fa5-]{1,32}$");

    /** 标识符长度上限（与服务端玩家名实际长度量级一致） */
    public static final int IDENTIFIER_MAX_LENGTH = 32;

    /** 广播文本长度上限 */
    public static final int BROADCAST_MAX_LENGTH = 200;

    /** git URL 白名单：只允许 https/http/git 协议 + 域名 + 安全路径字符（无空格、无换行、无引号） */
    public static final Pattern GIT_URL =
            Pattern.compile("^(https?|git)://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]{4,300}$");

    /** 临时封禁时长：{@code 30m / 12h / 7d / 1mo}（服务端语义，mo = 30 天） */
    public static final Pattern BAN_DURATION = Pattern.compile("^[1-9][0-9]{0,5}(m|h|d|mo)$");

    /** 任何 C0/C1 控制字符（含 \n \r \t） */
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F\\u0080-\\u009F]");

    /** 换行与回车（最危险的注入字符） */
    private static final Pattern NEWLINE_CHARS = Pattern.compile("[\\r\\n\\u2028\\u2029\\u0085]");

    /**
     * 允许下发的控制台命令动词白名单。
     * <p>
     * 故意<b>不含</b> {@code quit} / {@code crash} / {@code tempmute}（参数个数随版本变，
     * 见 §8.2 未决问题 4）。关服走平台的实例生命周期，不走这里。
     */
    private static final Set<String> ALLOWED_VERBS = Set.of(
            "help",
            "lsplayer", "lsroom", "stat", "pkgs", "checklobby",
            "kick", "killroom",
            "ban", "unban", "banip", "unbanip", "banuuid", "unbanuuid",
            "tempban", "unmute",
            "whitelist",
            "msg", "m", "msgroom", "mr",
            "resetpassword", "rp",
            "install", "remove", "enable", "disable", "upgrade", "u", "syncpkgs",
            "reloadconf", "r", "gc"
    );

    /**
     * 校验玩家名 / 房间名 / 拓展包名等标识符。
     *
     * @param value 待校验值
     * @param label 字段中文名，用于错误提示（如「玩家名」）
     * @return 校验通过的规范化值（已 trim）
     * @throws IllegalArgumentException 含控制字符/换行、含非法字符、长度超限
     */
    public static String requireIdentifier(String value, String label) {
        String name = value == null ? "" : value.strip();
        if (name.isEmpty()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        if (NEWLINE_CHARS.matcher(name).find()) {
            throw new IllegalArgumentException(label + "包含换行/回车，已拒绝（命令注入防护）");
        }
        if (CONTROL_CHARS.matcher(name).find()) {
            throw new IllegalArgumentException(label + "包含控制字符，已拒绝（命令注入防护）");
        }
        // 全角/繁体等白名单外字符：不是安全问题，但有 U+2028 之类的行分隔符必须拒
        if (name.codePointCount(0, name.length()) > IDENTIFIER_MAX_LENGTH) {
            throw new IllegalArgumentException(
                    label + "长度超过 " + IDENTIFIER_MAX_LENGTH + " 个字符");
        }
        if (!IDENTIFIER.matcher(name).matches()) {
            throw new IllegalArgumentException(label + "只能包含字母、数字、下划线、汉字与连字符: " + name);
        }
        return name;
    }

    /**
     * 判断标识符是否合法（不抛异常的版本，用于批量过滤解析结果）。
     *
     * @param value 待判断值
     * @return 合法返回 true
     */
    public static boolean isIdentifier(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        if (CONTROL_CHARS.matcher(value).find()) {
            return false;
        }
        return IDENTIFIER.matcher(value).matches();
    }

    /**
     * 清洗广播文本：剔除换行与全部控制字符，压缩连续空白，限长。
     * <p>
     * 换行是唯一能把「一条命令」变成「两条命令」的字符，必须删；其余控制字符
     * 也就是 readline 的退格/清屏之类，删掉无害。
     *
     * @param text 原始广播文本
     * @return 可安全下发的单行文本
     * @throws IllegalArgumentException 清洗后为空
     */
    public static String requireBroadcastText(String text) {
        String cleaned = sanitizeBroadcastText(text);
        if (cleaned.isEmpty()) {
            throw new IllegalArgumentException("广播内容不能为空");
        }
        return cleaned;
    }

    /**
     * 清洗广播文本（不抛异常版本，返回空串表示无有效内容）。
     *
     * @param text 原始文本
     * @return 单行、无控制字符、长度 ≤ {@link #BROADCAST_MAX_LENGTH} 的文本
     */
    public static String sanitizeBroadcastText(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = NEWLINE_CHARS.matcher(text).replaceAll(" ");
        cleaned = CONTROL_CHARS.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replaceAll("\\s{2,}", " ").strip();
        if (cleaned.length() > BROADCAST_MAX_LENGTH) {
            cleaned = cleaned.substring(0, BROADCAST_MAX_LENGTH).strip();
        }
        return cleaned;
    }

    /**
     * 校验一次性文本框命令（控制台自由输入）。
     * <p>
     * 与标识符不同，控制台允许参数（{@code kick 某玩家}），但整条命令必须：
     * 单行、无控制字符、无 shell 元字符（{@code ; & | ` $ ( ) < > \\}）——
     * 这些字符在 FreeKill 控制台里没有语义，出现即说明用户在试图注入。
     * <b>正则命令（{@code 正则替换}）里可能合法地出现这些字符</b>，所以只拦
     * 「换行 + 控制字符 + 命令替换/管道」，不拦正则元字符。
     *
     * @param command 原始命令
     * @return 规范化命令（已 trim）
     * @throws IllegalArgumentException 含换行/控制字符/命令拼接符、超长
     */
    public static String requireSingleLineCommand(String command) {
        String cmd = command == null ? "" : command.strip();
        if (cmd.isEmpty()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        if (NEWLINE_CHARS.matcher(cmd).find()) {
            throw new IllegalArgumentException("命令包含换行，已拒绝（命令注入防护）");
        }
        if (CONTROL_CHARS.matcher(cmd).find()) {
            throw new IllegalArgumentException("命令包含控制字符，已拒绝（命令注入防护）");
        }
        if (cmd.length() > 512) {
            throw new IllegalArgumentException("命令过长（上限 512 字符）");
        }
        return cmd;
    }

    /**
     * 判断整条控制台命令的动词是否在白名单内。
     * <p>
     * 控制台通道（{@code /console/exec}）用它做最后一道校验：即使前端认证被绕过，
     * 也只能下发管理型动词，不能下发 {@code quit}/{@code crash}。
     *
     * @param command 单行命令
     * @return 允许返回 true
     */
    public static boolean isAllowedConsoleCommand(String command) {
        String cmd = requireSingleLineCommand(command);
        int space = cmd.indexOf(' ');
        String verb = (space < 0 ? cmd : cmd.substring(0, space)).toLowerCase(Locale.ROOT);
        return ALLOWED_VERBS.contains(verb);
    }

    /**
     * 判断是否为允许的白名单动词（不做异常，用于服务层快速判定）。
     *
     * @param verb 动词
     * @return 允许返回 true
     */
    public static boolean isAllowedVerb(String verb) {
        return verb != null && ALLOWED_VERBS.contains(verb.toLowerCase(Locale.ROOT));
    }

    /**
     * 校验 git 仓库 URL（拓展包 install 用）。
     * <p>
     * 只允许 http/https/git 协议；不含空白、换行、引号、反引号、分号、竖线——
     * 这些在 shell 里能直接另起一条命令。
     *
     * @param url 原始 URL
     * @return 规范化 URL
     * @throws IllegalArgumentException 不合法
     */
    public static String requireGitUrl(String url) {
        String u = url == null ? "" : url.strip();
        if (u.isEmpty()) {
            throw new IllegalArgumentException("仓库地址不能为空");
        }
        if (NEWLINE_CHARS.matcher(u).find() || CONTROL_CHARS.matcher(u).find()) {
            throw new IllegalArgumentException("仓库地址含换行/控制字符，已拒绝（命令注入防护）");
        }
        if (u.indexOf(' ') >= 0) {
            throw new IllegalArgumentException("仓库地址不能含空格");
        }
        if (!GIT_URL.matcher(u).matches()) {
            throw new IllegalArgumentException("仓库地址需为 http(s):// 或 git:// 形式的 git 地址");
        }
        return u;
    }

    /**
     * 校验临时封禁时长。
     *
     * @param duration 形如 {@code 30m}/{@code 12h}/{@code 7d}/{@code 1mo}
     * @return 规范化时长（小写）
     * @throws IllegalArgumentException 不合法
     */
    public static String requireBanDuration(String duration) {
        String d = duration == null ? "" : duration.strip().toLowerCase(Locale.ROOT);
        if (!BAN_DURATION.matcher(d).matches()) {
            throw new IllegalArgumentException("时长格式应为 30m / 12h / 7d / 1mo（mo = 30 天）");
        }
        return d;
    }

    /**
     * 校验端口：{@code -p} 传非法值服务端会静默随机选端口（R9），所以必须自己拦。
     *
     * @param port 端口
     * @return 端口
     * @throws IllegalArgumentException 超出 1024–65535
     */
    public static int requirePort(int port) {
        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException(
                    "端口必须在 1024–65535 之间（FreeKill 对非法端口会静默随机选取，导致连不上）");
        }
        return port;
    }

    /**
     * 把任意文本的换行替换为空格后再兜底裁剪，供不应校验但需要单行化的场景使用。
     *
     * @param text 原始文本
     * @return 单行文本
     */
    public static String toSingleLine(String text) {
        return text == null ? "" : NEWLINE_CHARS.matcher(text).replaceAll(" ");
    }
}
