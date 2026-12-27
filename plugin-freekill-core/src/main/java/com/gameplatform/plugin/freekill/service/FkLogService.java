package com.gameplatform.plugin.freekill.service;

import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.service.FileAccessService;
import com.gameplatform.plugin.service.InstanceFileService;
import com.gameplatform.plugin.service.InstanceQueryService;
import com.gameplatform.vo.InstanceVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 日志服务
 *
 * <h3>三个不同的日志源，别混</h3>
 * <table>
 *   <tr><th>源</th><th>内容</th><th>怎么拿</th></tr>
 *   <tr><td>{@code <工作目录>/freekill.log}</td>
 *       <td>应用日志（登录/登出/封禁/版本不匹配…），<b>30MB × 5 滚动</b>，格式
 *           {@code %C-%m-%d %H:%M:%S.%e %t[%L] %v}</td>
 *       <td>{@code InstanceFileService.tailText}</td></tr>
 *   <tr><td>容器 stdout/stderr（{@code docker logs}）</td>
 *       <td><b>C++ 段错误等崩溃栈只在这里</b>，不会进 freekill.log</td>
 *       <td>{@code InstanceQueryService.getInstanceLogs}</td></tr>
 *   <tr><td>控制台输出</td><td>命令结果（见 {@link FkConsoleService}）</td>
 *       <td>控制台通道</td></tr>
 * </table>
 *
 * <h3>可解析的事件</h3>
 * <pre>
 * 登录   (?&lt;name&gt;[^/]+)\[/(?&lt;ip&gt;[^\]]+)\] logged in \(uid=(?&lt;uid&gt;\d+),connid=(?&lt;connid&gt;\d+)\)
 * 登出   (?&lt;name&gt;\S+) \((?&lt;connid&gt;\d+)\) logged out
 * 断线   client (?&lt;ip&gt;\S+) lost connection: (?&lt;reason&gt;.*)
 * 重连   (?&lt;name&gt;[^/]+)\[/(?&lt;ip&gt;[^\]]+)\] reconnected \(uid=…,connid=…\)
 * 临时封禁 Temp banned (?&lt;name&gt;.+) for (?&lt;min&gt;\d+) minute\(s\)\.
 * 封设备 Refused banned UUID: (?&lt;uuid&gt;\S+)
 * 启动   server is ready to listen on \[(?&lt;addr&gt;[^\]]+)\]:(?&lt;port&gt;\d+)
 * 版本   version mismatch / invalid setup string
 * </pre>
 * <b>房间创建/销毁、玩家进出房间没有日志事件</b>，只能轮询 {@code lsroom}。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkLogService {

    /** 日志查看默认行数 */
    public static final int DEFAULT_LINES = 300;

    /** 日志查看上限（freekill.log 单文件 30MB，行数再多前端也渲染不动） */
    public static final int MAX_LINES = 5000;

    private final InstanceFileService instanceFileService;
    private final InstanceQueryService instanceQueryService;
    private final FileAccessService fileAccessService;

    public FkLogService(InstanceFileService instanceFileService, InstanceQueryService instanceQueryService,
                        FileAccessService fileAccessService) {
        this.instanceFileService = instanceFileService;
        this.instanceQueryService = instanceQueryService;
        this.fileAccessService = fileAccessService;
    }

    /**
     * 读取 {@code freekill.log} 末尾若干行。
     *
     * @param instanceId 实例 ID
     * @param lines      行数（会被夹到 1–{@value #MAX_LINES}）
     * @param keyword    可选过滤关键字（服务端 {@code grep -F} 语义，调用方不拼 shell）
     * @return 日志内容
     */
    public Map<String, Object> readAppLog(long instanceId, int lines, String keyword) {
        int n = clampLines(lines);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lines", n);
        result.put("keyword", keyword);
        result.put("source", FreekillConstants.LOG_FILE);
        try {
            String content = instanceFileService.tailText(instanceId, FreekillConstants.LOG_FILE, n,
                    keyword == null || keyword.isBlank() ? null : keyword.strip(), StandardCharsets.UTF_8);
            result.put("content", splitLines(content));
            result.put("available", true);
        } catch (RuntimeException e) {
            result.put("available", false);
            result.put("error", "读取 " + FreekillConstants.LOG_FILE + " 失败: " + e.getMessage());
            result.put("content", List.of());
            result.put("hint", "实例刚部署时可能还没有日志文件（服务端启动后才会生成）；"
                    + "崩溃信息请切到「容器日志」页签查看");
        }
        result.put("fileSize", fileSize(instanceId));
        result.put("rollover", "freekill.log 单文件 30MB，最多保留 5 个备份（freekill.1.log … freekill.5.log）");
        return result;
    }

    /**
     * 读取容器 stdout/stderr（{@code docker logs}）。
     * <p>
     * <b>C++ 段错误栈只在这里</b>：spdlog 是用户态缓冲日志，进程被 SIGSEGV 带走时
     * 缓冲区可能没来得及落盘，崩溃现场只剩容器日志。
     *
     * @param instanceId 实例 ID
     * @param lines      行数
     * @return 容器日志
     */
    public Map<String, Object> readContainerLog(long instanceId, int lines) {
        int n = clampLines(lines);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("lines", n);
        result.put("source", "docker logs");
        try {
            String content = instanceQueryService.getInstanceLogs(instanceId, n);
            result.put("content", splitLines(content));
            result.put("available", true);
        } catch (RuntimeException e) {
            result.put("available", false);
            result.put("error", "读取容器日志失败: " + e.getMessage());
            result.put("content", List.of());
        }
        return result;
    }

    /**
     * 日志文件清单（含滚动备份与大小），便于排障时判断「日志是不是被滚掉了」。
     *
     * @param instanceId 实例 ID
     * @return 文件列表
     */
    public List<Map<String, Object>> listLogFiles(long instanceId) {
        List<Map<String, Object>> files = new ArrayList<>();
        try {
            InstanceVO vo = instanceQueryService.getInstanceById(instanceId);
            if (vo == null || vo.getHostId() == null) {
                return files;
            }
            // freekill.log + freekill.1.log … freekill.5.log
            List<String> candidates = new ArrayList<>();
            candidates.add(FreekillConstants.LOG_FILE);
            for (int i = 1; i <= 5; i++) {
                candidates.add("freekill." + i + ".log");
            }
            for (String name : candidates) {
                try {
                    if (instanceFileService.exists(instanceId, name)) {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("name", name);
                        FileAccessService.FileInfo info = instanceFileService.getFileInfo(instanceId, name);
                        m.put("size", info == null ? null : info.getSize());
                        m.put("lastModified", info == null ? null : info.getLastModified());
                        files.add(m);
                    }
                } catch (RuntimeException ignored) {
                    // 单个文件探测失败不影响列表
                }
            }
        } catch (RuntimeException e) {
            log.debug("列出 FreeKill 日志文件失败: instanceId={}, err={}", instanceId, e.getMessage());
        }
        return files;
    }

    /**
     * 读取应用日志并提取结构化事件。
     *
     * @param instanceId 实例 ID
     * @param lines      扫描行数
     * @return 事件列表
     */
    public List<Map<String, Object>> readEvents(long instanceId, int lines) {
        Map<String, Object> log = readAppLog(instanceId, clampLines(lines), null);
        Object content = log.get("content");
        List<String> list = new ArrayList<>();
        if (content instanceof List<?> raw) {
            for (Object o : raw) {
                if (o != null) {
                    list.add(String.valueOf(o));
                }
            }
        }
        return extractEvents(list);
    }

    /**
     * 从日志行里提取结构化事件（前端「关键事件」页签用）。
     *
     * @param lines 日志行
     * @return 事件列表
     */
    public static List<Map<String, Object>> extractEvents(List<String> lines) {
        List<Map<String, Object>> events = new ArrayList<>();
        if (lines == null) {
            return events;
        }
        for (String line : lines) {
            Map<String, Object> event = classifyEvent(line);
            if (event != null) {
                events.add(event);
            }
        }
        return events;
    }

    private static Map<String, Object> classifyEvent(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        String type = null;
        if (FkLogParser.LOGIN.matcher(line).find()) {
            type = "login";
        } else if (FkLogParser.LOGOUT.matcher(line).find()) {
            type = "logout";
        } else if (FkLogParser.RECONNECT.matcher(line).find()) {
            type = "reconnect";
        } else if (FkLogParser.LOST_CONNECTION.matcher(line).find()) {
            type = "disconnect";
        } else if (FkLogParser.TEMP_BAN.matcher(line).find()) {
            type = "tempban";
        } else if (FkLogParser.BANNED_UUID.matcher(line).find()) {
            type = "bannedUuid";
        } else if (FkLogParser.SERVER_READY.matcher(line).find()) {
            type = "started";
        } else if (line.contains("version mismatch") || line.contains("invalid setup string")) {
            type = "versionMismatch";
        }
        if (type == null) {
            return null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", type);
        m.put("line", line.length() > 500 ? line.substring(0, 500) + "…" : line);
        return m;
    }

    private Long fileSize(long instanceId) {
        try {
            FileAccessService.FileInfo info = instanceFileService.getFileInfo(instanceId, FreekillConstants.LOG_FILE);
            return info == null ? null : info.getSize();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int clampLines(int lines) {
        if (lines <= 0) {
            return DEFAULT_LINES;
        }
        return Math.min(lines, MAX_LINES);
    }

    private static List<String> splitLines(String content) {
        if (content == null || content.isEmpty()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (String line : content.split("\r?\n")) {
            if (!line.isEmpty()) {
                list.add(line);
            }
        }
        return list;
    }
}
