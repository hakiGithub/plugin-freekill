package com.gameplatform.plugin.freekill.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 控制台输出双格式解析测试（风险 R1）
 *
 * <h3>为什么必须两种格式都测</h3>
 * 老版（社区面板适配的）：{@code 1 , "玩家名"} —— 正则是 {@code  ([0-9]+) , "(.*)"}
 * 新版（freekill-asio master，{@code shell.cpp:113-115}）：{@code 玩家名 {id:1, connId:2, state:1}}
 * <p>
 * 社区面板只认老格式，<b>在 master 上已经彻底失效</b>（它会显示 0 个玩家，而不是报错）。
 * 本插件的解析器两种都认，并且<b>两种都不匹配时返回 unknown 而不是空列表</b>——
 * 「0 个在线玩家」和「解析不出来」在运维上必须区分开。
 */
@DisplayName("控制台输出解析")
class FkConsoleParserTest {

    @Nested
    @DisplayName("lsplayer 双格式")
    class Players {

        @Test
        @DisplayName("新版：{name} {id:, connId:, state:}（state 是字符串）")
        void parsesNewFormat() {
            String raw = "玩家甲 {id:12, connId:34, state:online}\n玩家乙 {id:56, connId:78, state:run}";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).hasSize(2);
            assertThat(parsed.items().get(0).name()).isEqualTo("玩家甲");
            assertThat(parsed.items().get(0).id()).isEqualTo(12);
            assertThat(parsed.items().get(0).connId()).isEqualTo(34);
            assertThat(parsed.items().get(0).state()).isEqualTo("online");
            assertThat(parsed.items().get(0).format()).isEqualTo(FkConsoleParser.Format.NEW);
            assertThat(parsed.items().get(1).name()).isEqualTo("玩家乙");
        }

        @Test
        @DisplayName("老版：1 , \"名字\"")
        void parsesLegacyFormat() {
            String raw = "12 , \"玩家甲\"\n56 , \"玩家乙\"";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).hasSize(2);
            assertThat(parsed.items().get(0).name()).isEqualTo("玩家甲");
            assertThat(parsed.items().get(0).id()).isEqualTo(12);
            assertThat(parsed.items().get(0).format()).isEqualTo(FkConsoleParser.Format.LEGACY);
        }

        @Test
        @DisplayName("老格式变体：逗号两侧空格数量不固定")
        void parsesLegacyFormatSpacingVariants() {
            assertThat(FkConsoleParser.parsePlayerLine("1,\"名字\"")).isNotNull();
            assertThat(FkConsoleParser.parsePlayerLine("1 ,\"名字\"")).isNotNull();
            assertThat(FkConsoleParser.parsePlayerLine("  1  ,  \"名字\"  ")).isNotNull();
        }

        @Test
        @DisplayName("新版缺 state 字段也能解析（state=null，不是 0）")
        void parsesNewFormatWithoutState() {
            FkConsoleParser.OnlinePlayer p = FkConsoleParser.parsePlayerLine("玩家甲 {id:1, connId:2}");
            assertThat(p).isNotNull();
            assertThat(p.name()).isEqualTo("玩家甲");
            assertThat(p.id()).isEqualTo(1);
            assertThat(p.connId()).isEqualTo(2);
            assertThat(p.state()).isNull();
        }

        @Test
        @DisplayName("空输出 = 真的没人（known 且空列表），不是 unknown")
        void emptyOutputMeansNoPlayers() {
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers("");
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).isEmpty();
            assertThat(parsed.asMaps()).isEmpty();
        }

        @Test
        @DisplayName("格式不认识 → unknown（绝不能当成 0 人）")
        void unknownFormatIsFlagged() {
            String raw = "some future format we cannot parse: {\"players\": []}";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);
            assertThat(parsed.unknown()).isTrue();
            assertThat(parsed.known()).isFalse();
            assertThat(parsed.items()).isEmpty();
            assertThat(parsed.unparsedLines()).isNotEmpty();
        }

        @Test
        @DisplayName("null 输出 → unknown")
        void nullOutputIsUnknown() {
            assertThat(FkConsoleParser.parsePlayers(null).unknown()).isTrue();
        }

        @Test
        @DisplayName("日志行被过滤掉，不当成玩家解析")
        void filtersLogLines() {
            String raw = "26-12-24 02:11:02.123456 RoomThread[I] 玩家乙[/1.2.3.4] logged in (uid=3,connid=4)\n"
                    + "玩家甲 {id:1, connId:2, state:1}";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).hasSize(1);
            assertThat(parsed.items().get(0).name()).isEqualTo("玩家甲");
        }

        @Test
        @DisplayName("夹着 ANSI 的输出也能解析")
        void handlesAnsi() {
            String raw = "\u001B[?2004l\r\n\u001B[K玩家甲 {id:1, connId:2, state:1}\r\n\u001B[?2004h";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).extracting(FkConsoleParser.OnlinePlayer::name).containsExactly("玩家甲");
        }

        @Test
        @DisplayName("真机输出：Shell[I] 前缀被剥掉后照常解析（空结果文案为 No online player.）")
        void parsesRealShellPrefixedOutput() {
            String raw = "lsplayer\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] Running command: 'lsplayer'\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] No online player.\r\n"
                    + "\u001B[?2004hfk-asio> read escape sequence\r\n";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).isEmpty();
        }

        @Test
        @DisplayName("真机非空输出：Current N ... are: 表头跳过，玩家行带 Shell[I] 前缀也能解析")
        void parsesRealShellPrefixedPlayers() {
            String raw = "26-12-27 23:41:26.577 Shell[I] Current 2 online player(s) are:\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] 玩家甲 {id:12, connId:34, state:online}\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] 玩家乙 {id:56, connId:78, state:run}\r\n"
                    + "fk-asio> ";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).extracting(FkConsoleParser.OnlinePlayer::name)
                    .containsExactly("玩家甲", "玩家乙");
            assertThat(parsed.items().get(0).state()).isEqualTo("online");
        }

        @Test
        @DisplayName("两种格式混在一起也能全部解析（版本切换期的过渡态）")
        void handlesMixedFormats() {
            String raw = "玩家甲 {id:1, connId:2, state:1}\n3 , \"玩家丙\"";
            FkConsoleParser.Parsed<FkConsoleParser.OnlinePlayer> parsed = FkConsoleParser.parsePlayers(raw);
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).extracting(FkConsoleParser.OnlinePlayer::name)
                    .containsExactly("玩家甲", "玩家丙");
        }

        @Test
        @DisplayName("名字不符合白名单的 {..} 片段不当成玩家（避免误吞日志片段）")
        void rejectsNonWhitelistedNames() {
            assertThat(FkConsoleParser.parsePlayerLine("a;b {id:1, connId:2, state:1}")).isNull();
            assertThat(FkConsoleParser.parsePlayerLine("a b {id:1, connId:2, state:1}")).isNull();
        }
    }

    @Nested
    @DisplayName("lsroom 双格式")
    class Rooms {

        @Test
        @DisplayName("新版：{id}, {name} {mode:, running=, pw:}")
        void parsesNewFormat() {
            String raw = "1, 标准场 {mode:normal, running=true, pw:<nil>}\n2, 密码房 {mode:1v1, running=false, pw:1234}";
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = FkConsoleParser.parseRooms(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).hasSize(2);
            FkConsoleParser.Room first = parsed.items().get(0);
            assertThat(first.id()).isEqualTo(1);
            assertThat(first.name()).isEqualTo("标准场");
            assertThat(first.mode()).isEqualTo("normal");
            assertThat(first.running()).isTrue();
            assertThat(first.hasPassword()).isFalse();
            assertThat(first.format()).isEqualTo(FkConsoleParser.Format.NEW);

            FkConsoleParser.Room second = parsed.items().get(1);
            assertThat(second.hasPassword()).isTrue();
            assertThat(second.running()).isFalse();
        }

        @Test
        @DisplayName("老版：1 , \"房间名\"")
        void parsesLegacyFormat() {
            String raw = "1 , \"标准场\"\n2 , \"密码房\"";
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = FkConsoleParser.parseRooms(raw);

            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).extracting(FkConsoleParser.Room::name)
                    .containsExactly("标准场", "密码房");
            assertThat(parsed.items().get(0).format()).isEqualTo(FkConsoleParser.Format.LEGACY);
            assertThat(parsed.items().get(0).mode()).isNull();
            assertThat(parsed.items().get(0).running()).isNull();
        }

        @Test
        @DisplayName("running 用 = 或 : 都能识别（两种写法都见过）")
        void acceptsBothRunningSeparators() {
            assertThat(FkConsoleParser.parseRoomLine("1, 房 {mode:1, running=1, pw:0}")).isNotNull();
            assertThat(FkConsoleParser.parseRoomLine("1, 房 {mode:1, running:1, pw:0}")).isNotNull();
        }

        @Test
        @DisplayName("空输出 = 真的没房间（known 且空列表）")
        void emptyMeansNoRooms() {
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = FkConsoleParser.parseRooms("");
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).isEmpty();
        }

        @Test
        @DisplayName("真机空结果：Shell[I] No running room. → 已知为空，不是 unknown")
        void realEmptyMessageMeansNoRooms() {
            String raw = "26-12-27 23:41:26.577 Shell[I] Running command: 'lsroom'\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] No running room.\r\n"
                    + "fk-asio> read escape sequence\r\n";
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = FkConsoleParser.parseRooms(raw);
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).isEmpty();
        }

        @Test
        @DisplayName("真机非空输出：Shell[I] 前缀的 Current N running rooms are: 与房间行")
        void parsesRealShellPrefixedRooms() {
            String raw = "26-12-27 23:41:26.577 Shell[I] Current 1 running rooms are:\r\n"
                    + "26-12-27 23:41:26.577 Shell[I] 1, 标准场 {mode:normal, running=true, pw:<nil>}\r\n";
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed = FkConsoleParser.parseRooms(raw);
            assertThat(parsed.unknown()).isFalse();
            assertThat(parsed.items()).hasSize(1);
            assertThat(parsed.items().get(0).name()).isEqualTo("标准场");
            assertThat(parsed.items().get(0).mode()).isEqualTo("normal");
            assertThat(parsed.items().get(0).hasPassword()).isFalse();
        }

        @Test
        @DisplayName("格式不认识 → unknown")
        void unknownFormatIsFlagged() {
            FkConsoleParser.Parsed<FkConsoleParser.Room> parsed =
                    FkConsoleParser.parseRooms("future format :: rooms=[]");
            assertThat(parsed.unknown()).isTrue();
            assertThat(parsed.items()).isEmpty();
        }
    }

    @Nested
    @DisplayName("pkgs 拓展包列表")
    class Packages {

        @Test
        @DisplayName("制表符分隔的三列：Name / Version / Enabled")
        void parsesTabSeparated() {
            String raw = "freekill-core\t0.6.1\tTrue\nutility\t1.2.0\tTrue\nold-pack\t0.1.0\tFalse";
            List<FkConsoleParser.PackageRow> rows = FkConsoleParser.parsePackages(raw);

            assertThat(rows).hasSize(3);
            assertThat(rows.get(0).name()).isEqualTo("freekill-core");
            assertThat(rows.get(0).version()).isEqualTo("0.6.1");
            assertThat(rows.get(0).enabled()).isTrue();
            assertThat(rows.get(2).enabled()).isFalse();
        }

        @Test
        @DisplayName("真机输出：Shell[I] 前缀 + 8 位 hash + 1/0 启用状态")
        void parsesRealShellPrefixedPackages() {
            String raw = "26-12-27 23:41:28.194 Shell[I] Running command: 'pkgs'\r\n"
                    + "26-12-27 23:41:28.200 Shell[I] Name\tVersion\t\tEnabled\r\n"
                    + "26-12-27 23:41:28.200 Shell[I] ------------------------------\r\n"
                    + "26-12-27 23:41:28.200 Shell[I] freekill-core\t3682a01f\t1\r\n"
                    + "26-12-27 23:41:28.200 Shell[I] utility\t222c61fa\t1\r\n"
                    + "fk-asio> read escape sequence\r\n";
            List<FkConsoleParser.PackageRow> rows = FkConsoleParser.parsePackages(raw);

            assertThat(rows).hasSize(2);
            assertThat(rows.get(0).name()).isEqualTo("freekill-core");
            assertThat(rows.get(0).version()).isEqualTo("3682a01f");
            assertThat(rows.get(0).enabled()).isTrue();
        }

        @Test
        @DisplayName("启用状态用 1/0 也能识别")
        void parsesNumericEnabled() {
            List<FkConsoleParser.PackageRow> rows =
                    FkConsoleParser.parsePackages("freekill-core  0.6.1  1");
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).enabled()).isTrue();
        }

        @Test
        @DisplayName("无法识别列时返回空列表（不抛异常）")
        void toleratesUnknownFormat() {
            assertThat(FkConsoleParser.parsePackages("something else entirely")).isEmpty();
            assertThat(FkConsoleParser.parsePackages(null)).isEmpty();
        }
    }

    @Nested
    @DisplayName("混流切分与噪声识别")
    class Anchoring {

        @Test
        @DisplayName("afterEcho 以最后一次命令回显为切分点（丢弃更早会话的同名命令输出）")
        void splitsAfterLastEcho() {
            String raw = "旧会话 fk-asio> lsplayer\r\n"
                    + "玩家0 {id:9, connId:9, state:1}\r\n"
                    + "fk-asio> lsplayer\r\n"
                    + "玩家甲 {id:1, connId:2, state:1}";
            String after = FkConsoleParser.afterEcho(raw, "lsplayer");
            assertThat(after).doesNotContain("玩家0");
            assertThat(after).contains("玩家甲");
        }

        @Test
        @DisplayName("afterEcho 找不到回显时原样返回（后续解析仍可能成功）")
        void echoMissingReturnsRaw() {
            String raw = "玩家甲 {id:1, connId:2, state:1}";
            assertThat(FkConsoleParser.afterEcho(raw, "lsplayer")).isEqualTo(raw);
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "2026-12-24 02:11:02.123456 Shell[I] lsplayer",
                "2026-12-24 02:11:02 Shell[W] something",
                "2026-12-24 02:11:02.1 MainThread[E] boom"
        })
        @DisplayName("spdlog 日志行能被识别")
        void detectsLogLines(String line) {
            assertThat(FkConsoleParser.isLogLine(line)).isTrue();
        }

        @ParameterizedTest
        @ValueSource(strings = {"lsplayer", "玩家甲 {id:1, connId:2, state:1}", "1, 房 {mode:1, running=1, pw:0}"})
        @DisplayName("数据行不会被误判成日志")
        void dataLinesAreNotLogs(String line) {
            assertThat(FkConsoleParser.isLogLine(line)).isFalse();
        }

        @Test
        @DisplayName("启动横幅与空提示符算噪声")
        void detectsNoise() {
            assertThat(FkConsoleParser.isNoise("Welcome to CLI. Enter 'help' for usage hints.")).isTrue();
            assertThat(FkConsoleParser.isNoise("fk-asio>")).isTrue();
            assertThat(FkConsoleParser.isNoise("")).isTrue();
            assertThat(FkConsoleParser.isNoise("玩家甲 {id:1}")).isFalse();
        }

        @Test
        @DisplayName("候选行过滤掉分隔线、用法提示")
        void filtersSeparatorsAndUsage() {
            List<String> lines = FkConsoleParser.candidateLines(String.join("\n",
                    "=====", "Usage: kick <name>", "玩家甲 {id:1, connId:2, state:1}"));
            assertThat(lines).containsExactly("玩家甲 {id:1, connId:2, state:1}");
        }
    }
}
