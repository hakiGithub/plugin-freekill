package com.gameplatform.plugin.freekill.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ANSI 转义与 readline 控制序列清洗器
 * <p>
 * 为什么必须有这一层：{@code src/main.cpp} 注册了 spdlog 的 {@code callback_sink}，
 * <b>每打一条日志前 {@code shell.clearLine()}、打完 {@code shell.redisplay()}</b>。
 * 所以任何从 stdout 抓到的内容都会夹着光标控制序列；GNU readline 自己还会输出
 * bracketed-paste 开关 {@code ESC[?2004h} / {@code ESC[?2004l}，以及写行为加锁用的
 * {@code ESC[?2004l} 前后夹包。社区面板 {@code FreeKill-Web-Panel/src/utils.py} 的
 * {@code rmSpecialChar()} 就是在做同一件事。
 * <p>
 * 本类实现的是<b>通用 ANSI/CSI/OSC 剥离</b>（比社区那种只删四个固定字符串更彻底），
 * 另外单独提供 readline 标记识别，供控制台通道做「输出边界切分」。
 *
 * <p>覆盖的序列类别：
 * <ul>
 *   <li>CSI：{@code ESC [ params intermediates final}（含 {@code ESC[K}、{@code ESC[?2004h}、
 *       {@code ESC[1;31m}）</li>
 *   <li>OSC：{@code ESC ] ... BEL} 或 {@code ESC ] ... ESC \}（设置标题/超链接）</li>
 *   <li>其它两字节/多字节 ESC 序列：{@code ESC (B}、{@code ESC =}、{@code ESC 7} 等</li>
 *   <li>DCS / SOS / PM / APC 字符串级序列（{@code ESC P} / {@code ESC X} / {@code ESC ^} / {@code ESC _}）</li>
 *   <li>8-bit C1 控制字符（0x9B CSI、0x9D OSC 等）</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class AnsiStripper {

    private AnsiStripper() {
    }

    /** CSI：ESC [ 参数(0x30-0x3F) 中间字节(0x20-0x2F) 终止字节(0x40-0x7E) */
    private static final Pattern CSI =
            Pattern.compile("\u001B\\[[0-?]*[ -/]*[@-~]");

    /** OSC：ESC ] 到 BEL 或 ST（ESC \\） */
    private static final Pattern OSC =
            Pattern.compile("\u001B\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)");

    /** DCS / SOS / PM / APC 字符串序列：ESC P|X|^|_ 到 ST */
    private static final Pattern ESC_STRING =
            Pattern.compile("\u001B[PX^_][^\u001B]*(?:\u001B\\\\)");

    /** 其它 ESC 序列：ESC + 单个中间/前缀字节 + 可选终止字节（如 ESC (B、ESC =、ESC 7、ESC M） */
    private static final Pattern ESC_OTHER =
            Pattern.compile("\u001B[ -/]*[0-~]");

    /** 8-bit C1 控制字符（0x9B CSI、0x9D OSC 等）；先用它们归一化为两字节形式 */
    private static final Pattern C1_TO_ESC =
            Pattern.compile("[\u009B\u009D]");

    /** 执行一次的完整替换链 */
    private static final Pattern[] STRIP_CHAIN = {CSI, OSC, ESC_STRING, ESC_OTHER};

    /**
     * readline 输出的固定标记：bracketed paste 开关与写行为加锁。
     * <p>
     * 这些是 {@code shell.cpp} 里 {@code rl_prep_terminal} / {@code rl_deprep_terminal}
     * 的副产物；抓输出时它们会把一行切成两段，所以既要剥掉、也要能在切分时识别。
     * <p>
     * 注意 {@code ESC[K}（清行尾）与 {@code ESC[2K}（清整行）都在 readline 重绘路径上，
     * 而 {@link #containsReadlineMarkers} 是按「字面量包含」判断的，
     * 所以这里必须把<b>两种</b>都列出来，不能只写 {@code ESC[K}。
     */
    private static final String[] READLINE_MARKERS = {
            "\u001B[?2004h", "\u001B[?2004l", "\u001B[K", "\u001B[2K", "\u001B[0K", "\u001B[1K",
            "\u001B[?25h", "\u001B[?25l"
    };

    /** 除 \n \t 外的全部 C0 控制字符 */
    private static final Pattern C0_CONTROL = Pattern.compile("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]");

    /**
     * 剥离 ANSI 转义序列与 readline 标记，返回纯文本。
     * <p>
     * 换行与制表符保留（控制台输出解析按行进行）；孤立 CR 归一化为换行
     * ——spdlog 的 stdout sink 格式串以 {@code \r} 开头并依赖 readline 重绘，
     * 剥掉控制序列后这些 CR 就变成了没有意义的行内回车。
     *
     * @param raw 原始输出，可为 null
     * @return 清洗后文本；入参为 null 时返回空字符串
     */
    public static String strip(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String text = C1_TO_ESC.matcher(raw).replaceAll("\u001B");
        for (Pattern p : STRIP_CHAIN) {
            text = p.matcher(text).replaceAll("");
        }
        for (String marker : READLINE_MARKERS) {
            text = text.replace(marker, "");
        }
        // 兜底：残留的裸 ESC 或其它 C0 控制字符（保留 \n \t）
        text = text.replace("\u001B", "");
        text = C0_CONTROL.matcher(text).replaceAll("");
        // 行内孤立 CR：\r\n 之外的 CR 视作换行
        text = text.replace("\r\n", "\n").replace('\r', '\n');
        return text;
    }

    /**
     * 按行剥离并去掉空行首尾与每行尾部空白。
     * <p>
     * 控制台输出解析专用的「紧一点」的清洗：行尾空白往往是 readline 清屏留下的，
     * 保留会让正则锚点 {@code $} 匹配不上。
     *
     * @param raw 原始输出
     * @return 清洗后的行列表（未做空行过滤，调用方按需过滤）
     */
    public static List<String> stripToLines(String raw) {
        String text = strip(raw);
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n", -1)) {
            lines.add(stripTrailing(line.strip()));
        }
        return lines;
    }

    /**
     * 判断文本里是否含 readline 输出标记（用于判断是不是控制台回显，而不是普通日志）。
     *
     * @param raw 原始文本
     * @return 含任一标记返回 true
     */
    public static boolean containsReadlineMarkers(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        for (String marker : READLINE_MARKERS) {
            if (raw.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 从一段「疑似 JSON」的控制台输出里抠出第一个完整的 JSON 值并反序列化。
     * <p>
     * 用途：控制台文本里夹着 JSON（如某些命令的回显），先用本类剥离控制字符，
     * 再尝试解析；解析失败一律返回 null，调用方降级为「未知」，绝不抛异常。
     *
     * @param raw   原始输出
     * @param clazz 目标类型
     * @param mapper Jackson 实例
     * @param <T>   目标类型
     * @return 解析结果；失败返回 null
     */
    public static <T> T tryParseJson(String raw, Class<T> clazz, ObjectMapper mapper) {
        String text = strip(raw).strip();
        if (text.isEmpty()) {
            return null;
        }
        int start = text.indexOf('{');
        int arrStart = text.indexOf('[');
        if (arrStart >= 0 && (start < 0 || arrStart < start)) {
            start = arrStart;
        }
        if (start < 0) {
            return null;
        }
        for (int end = text.length(); end > start; end--) {
            char c = text.charAt(end - 1);
            if (c != '}' && c != ']') {
                continue;
            }
            try {
                JsonNode node = mapper.readTree(text.substring(start, end));
                if (node == null) {
                    continue;
                }
                return mapper.convertValue(node, clazz);
            } catch (Exception ignored) {
                // 继续向前缩短，尝试更小的合法前缀
            }
        }
        return null;
    }

    /** 数列匹配：剥离后按行返回关键字所在的行（去 ANSI 后做简单文本查询时的工具） */
    public static List<String> keywordLines(String raw, String keyword) {
        List<String> result = new ArrayList<>();
        for (String line : stripToLines(raw)) {
            if (!line.isEmpty() && line.contains(keyword)) {
                result.add(line);
            }
        }
        return result;
    }

    private static String stripTrailing(String line) {
        int end = line.length();
        while (end > 0 && Character.isWhitespace(line.charAt(end - 1))) {
            end--;
        }
        return line.substring(0, end);
    }

    /**
     * 处理退格：{@code ab\b c} → {@code ac}（模拟终端行为）。
     * <p>
     * readline 的 {@code clearLine()} 用 {@code \r ESC[K} 清行，
     * 但某些终端能力探测组合下会用退格回删，日志重绘也可能夹杂。
     * 只会回删非换行字符，避免把整行结构吃掉。
     *
     * <p><b>注意</b>：{@link #strip(String)} 已经把退格当 C0 控制字符删除，
     * 所以这个方法在 strip 之后调用只会得到「删除若干字符」的结果；
     * 需要真实回删语义时应在 strip <b>之前</b>处理原始文本。
     */
    public static String applyBackspaces(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (text.indexOf('\b') < 0) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\b') {
                if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
                    out.deleteCharAt(out.length() - 1);
                }
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** 命名分组的小工具：提取 {@code matcher.group(name)} 并做 null → fallback 处理 */
    static String group(Matcher m, String name, String fallback) {
        try {
            String v = m.group(name);
            return v == null ? fallback : v;
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
