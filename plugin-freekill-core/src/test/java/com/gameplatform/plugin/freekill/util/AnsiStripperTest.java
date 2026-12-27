package com.gameplatform.plugin.freekill.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ANSI 清洗单元测试
 *
 * <p>依据：{@code main.cpp} 注册了 spdlog {@code callback_sink}，每打一条日志前
 * {@code shell.clearLine()}、打完 {@code shell.redisplay()}；readline 自己还会输出
 * bracketed-paste 开关。所以控制台抓到的文本一定夹着这些序列——不剥掉，
 * 后面所有正则都匹配不上（社区面板专门写了 {@code rmSpecialChar} 就是为此）。
 */
@DisplayName("ANSI 清洗")
class AnsiStripperTest {

    @Test
    @DisplayName("剥掉 readline bracketed-paste 开关与清屏序列（社区面板实际遇到的那几个）")
    void stripsReadlineMarkers() {
        String raw = "\u001B[?2004h" + "fk-asio> " + "\u001B[?2004l" + " lsplayer\r\n"
                + "\u001B[K" + "玩家甲 {id:1, connId:2, state:1}\u001B[?2004h";

        String cleaned = AnsiStripper.strip(raw);

        assertThat(cleaned).doesNotContain("\u001B");
        assertThat(cleaned).doesNotContain("[?2004h").doesNotContain("[?2004l").doesNotContain("[K");
        assertThat(cleaned).contains("玩家甲 {id:1, connId:2, state:1}");
    }

    @Test
    @DisplayName("剥掉 SGR 颜色序列")
    void stripsColorSequences() {
        String raw = "\u001B[1;31mERROR\u001B[0m \u001B[38;5;196mred\u001B[39m plain";
        assertThat(AnsiStripper.strip(raw)).isEqualTo("ERROR red plain");
    }

    @Test
    @DisplayName("剥掉 OSC 序列（标题/超链接，以 BEL 或 ST 结尾）")
    void stripsOscSequences() {
        String bel = "\u001B]0;title\u0007text";
        String st = "\u001B]8;;http://example.com\u001B\\link\u001B]8;;\u001B\\";
        assertThat(AnsiStripper.strip(bel)).isEqualTo("text");
        assertThat(AnsiStripper.strip(st)).isEqualTo("link");
    }

    @Test
    @DisplayName("剥掉 DCS/APC 字符串序列与两字节 ESC 序列")
    void stripsOtherEscSequences() {
        String raw = "\u001BP1$r\u001B\\after\u001B(Bx\u001B=y";
        String cleaned = AnsiStripper.strip(raw);
        assertThat(cleaned).doesNotContain("\u001B").doesNotContain("P1$r");
        assertThat(cleaned).contains("after").contains("x").contains("y");
    }

    @Test
    @DisplayName("保留换行与制表符，孤立 CR 归一化为换行")
    void keepsNewlinesAndTabs() {
        String raw = "a\tb\r\nc\rd";
        assertThat(AnsiStripper.strip(raw)).isEqualTo("a\tb\nc\nd");
    }

    @Test
    @DisplayName("退格被当作控制字符剔除（strip 之后不残留 \\b）")
    void removesBackspaceControlChar() {
        // strip() 是「控制序列剥离」，\b 属于 C0 控制字符，规范上就该在这里被删掉；
        // 需要「退格回删前一个字符」语义的场景由 stripToLines 之外的调用方自行处理。
        assertThat(AnsiStripper.strip("abc\bd")).isEqualTo("abcd");
        assertThat(AnsiStripper.strip("abc\bd")).doesNotContain("\b");
    }

    @Test
    @DisplayName("null / 空串安全")
    void handlesNullAndEmpty() {
        assertThat(AnsiStripper.strip(null)).isEmpty();
        assertThat(AnsiStripper.strip("")).isEmpty();
        assertThat(AnsiStripper.stripToLines(null)).isEmpty();
        assertThat(AnsiStripper.containsReadlineMarkers(null)).isFalse();
    }

    @Test
    @DisplayName("幂等：洗两遍结果不变")
    void isIdempotent() {
        String raw = "\u001B[?2004h\u001B[1;32mhello\u001B[0m\u001B[K world\r\n";
        String once = AnsiStripper.strip(raw);
        assertThat(AnsiStripper.strip(once)).isEqualTo(once);
    }

    @Test
    @DisplayName("stripToLines 去行尾空白（readline 清屏会留下尾部空格，破坏 ^...$ 锚点）")
    void stripToLinesTrimsTrailingSpaces() {
        // 注意：stripToLines 不做空行过滤，保留 split 语义（调用方按需过滤），
        // 所以末尾换行会多出一个空元素
        String raw = "\u001B[K玩家甲 {id:1, connId:2, state:1}   \u001B[K\n\u001B[K  ";
        List<String> lines = AnsiStripper.stripToLines(raw);
        assertThat(lines).containsExactly("玩家甲 {id:1, connId:2, state:1}", "");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\u001B[?2004h",
            "text\u001B[?2004l",
            "text\u001B[K",
            "text\u001B[2K",
            "text\u001B[?25h"
    })
    @DisplayName("containsReadlineMarkers 能识别 readline 输出标记")
    void detectsReadlineMarkers(String raw) {
        assertThat(AnsiStripper.containsReadlineMarkers(raw)).isTrue();
    }

    @Test
    @DisplayName("普通文本不含 readline 标记")
    void plainTextHasNoMarkers() {
        assertThat(AnsiStripper.containsReadlineMarkers("lsplayer\r\n玩家甲 {id:1}")).isFalse();
    }

    @Test
    @DisplayName("真实混流样本：日志 + 命令回显 + ANSI 都能洗成可解析文本")
    void stripsRealisticMixedOutput() {
        String raw = String.join("\r\n",
                "\u001B[?2004l",
                "2026-12-24 02:11:02.123456 Shell[I] lsplayer",
                "\u001B[K玩家甲 {id:1, connId:2, state:1}",
                "2026-12-24 02:11:02.223456 Shell[I] 玩家乙[/1.2.3.4] logged in (uid=3,connid=4)",
                "\u001B[K玩家乙 {id:3, connId:4, state:2}",
                "\u001B[?2004h");
        List<String> lines = AnsiStripper.stripToLines(raw);
        assertThat(lines).anySatisfy(l -> assertThat(l).isEqualTo("玩家甲 {id:1, connId:2, state:1}"));
        assertThat(lines).anySatisfy(l -> assertThat(l).isEqualTo("玩家乙 {id:3, connId:4, state:2}"));
        assertThat(lines).allSatisfy(l -> assertThat(l).doesNotContain("\u001B"));
    }
}
