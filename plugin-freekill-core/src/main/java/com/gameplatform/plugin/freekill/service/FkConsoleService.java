package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.freekill.util.AnsiStripper;
import com.gameplatform.plugin.freekill.util.FkCommandGuard;
import com.gameplatform.plugin.service.FileAccessService;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * FreeKill 控制台通道（管理动作的唯一入口）
 *
 * <h3>为什么走控制台</h3>
 * freekill-asio 有一个功能极全的 GNU readline REPL（35 条命令，{@code shell.cpp}），
 * 覆盖踢人/封禁/禁言/白名单/广播/房间/拓展包/热重载。除它以外：
 * <ul>
 *   <li>UDP {@code fkGetDetail} <b>只给一个在线人数</b>，没有名单；</li>
 *   <li>内建 HTTP API 端口硬编码 9000、无鉴权、只能读（风险 R4/R5）；</li>
 *   <li>直连 SQLite 写会被服务端长事务和内存缓存打架（调研 §3.2⑤）。</li>
 * </ul>
 * 所以管理动作<b>只能</b>走这里。
 *
 * <h3>下发方式：{@code docker attach <容器>}（经宿主机 {@code script} 分配 pty）</h3>
 * 服务端是容器主进程（{@code docker-entrypoint.sh → ./freekill-asio}），它的 stdin/stdout 是容器主 pty
 * （{@code /dev/pts/0}）。<b>新起一个 {@code docker exec} 进程无法把命令写进已在运行的服务端 stdin</b>：
 * 在 exec 里再跑 {@code ./freekill-asio} 只会起第二个服务端（或抢不到端口），不是控制台。
 * 真实可用的通道只有连接容器主 pty：
 * <ul>
 *   <li>宿主机 {@code script -q -c 'docker attach <容器>' /dev/null} 给 {@code docker attach} 分配一个 pty
 *       （SSH exec 通道本身没有 TTY，直接 attach 会报 "the input device is not a TTY"）；</li>
 *   <li>把「命令 + 换行」写进该 pty，命令被服务端 readline 读到并执行；</li>
 *   <li>等输出结束（readline 只在命令处理完回到循环时才重新打印 {@code fk-asio> } 提示符），
 *       然后发送 <b>Ctrl-P Ctrl-Q</b> 让 docker attach 分离；</li>
 *   <li><b>绝不能关闭 stdin（EOF）</b>：EOF 会被 readline 当成 Ctrl-D，服务端会正常退出、容器被重启。</li>
 * </ul>
 * 因此 {@code tty: true} + {@code stdin_open: true}（见 {@code FreekillDeployConfig}）是硬前提。
 * 每次调用会短暂 attach 一次，按实例串行（见 {@link #lockFor(long)}），避免多个面板轮询并发抢同一个 pty。
 *
 * <h3>输出格式</h3>
 * freekill-asio 把 Shell 线程的所有输出用 spdlog 打印，形如
 * {@code 26-12-27 23:41:26.577 Shell[I] No running room.}；{@link #clean} 会剥掉线程前缀、
 * 丢弃其它线程日志与 readline 回显，只留下命令结果。
 *
 * <h3>为什么经宿主主机命令通道，而不是 {@code InstanceQueryService.executeCommand}</h3>
 * 宿主 {@code DockerComposeAdapter.executeCommand} 的语义是「在 compose 服务容器里执行命令」，
 * 会包成 {@code docker compose exec <service> <command>}；而控制台需要的是宿主机上的
 * {@code docker attach}/{@code script}，所以统一走 {@link FileAccessService#executeCommand}。
 *
 * <h3>安全</h3>
 * 任何进入 stdin 的字符串都必须先过 {@link FkCommandGuard}：标识符白名单、广播文本剔除换行、
 * 命令动词白名单。这条线是<b>硬约束</b>，不做"信任前端"的假设。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkConsoleService {

    private final InstanceQueryService instanceQueryService;
    private final FileAccessService fileAccessService;

    /** 每实例命令历史（环形缓冲） */
    private final Map<Long, Deque<ConsoleEntry>> histories = new ConcurrentHashMap<>();

    /** 每实例控制台锁：attach 是独占 pty 的短会话，并发调用会把输出搅在一起 */
    private final Map<Long, Object> locks = new ConcurrentHashMap<>();

    public FkConsoleService(InstanceQueryService instanceQueryService, FileAccessService fileAccessService) {
        this.instanceQueryService = instanceQueryService;
        this.fileAccessService = fileAccessService;
    }

    /**
     * 在实例控制台执行一条命令（会先做注入防护校验）。
     *
     * @param instanceId 实例 ID
     * @param command    单行命令（{@code kick 玩家名} / {@code msg 欢迎} / {@code lsplayer} …）
     * @return 清洗掉 ANSI 与哨兵之后的输出
     */
    public String execute(long instanceId, String command) {
        String cmd = FkCommandGuard.requireSingleLineCommand(command);
        if (!FkCommandGuard.isAllowedConsoleCommand(cmd)) {
            throw new IllegalArgumentException("不允许通过 Web 控制台下发的命令: " + firstWord(cmd)
                    + "（关服请用平台的实例停止/重启；可执行：lsplayer/lsroom/pkgs/stat/kick/ban/…）");
        }
        String output;
        boolean error = false;
        try {
            output = exec(instanceId, cmd, FreekillConstants.CONSOLE_TIMEOUT_MS);
        } catch (RuntimeException e) {
            record(instanceId, new ConsoleEntry(System.currentTimeMillis(), cmd, "执行失败: " + e.getMessage(), true));
            throw e;
        }
        record(instanceId, new ConsoleEntry(System.currentTimeMillis(), cmd, output, error));
        return output;
    }

    /**
     * 内部探测用静默执行：不写入控制台历史。
     * <p>
     * 仪表盘/玩家列表/房间列表的周期刷新都走这里，否则每 3 秒一次的轮询会把
     * 用户真正敲过的命令冲出历史缓冲。
     *
     * @param instanceId 实例 ID
     * @param command    命令（仍会过注入防护）
     * @return 输出
     */
    public String executeSilent(long instanceId, String command) {
        String cmd = FkCommandGuard.requireSingleLineCommand(command);
        return exec(instanceId, cmd, FreekillConstants.CONSOLE_TIMEOUT_MS);
    }

    /**
     * 下发一条<b>已由服务层做完全部语义校验</b>的命令，使用自定义超时，并记录到历史。
     * <p>
     * 供拓展包服务使用：{@code install}/{@code upgrade}/{@code syncpkgs} 要做
     * libgit2 的 clone/pull，耗时可能到分钟级，超过默认 30s。
     * <b>调用前必须</b>已完成 {@link FkCommandGuard#requireIdentifier} /
     * {@link FkCommandGuard#requireGitUrl} 校验——本方法只做单行兜底断言。
     *
     * @param instanceId 实例 ID
     * @param command    已校验的单行命令
     * @param timeoutMs  宿主侧超时（毫秒）
     * @return 清洗后的输出
     */
    public String executeRaw(long instanceId, String command, long timeoutMs) {
        String cmd = FkCommandGuard.requireSingleLineCommand(command);
        String output;
        try {
            output = exec(instanceId, cmd, timeoutMs);
        } catch (RuntimeException e) {
            record(instanceId, new ConsoleEntry(System.currentTimeMillis(), cmd,
                    "执行失败: " + e.getMessage(), true));
            throw e;
        }
        record(instanceId, new ConsoleEntry(System.currentTimeMillis(), cmd, output, false));
        return output;
    }

    /**
     * 下发一条<b>已校验</b>的命令并取输出（不做动词白名单，供服务层内部使用）。
     *
     * <p>实现：在宿主机用 {@code script} 分配 pty 跑 {@code docker attach <容器>}，
     * 写入命令后轮询输出，直到「出现 {@code Running command:} 且末尾重新出现 {@code fk-asio> } 提示符」
     * （readline 只在命令处理完回到循环时才打印提示符，因此这是可靠的完成信号），
     * 再发送 Ctrl-P Ctrl-Q 分离。输出里的日志前缀/回显在 {@link #clean} 里过滤。
     *
     * <p><b>注意</b>：{@code command} 参数在这里只做<b>最基础</b>的单行断言；
     * 调用方必须已完成语义校验（标识符白名单等）。这是内部方法，不对外暴露。
     *
     * @param instanceId 实例 ID
     * @param command    已校验的单行命令
     * @param timeoutMs  宿主侧超时（毫秒）
     * @return 清洗后的输出
     */
    String exec(long instanceId, String command, long timeoutMs) {
        if (command == null || command.isBlank()) {
            throw new IllegalArgumentException("命令不能为空");
        }
        // 兜底断言：绝不允许换行流进 stdin（唯一能「造出第二条命令」的字符）
        if (command.indexOf('\n') >= 0 || command.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("命令包含换行，已拒绝（命令注入防护）");
        }
        String container = resolveContainerName(instanceId);
        // 目标容器名来自实例配置（平台侧写入），不是用户输入；但仍然只允许安全字符，
        // 防止配置文件被手工改成带分号的字符串后用这里做跳板
        String safeContainer = FkCommandGuard.requireIdentifier(container, "容器名称");
        InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
        if (vo == null || vo.getHostId() == null) {
            throw new IllegalStateException("实例或主机不存在，无法执行控制台命令: " + instanceId);
        }
        long ticks = Math.max(5L, (timeoutMs - 3000L) / 200L);
        // 命令/容器名/等待 tick 都作为 bash -c 的位置参数传入，不拼进脚本正文，避免二次解释
        String remote = "bash -c " + shellQuote(consoleScript()) + " bash "
                + shellQuote(command) + " " + shellQuote(safeContainer) + " " + ticks;
        log.debug("FreeKill 控制台下发: instanceId={}, container={}, command={}",
                instanceId, safeContainer, command);
        // 一律走主机命令通道（SSH 到宿主机执行 script/docker attach）：
        // 1) compose 适配器的 executeCommand 会再包一层 compose exec，语义不匹配（见类注释）；
        // 2) 主机命令通道可以带任意超时，install/upgrade 不会被适配器内嵌的 60s 打断。
        String raw;
        synchronized (lockFor(instanceId)) {
            raw = executeViaHost(vo.getHostId(), remote, timeoutMs);
        }
        return clean(raw, null, command);
    }

    /**
     * 宿主机侧脚本：给 {@code docker attach} 一个 pty，写命令、等提示符、Ctrl-P Ctrl-Q 分离。
     * <p>
     * 位置参数：{@code $1}=命令，{@code $2}=容器名，{@code $3}=等待 tick 数（每 tick 200ms）。
     * <b>绝不关闭 stdin 等 EOF</b>（会被 readline 当 Ctrl-D 关服）；末尾发的是 detach 键 {@code \020\021}。
     */
    static String consoleScript() {
        return String.join("\n",
                "set -u",
                "CMD=$1; CONTAINER=$2; TICKS=$3",
                "if ! command -v script >/dev/null 2>&1; then",
                "  echo \"错误: 宿主机缺少 script 命令（util-linux），无法接入 FreeKill 控制台\"",
                "  exit 127",
                "fi",
                "OUT=$(mktemp /tmp/gpfk-console.XXXXXX) || exit 1",
                "cleanup() { rm -f \"$OUT\"; }",
                "trap cleanup EXIT",
                "(",
                "  printf '%s\\n' \"$CMD\"",
                "  i=0",
                "  while [ \"$i\" -lt \"$TICKS\" ]; do",
                "    if grep -Eq 'No such container|is not running|Error response from daemon|You cannot attach|stopped container' \"$OUT\" 2>/dev/null; then",
                "      break",
                "    fi",
                "    if grep -q 'Running command:' \"$OUT\" 2>/dev/null && tail -c 200 \"$OUT\" 2>/dev/null | grep -q 'fk-asio> '; then",
                "      break",
                "    fi",
                "    sleep 0.2",
                "    i=$((i + 1))",
                "  done",
                "  printf '\\020\\021'",
                "  sleep 0.3",
                ") | script -q -c \"docker attach $CONTAINER\" /dev/null > \"$OUT\" 2>&1",
                "cat \"$OUT\"");
    }

    /**
     * 在宿主机上执行一条命令并带自定义超时。
     * <p>
     * 为什么不能一律走 {@code InstanceQueryService.executeCommand}：宿主 compose 适配器内嵌
     * <b>60s</b> 超时，而拓展包 {@code install}（git clone）/{@code upgrade}（git pull）
     * 动辄几分钟，会被直接打断并留下半拉的 git 工作区。
     * <p>
     * {@code FileAccessService} 只暴露「在主机上跑一条命令」，容器名的合法性已由
     * {@link FkCommandGuard#requireIdentifier} 与 {@link #shellQuote} 双重保证。
     */
    private String executeViaHost(long hostId, String remoteCommand, long timeoutMs) {
        com.gameplatform.plugin.service.FileAccessService.CommandResult result =
                fileAccessService.executeCommand(hostId, remoteCommand, timeoutMs);
        if (result == null) {
            return "";
        }
        String out = result.getOutput() == null ? "" : result.getOutput();
        String err = result.getError() == null ? "" : result.getError();
        return err.isEmpty() ? out : out + "\n" + err;
    }

    /**
     * 清洗宿主返回的原始输出（真实 freekill-asio 控制台抓屏）：
     * <ol>
     *   <li>剥 ANSI/readline 控制序列；</li>
     *   <li>截断到哨兵之前（哨兵之后是宿主自己拼的东西）；</li>
     *   <li>把 {@code Shell[I] ...} 行剥成消息体保留（真实命令输出都在这里面）；</li>
     *   <li>丢弃其它线程（RoomThread/MainThread/…）的日志、readline 回显（命令原文/提示符）
     *       与 {@code Running command:} 回显行。</li>
     * </ol>
     *
     * @param raw      宿主原始输出
     * @param sentinel 哨兵串；为 null 时只做清洗
     * @return 清洗后的输出
     */
    public static String clean(String raw, String sentinel) {
        return clean(raw, sentinel, null);
    }

    /**
     * 同上，并额外丢弃与 {@code command} 相同的回显行。
     *
     * @param raw      宿主原始输出
     * @param sentinel 哨兵串；为 null 时只做清洗（attach 通道不需要哨兵）
     * @param command  下发的命令原文（用于过滤 pty 回显）；可为 null
     * @return 清洗后的输出
     */
    public static String clean(String raw, String sentinel, String command) {
        if (raw == null) {
            return "";
        }
        String text = AnsiStripper.strip(raw);
        if (sentinel != null && !sentinel.isEmpty()) {
            int idx = text.indexOf(sentinel);
            if (idx >= 0) {
                text = text.substring(0, idx);
            }
        }
        List<String> kept = new ArrayList<>();
        String echo = command == null ? null : command.strip();
        for (String line : text.split("\n", -1)) {
            String s = line.strip();
            if (s.isEmpty()) {
                continue;
            }
            // Shell 线程的日志行 → 剥前缀保留消息体（真实控制台输出）
            if (FkConsoleParser.isLogLine(s)) {
                String msg = FkConsoleParser.consoleMessage(s);
                if (msg == null || msg.isEmpty() || msg.startsWith("Running command:")) {
                    continue;
                }
                kept.add(msg);
                continue;
            }
            // readline 回显 / 提示符 / 命令原文：不是命令结果
            if (s.startsWith("fk-asio>") || s.equals("read escape sequence")) {
                continue;
            }
            if (echo != null && s.equals(echo)) {
                continue;
            }
            if (FkConsoleParser.isNoise(s)) {
                continue;
            }
            // 宿主/attach 的报错尾巴（排障需要）保留
            if (s.startsWith("错误:") || s.startsWith("Error response from daemon")) {
                kept.add(s);
                continue;
            }
            kept.add(s);
        }
        return String.join("\n", kept);
    }

    /**
     * 查询命令历史（最新在前）。
     *
     * @param instanceId 实例 ID
     * @param limit      最多返回条数
     * @return 历史条目
     */
    public List<ConsoleEntry> history(long instanceId, int limit) {
        Deque<ConsoleEntry> deque = histories.get(instanceId);
        if (deque == null) {
            return List.of();
        }
        List<ConsoleEntry> all;
        synchronized (deque) {
            all = new ArrayList<>(deque);
        }
        List<ConsoleEntry> result = new ArrayList<>();
        for (int i = all.size() - 1; i >= 0 && result.size() < Math.max(1, limit); i--) {
            result.add(all.get(i));
        }
        return result;
    }

    /** 清空某实例的命令历史（实例删除时调用） */
    public void clearHistory(long instanceId) {
        histories.remove(instanceId);
    }

    /**
     * 连通性自检：下发 {@code help} 并看是否有任何输出。
     * <p>
     * 为什么用 {@code help}：它是唯一无副作用、任何版本都存在、且必然有输出的命令。
     * 自检失败通常意味着 {@code tty}/{@code stdin_open} 没开，或容器不在跑（风险 R2）。
     *
     * @param instanceId 实例 ID
     * @return 自检结果
     */
    public ChannelStatus testConnection(long instanceId) {
        try {
            String out = executeSilent(instanceId, "help");
            if (out == null || out.isBlank()) {
                return new ChannelStatus(false, "控制台无输出：请确认 compose 里 tty: true 与 stdin_open: true，且容器在运行", "");
            }
            if (out.contains("Error response from daemon") || out.contains("No such container")
                    || out.startsWith("错误:")) {
                return new ChannelStatus(false, "控制台通道不可用: " + abbreviate(out, 300), "");
            }
            return new ChannelStatus(true, "控制台通道正常", abbreviate(out, 800));
        } catch (RuntimeException e) {
            return new ChannelStatus(false, "控制台通道不可用: " + e.getMessage(), "");
        }
    }

    /**
     * 解析容器名：优先实例 {@code configInfo.containerName}，其次 {@code runtimeMetadata.containerName}，
     * 最后用 compose 模板的默认容器名。
     *
     * @param instanceId 实例 ID
     * @return 容器名
     */
    public String resolveContainerName(long instanceId) {
        InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
        if (vo == null) {
            throw new IllegalArgumentException("实例不存在: " + instanceId);
        }
        String fromConfig = readString(vo.getConfigInfo(), "containerName");
        if (fromConfig == null) {
            // 部署变量里容器名是大写键 CONTAINER_NAME（见 FreekillDeployConfig），平台原样存进 configInfo
            fromConfig = readString(vo.getConfigInfo(), "CONTAINER_NAME");
        }
        if (fromConfig != null) {
            return fromConfig;
        }
        String fromRuntime = readString(vo.getRuntimeMetadata(), "containerName");
        if (fromRuntime != null) {
            return fromRuntime;
        }
        return com.gameplatform.plugin.freekill.deploy.FreekillDeployConfig.DEFAULT_CONTAINER_NAME;
    }

    private static String readString(Map<String, Object> map, String key) {
        if (map == null) {
            return null;
        }
        Object v = map.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).strip();
        return s.isEmpty() ? null : s;
    }

    /**
     * POSIX 单引号转义：{@code '} 写成 {@code '\''}，其余原样放进单引号。
     * <p>
     * 这是第二道防线（第一道是 {@link FkCommandGuard} 的白名单）。即使用户名里
     * 出现了预料之外的字符，也不会逃出单引号。
     *
     * @param s 原始字符串
     * @return 可直接拼进 shell 的单引号字面量
     */
    static String shellQuote(String s) {
        if (s == null) {
            return "''";
        }
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static String firstWord(String s) {
        int i = s.indexOf(' ');
        return i < 0 ? s : s.substring(0, i);
    }

    private static String abbreviate(String s, int max) {
        String t = s == null ? "" : s.strip();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }

    private void record(long instanceId, ConsoleEntry entry) {
        Deque<ConsoleEntry> deque = histories.computeIfAbsent(instanceId, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(entry);
            while (deque.size() > FreekillConstants.CONSOLE_HISTORY_LIMIT) {
                deque.removeFirst();
            }
        }
    }

    private Object lockFor(long instanceId) {
        return locks.computeIfAbsent(instanceId, k -> new Object());
    }

    /**
     * 控制台历史条目。
     *
     * @param timestamp 毫秒时间戳
     * @param command   命令原文
     * @param output    清洗后的输出
     * @param error     是否失败
     */
    public record ConsoleEntry(long timestamp, String command, String output, boolean error) {
    }

    /**
     * 通道自检结果。
     *
     * @param ok      是否可用
     * @param message 说明
     * @param sample  {@code help} 输出片段（用于确认确实是 FreeKill 控制台而不是别的东西）
     */
    public record ChannelStatus(boolean ok, String message, String sample) {
    }

    /** 供测试替换的 instance 查询函数（不改变生产装配） */
    static <T> T withFunction(Function<Long, T> fn, long id) {
        return fn.apply(id);
    }
}
