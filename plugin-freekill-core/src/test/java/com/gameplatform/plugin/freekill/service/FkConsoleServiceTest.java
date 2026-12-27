package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.util.FkCommandGuard;
import com.gameplatform.plugin.service.FileAccessService;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 控制台通道测试
 *
 * <p>用假的 {@link InstanceQueryService} 捕获「真正下发给宿主的那条命令」，
 * 从而在<b>没有真实服务器</b>的情况下证明：
 * <ol>
 *   <li>含换行的玩家名<b>根本没有机会</b>出现在下发的命令里（在服务层就被拒）；</li>
 *   <li>正常命令被正确包进宿主机 {@code script -q -c 'docker attach <容器>'} 的 pty 会话；</li>
 *   <li>输出里的 ANSI / 日志混流 / 哨兵都被清干净。</li>
 * </ol>
 */
@DisplayName("控制台通道")
class FkConsoleServiceTest {

    private RecordingInstanceQueryService instanceQuery;
    private RecordingFileAccessService fileAccess;
    private FkConsoleService consoleService;

    @BeforeEach
    void setUp() {
        instanceQuery = new RecordingInstanceQueryService();
        fileAccess = new RecordingFileAccessService();
        consoleService = new FkConsoleService(instanceQuery, fileAccess);
    }

    // ==================== 注入防护端到端 ====================

    @Test
    @DisplayName("含换行的玩家名：服务层拒绝，且没有任何命令到达宿主")
    void newlineInPlayerNameNeverReachesHost() {
        assertThatThrownBy(() -> consoleService.execute(1L, "kick 黑客\nquit"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(fileAccess.executed).isEmpty();
        assertThat(instanceQuery.executed).isEmpty();
    }

    @Test
    @DisplayName("quit / crash 不在白名单：拒绝且不下发（关服走平台实例生命周期）")
    void dangerousVerbRejectedBeforeTransport() {
        assertThatThrownBy(() -> consoleService.execute(1L, "quit"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不允许");
        assertThatThrownBy(() -> consoleService.execute(1L, "crash"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(fileAccess.executed).isEmpty();
        assertThat(instanceQuery.executed).isEmpty();
    }

    @Test
    @DisplayName("命令经宿主机 script + docker attach 注入容器主 pty，提示符后 Ctrl-P Ctrl-Q 分离")
    void wrapsCommandIntoDockerExec() {
        consoleService.execute(1L, "lsplayer");

        // 走宿主机命令通道直发 script/docker attach，不经过 compose 适配器的 executeCommand
        // （后者会包成 docker compose exec <service> docker exec ...，并因缺 serviceName 报「未指定服务名称」）
        assertThat(instanceQuery.executed).isEmpty();
        assertThat(fileAccess.executed).hasSize(1);
        String remote = fileAccess.executed.get(0);
        assertThat(remote).startsWith("bash -c '");
        assertThat(remote).contains("script -q -c");
        assertThat(remote).contains("docker attach $CONTAINER");
        assertThat(remote).contains("Running command:");
        assertThat(remote).contains("fk-asio> ");
        // 脚本整体被 shellQuote 单引号包裹，内部单引号会转义成 '\''；这里只断言 detach 键的转义序列本身
        assertThat(remote).contains("\\020\\021");
        assertThat(remote).doesNotContain("\\004"); // 不能发 EOF（Ctrl-D 会被 readline 当成退出 → 关服）
        assertThat(remote).doesNotContain("docker exec");
        // 命令/容器名/等待 tick 作为位置参数传入
        assertThat(remote).endsWith("' bash 'lsplayer' 'freekill' " + ((FreekillConstants.CONSOLE_TIMEOUT_MS - 3000L) / 200L));
    }

    @Test
    @DisplayName("单引号被转义，用户内容无法逃出 bash 参数")
    void singleQuoteIsEscaped() {
        // shellQuote 是第二道防线：即使内容含单引号（或将来白名单被放宽），
        // 也不会提前闭合 bash -c 的单引号参数
        assertThat(FkConsoleService.shellQuote("a'b")).isEqualTo("'a'\\''b'");
        assertThat(FkConsoleService.shellQuote("rm -rf /;quit")).isEqualTo("'rm -rf /;quit'");
        assertThat(FkConsoleService.shellQuote(null)).isEqualTo("''");

        // 走默认超时的路径，确认下发命令里确实带上了转义后的形式
        consoleService.executeRaw(1L, "msg 单引号", FreekillConstants.CONSOLE_TIMEOUT_MS);
        String remote = fileAccess.executed.get(0);
        assertThat(remote).endsWith("' bash 'msg 单引号' 'freekill' " + ((FreekillConstants.CONSOLE_TIMEOUT_MS - 3000L) / 200L));
        consoleService.executeRaw(1L, "msg a'b", FreekillConstants.CONSOLE_TIMEOUT_MS);
        assertThat(fileAccess.executed.get(1)).contains("'msg a'\\''b'");
    }

    // ==================== 输出清洗 ====================

    @Test
    @DisplayName("真实 attach 抓屏：剥 ANSI、丢回显/提示符/其它线程日志、保留 Shell 消息体")
    void cleansOutput() {
        String raw = "\u001B[?2004l\r\n"
                + "lsplayer\r\n"
                + "lsplayer\r\n"
                + "26-12-27 23:41:26.577 Shell[I] Running command: 'lsplayer'\r\n"
                + "26-12-27 23:41:26.577 Shell[I] No online player.\r\n"
                + "26-12-27 23:41:26.578 RoomThread[I] room noise\r\n"
                + "\u001B[?2004hfk-asio> read escape sequence\r\n";

        String cleaned = FkConsoleService.clean(raw, null, "lsplayer");

        assertThat(cleaned).isEqualTo("No online player.");
        assertThat(cleaned).doesNotContain("\u001B");
        assertThat(cleaned).doesNotContain("Running command");
        assertThat(cleaned).doesNotContain("read escape sequence");
        assertThat(cleaned).doesNotContain("room noise");
    }

    @Test
    @DisplayName("有数据时保留表头与数据行，并剥掉 spdlog 前缀")
    void cleansOutputKeepsShellMessages() {
        String raw = "26-12-27 23:41:26.577 Shell[I] Current 1 online player(s) are:\r\n"
                + "26-12-27 23:41:26.577 Shell[I] 玩家甲 {id:1, connId:2, state:online}\r\n"
                + "\u001B[?2004hfk-asio> \r\n";

        String cleaned = FkConsoleService.clean(raw, null, "lsplayer");

        assertThat(cleaned).isEqualTo("Current 1 online player(s) are:\n玩家甲 {id:1, connId:2, state:online}");
    }

    @Test
    @DisplayName("哨兵截断语义保留（兼容旧宿主输出）")
    void cleanTruncatesAtSentinel() {
        String sentinel = "_SENT_";
        String raw = "2026-12-24 02:11:02.123456 Shell[I] 玩家甲 {id:1, connId:2, state:online}\r\n"
                + sentinel + "\r\n"
                + "trailing garbage";

        String cleaned = FkConsoleService.clean(raw, sentinel);

        assertThat(cleaned).contains("玩家甲 {id:1, connId:2, state:online}");
        assertThat(cleaned).doesNotContain(sentinel);
        assertThat(cleaned).doesNotContain("trailing garbage");
    }

    @Test
    @DisplayName("宿主适配器的错误尾巴被保留（排障需要）")
    void keepsAdapterErrors() {
        String cleaned = FkConsoleService.clean("错误: no such container", null);
        assertThat(cleaned).contains("错误: no such container");
    }

    @Test
    @DisplayName("null 输出安全")
    void handlesNullOutput() {
        assertThat(FkConsoleService.clean(null, null)).isEmpty();
    }

    // ==================== 历史 ====================

    @Test
    @DisplayName("命令历史：最新在前，静默执行不入历史")
    void historyRecordsOnlyUserCommands() {
        consoleService.execute(1L, "lsplayer");
        consoleService.execute(1L, "lsroom");
        consoleService.executeSilent(1L, "stat");

        List<FkConsoleService.ConsoleEntry> history = consoleService.history(1L, 10);
        assertThat(history).extracting(FkConsoleService.ConsoleEntry::command)
                .containsExactly("lsroom", "lsplayer");
    }

    @Test
    @DisplayName("历史按实例隔离")
    void historyIsPerInstance() {
        consoleService.execute(1L, "lsplayer");
        assertThat(consoleService.history(2L, 10)).isEmpty();
    }

    @Test
    @DisplayName("清空历史")
    void clearHistory() {
        consoleService.execute(1L, "lsplayer");
        consoleService.clearHistory(1L);
        assertThat(consoleService.history(1L, 10)).isEmpty();
    }

    // ==================== 容器名与自检 ====================

    @Test
    @DisplayName("容器名优先取 configInfo.containerName")
    void resolvesContainerFromConfig() {
        instanceQuery.vo.setConfigInfo(Map.of("containerName", "fk-prod"));
        assertThat(consoleService.resolveContainerName(1L)).isEqualTo("fk-prod");
    }

    @Test
    @DisplayName("容器名兼容部署变量大写键 CONTAINER_NAME（真实 configInfo 形状）")
    void resolvesContainerFromUppercaseDeployVariable() {
        instanceQuery.vo.setConfigInfo(Map.of("CONTAINER_NAME", "fk-env"));
        assertThat(consoleService.resolveContainerName(1L)).isEqualTo("fk-env");
    }

    @Test
    @DisplayName("容器名回落到默认值 freekill")
    void resolvesContainerDefault() {
        assertThat(consoleService.resolveContainerName(1L)).isEqualTo("freekill");
    }

    @Test
    @DisplayName("自检成功：help 有输出")
    void testConnectionOk() {
        fileAccess.reply = "usage: help [cmd]";
        FkConsoleService.ChannelStatus status = consoleService.testConnection(1L);
        assertThat(status.ok()).isTrue();
        assertThat(status.message()).contains("正常");
    }

    @Test
    @DisplayName("自检失败：无输出时提示检查 tty/stdin_open（R2）")
    void testConnectionFailsWithoutTty() {
        fileAccess.reply = "";
        FkConsoleService.ChannelStatus status = consoleService.testConnection(1L);
        assertThat(status.ok()).isFalse();
        assertThat(status.message()).contains("tty").contains("stdin_open");
    }

    @Test
    @DisplayName("自检异常：宿主报错时降级为不可用而不是抛出去")
    void testConnectionHandlesException() {
        fileAccess.failure = new IllegalStateException("container not running");
        FkConsoleService.ChannelStatus status = consoleService.testConnection(1L);
        assertThat(status.ok()).isFalse();
        assertThat(status.message()).contains("container not running");
    }

    @Test
    @DisplayName("长命令走主机命令通道（绕过适配器 60s 内嵌超时）")
    void longCommandUsesHostChannel() {
        consoleService.executeRaw(1L, "install https://gitee.com/Qsgs-Fans/freekill-core", 300_000L);
        assertThat(instanceQuery.executed).isEmpty();
        assertThat(fileAccess.executed).hasSize(1);
        assertThat(fileAccess.timeoutMs.get(0)).isEqualTo(300_000L);
    }

    // ==================== 假实现 ====================

    /** 记录下发的远端命令 */
    static class RecordingInstanceQueryService implements InstanceQueryService {
        final List<String> executed = new ArrayList<>();
        final InstanceVO vo = new InstanceVO();
        String reply = "";
        RuntimeException failure;

        RecordingInstanceQueryService() {
            vo.setId(1L);
            vo.setHostId(9L);
            vo.setDeployType("docker-compose");
        }

        @Override
        public InstanceVO getInstanceById(Long id) {
            return vo;
        }

        @Override
        public List<InstanceVO> getInstancesByHostId(Long hostId) {
            return List.of(vo);
        }

        @Override
        public List<InstanceVO> getInstancesByGameId(Long gameId) {
            return List.of(vo);
        }

        @Override
        public List<InstanceVO> listByGameCode(String gameCode) {
            return List.of(vo);
        }

        @Override
        public InstanceVO getInstanceStatus(Long id) {
            return vo;
        }

        @Override
        public boolean startInstance(Long id) {
            return true;
        }

        @Override
        public boolean stopInstance(Long id) {
            return true;
        }

        @Override
        public boolean restartInstance(Long id) {
            return true;
        }

        @Override
        public String getInstanceLogs(Long id, int lines) {
            return "container log line";
        }

        @Override
        public String executeCommand(Long id, String command) {
            executed.add(command);
            if (failure != null) {
                throw failure;
            }
            return reply;
        }
    }

    /** 记录主机命令 */
    static class RecordingFileAccessService implements FileAccessService {
        final List<String> executed = new ArrayList<>();
        final List<Long> timeoutMs = new ArrayList<>();
        String reply = "done";
        RuntimeException failure;

        @Override
        public CommandResult executeCommand(Long hostId, String command, long timeout) {
            executed.add(command);
            timeoutMs.add(timeout);
            if (failure != null) {
                throw failure;
            }
            CommandResult r = new CommandResult();
            r.setSuccess(true);
            r.setExitCode(0);
            r.setOutput(reply);
            return r;
        }

        @Override
        public String readTextFile(Long hostId, String remotePath) {
            return "";
        }

        @Override
        public void writeTextFile(Long hostId, String remotePath, String content) {
        }

        @Override
        public void writeTextFile(Long hostId, String remotePath, String content,
                                  java.nio.charset.Charset charset) {
        }

        @Override
        public byte[] downloadFileToMemory(Long hostId, String remotePath) {
            return new byte[0];
        }

        @Override
        public void uploadFile(Long hostId, String remotePath, org.springframework.web.multipart.MultipartFile file) {
        }

        @Override
        public void uploadLocalFile(Long hostId, String remotePath, String localPath,
                                    com.gameplatform.plugin.service.FileTransferProgressCallback callback) {
        }

        @Override
        public void downloadFile(Long hostId, String remotePath, String localPath,
                                 com.gameplatform.plugin.service.FileTransferProgressCallback callback) {
        }

        @Override
        public void deleteFile(Long hostId, String remotePath) {
        }

        @Override
        public void moveFile(Long hostId, String oldPath, String newPath) {
        }

        @Override
        public List<FileInfo> listFiles(Long hostId, String remotePath) {
            return List.of();
        }

        @Override
        public void createDirectory(Long hostId, String remotePath) {
        }

        @Override
        public void deleteDirectory(Long hostId, String remotePath, boolean recursive) {
        }

        @Override
        public boolean exists(Long hostId, String remotePath) {
            return false;
        }

        @Override
        public FileInfo getFileInfo(Long hostId, String remotePath) {
            return null;
        }

        @Override
        public String readTextFile(Long hostId, String remotePath, java.nio.charset.Charset charset) {
            return "";
        }

        @Override
        public byte[] getFileBytes(Long hostId, String remotePath, long offset, long length) {
            return new byte[0];
        }

        @Override
        public long tailFile(Long hostId, String remotePath, long offset, java.nio.charset.Charset charset,
                             java.util.function.Consumer<String> lineConsumer) {
            return offset;
        }
    }
}
