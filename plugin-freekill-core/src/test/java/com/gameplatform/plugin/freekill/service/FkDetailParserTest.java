package com.gameplatform.plugin.freekill.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * UDP {@code fkGetDetail} 响应解析测试（数组长度容错）
 *
 * <h3>协议（server_socket.cpp）</h3>
 * <pre>
 * [0] minClientVersion  最低客户端版本要求
 * [1] iconUrl           图标 URL
 * [2] description       服务器描述
 * [3] capacity          容量
 * [4] onlinePlayers     当前在线人数
 * [5] echo              请求里逗号之后的回显（忽略）
 * </pre>
 *
 * <h3>为什么容错是硬要求</h3>
 * 这是<b>位置敏感、无字段名</b>的裸数组。上游在中间插一个字段，后面全部错位——
 * 界面上就会出现「在线 890 人 / 容量 12」这种荒唐数字。因此：
 * <ul>
 *   <li><b>只取前 5 个</b>，第 6 个及以后一律忽略；</li>
 *   <li>少于 3 个元素 → 判定不可信（available=false）；</li>
 *   <li>元素 4 不是数字 → 在线人数置 null 并给出 warning，<b>不猜、不返回 0</b>。</li>
 * </ul>
 */
@DisplayName("UDP fkGetDetail 解析")
class FkDetailParserTest {

    /** 标准 6 元素响应（与源码 dump() 输出同形） */
    private static final String FULL_6 = "[\"0.5.22+\",\"https://example.com/icon.png\","
            + "\"欢迎来到新月杀\",100,37,\"127.0.0.1\"]";

    @Test
    @DisplayName("标准 6 元素：下标 4 是在线人数、下标 3 是容量、下标 0 是最低客户端版本")
    void parsesStandardResponse() {
        FkDetailParser.Detail d = FkDetailParser.parse(FULL_6.getBytes(StandardCharsets.UTF_8));

        assertThat(d.available()).isTrue();
        assertThat(d.minClientVersion()).isEqualTo("0.5.22+");
        assertThat(d.iconUrl()).isEqualTo("https://example.com/icon.png");
        assertThat(d.description()).isEqualTo("欢迎来到新月杀");
        assertThat(d.capacity()).isEqualTo(100);
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.elementCount()).isEqualTo(6);
        assertThat(d.warning()).isNull();
    }

    @Test
    @DisplayName("第 6 个元素（回显）被忽略，不影响前 5 个")
    void ignoresEchoElement() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,37,\"quit\\ngarbage\"]");
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.capacity()).isEqualTo(100);
    }

    // ==================== 长度容错 ====================

    @Test
    @DisplayName("5 元素（无回显）：正常解析")
    void parsesFiveElements() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,37]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.capacity()).isEqualTo(100);
        assertThat(d.elementCount()).isEqualTo(5);
    }

    @Test
    @DisplayName("7 元素（上游加字段）：只取前 5 个，不因多余字段失败")
    void toleratesExtraElements() {
        FkDetailParser.Detail d = FkDetailParser.parseText(
                "[\"0.5.22+\",\"i\",\"d\",100,37,\"echo\",\"newField\"]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.elementCount()).isEqualTo(7);
    }

    @Test
    @DisplayName("4 元素（缺在线人数）：容量可用、人数为 null，带 warning，不是 0")
    void toleratesMissingOnlinePlayers() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isNull();
        assertThat(d.capacity()).isEqualTo(100);
        assertThat(d.warning()).contains("缺少在线人数字段");
    }

    @Test
    @DisplayName("3 元素（协议下界）：描述可用、人数与容量都为 null")
    void toleratesMinimumElements() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\"]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isNull();
        assertThat(d.capacity()).isNull();
        assertThat(d.minClientVersion()).isEqualTo("0.5.22+");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[\"0.5.22+\"]", "[\"0.5.22+\",\"i\"]"})
    @DisplayName("少于 3 元素：判定不可信")
    void rejectsTooFewElements(String payload) {
        FkDetailParser.Detail d = FkDetailParser.parseText(payload);
        assertThat(d.available()).isFalse();
        assertThat(d.onlinePlayers()).isNull();
        assertThat(d.capacity()).isNull();
        assertThat(d.warning()).contains("少于协议下界");
    }

    // ==================== 错位检测 ====================

    @Test
    @DisplayName("元素 4 不是数字（上游插字段导致错位）：人数不猜、容量也作废、给 warning")
    void detectsMisalignment() {
        FkDetailParser.Detail d = FkDetailParser.parseText(
                "[\"0.5.22+\",\"i\",\"d\",100,\"unexpected-string\",\"echo\"]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isNull();
        assertThat(d.capacity()).isNull();
        assertThat(d.warning()).contains("错位");
    }

    @Test
    @DisplayName("元素 4 是负数/小数：拒绝而不是截断")
    void rejectsInvalidNumbers() {
        assertThat(FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,-1]").onlinePlayers()).isNull();
        assertThat(FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,3.7]").onlinePlayers()).isNull();
    }

    @Test
    @DisplayName("数字被序列化成字符串也能容忍（某些构建会这样）")
    void toleratesStringNumbers() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",\"100\",\"37\"]");
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.capacity()).isEqualTo(100);
    }

    @Test
    @DisplayName("在线人数为 0 是合法值（真空服 ≠ 未知）")
    void zeroIsValid() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,0]");
        assertThat(d.available()).isTrue();
        assertThat(d.onlinePlayers()).isEqualTo(0);
    }

    // ==================== 非法输入 ====================

    @ParameterizedTest
    @ValueSource(strings = {"not json at all", "<html>404</html>", "{", "{\"a\":1}", "null"})
    @DisplayName("非 JSON / 非数组：不可信且不抛异常")
    void rejectsNonJson(String payload) {
        FkDetailParser.Detail d = FkDetailParser.parseText(payload);
        assertThat(d.available()).isFalse();
        assertThat(d.onlinePlayers()).isNull();
    }

    @Test
    @DisplayName("null / 空字节：不可信")
    void handlesNullAndEmpty() {
        assertThat(FkDetailParser.parse(null).available()).isFalse();
        assertThat(FkDetailParser.parse(new byte[0]).available()).isFalse();
        assertThat(FkDetailParser.parseText(null).available()).isFalse();
        assertThat(FkDetailParser.parseText("   ").available()).isFalse();
    }

    @Test
    @DisplayName("元素 0 不是版本号：置 null 并给 warning（不影响人数）")
    void invalidVersionIsNulled() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"unexpected\",\"i\",\"d\",100,37]");
        assertThat(d.minClientVersion()).isNull();
        assertThat(d.onlinePlayers()).isEqualTo(37);
        assertThat(d.warning()).isNotNull();
    }

    @Test
    @DisplayName("null 字段不崩（描述为 null 是合法配置）")
    void toleratesNullFields() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",null,null,100,37]");
        assertThat(d.available()).isTrue();
        assertThat(d.description()).isNull();
        assertThat(d.iconUrl()).isNull();
        assertThat(d.onlinePlayers()).isEqualTo(37);
    }

    @Test
    @DisplayName("请求载荷以 fkGetDetail, 开头（服务端 starts_with 判断，逗号后任意）")
    void buildsValidRequest() {
        String request = new String(FkDetailParser.buildRequest(), StandardCharsets.UTF_8);
        assertThat(request).startsWith("fkGetDetail,");
        assertThat(request.length()).isGreaterThan("fkGetDetail,".length());
        assertThat(request).doesNotContain("\n");
    }

    @Test
    @DisplayName("容量为 0 时 hasCapacity() 为 false（不把 0 当上限）")
    void zeroCapacityIsNotUsable() {
        FkDetailParser.Detail d = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",0,0]");
        assertThat(d.hasCapacity()).isFalse();
        FkDetailParser.Detail ok = FkDetailParser.parseText("[\"0.5.22+\",\"i\",\"d\",100,0]");
        assertThat(ok.hasCapacity()).isTrue();
    }
}
