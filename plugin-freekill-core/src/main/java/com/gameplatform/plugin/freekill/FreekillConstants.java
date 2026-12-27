package com.gameplatform.plugin.freekill;

/**
 * FreeKill（新月杀）插件常量
 * <p>
 * 全部常量都有源码级依据，见调研报告 {@code 03-freekill.md}：
 * <ul>
 *   <li>端口 9527 由 {@code src/main.cpp} 的 {@code struct cmdConfig { uint16_t port = 9527; }} 定义，
 *       TCP（玩家登录/对局/心跳）与 UDP（服务器探测/详情）<b>共用同一端口</b>；</li>
 *   <li>控制台提示符由 {@code src/server/admin/shell.cpp:31} 定义 {@code prompt = "fk-asio> "}；</li>
 *   <li>UDP 查询协议见 {@code src/network/server_socket.cpp} 的 {@code udpListener()}；</li>
 *   <li>工作目录即数据目录（所有路径都是相对路径），日志 {@code freekill.log}，配置
 *       {@code freekill.server.config.json}。</li>
 * </ul>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FreekillConstants {

    private FreekillConstants() {
    }

    /** 游戏编码（契约 §1，全局唯一） */
    public static final String GAME_CODE = "freekill";

    /** 插件 ID（与 plugin.properties / PF4J manifest 一致） */
    public static final String PLUGIN_ID = "plugin-freekill";

    /** 插件 API 前缀（宿主 context-path /api 会被剥离，控制器实际注册为 /api/plugin/freekill/**） */
    public static final String API_PREFIX = "/api/plugin/freekill";

    // ==================== 网络与协议 ====================

    /** TCP 与 UDP 共用端口（freekill-asio {@code -p} 参数，默认 9527） */
    public static final int DEFAULT_PORT = 9527;

    /**
     * 端口合法下限。
     * <p>
     * {@code src/main.cpp:141-149} 里 {@code -p} 传 &lt;1024 或 &gt;65535 <b>不会报错</b>，
     * 而是 {@code std::rand()} 随机选一个 1024–65535 的端口（静默降级）。插件参数校验层必须自己拦住，
     * 否则实例「起来了但连不上，日志里也看不出原因」。见风险 R9。
     */
    public static final int MIN_PORT = 1024;

    /** 端口合法上限 */
    public static final int MAX_PORT = 65535;

    /** UDP 详情查询命令前缀（服务端用 {@code starts_with("fkGetDetail,")} 判断） */
    public static final String UDP_CMD_GET_DETAIL = "fkGetDetail";

    /** UDP 详情查询超时（秒） */
    public static final int UDP_QUERY_TIMEOUT_MS = 2000;

    /** 控制台提示符（readline 提示符原文，用于切分输出） */
    public static final String CONSOLE_PROMPT = "fk-asio> ";

    /** 控制台命令整体超时（秒）：拓展包 clone/pull 需要较长时间 */
    public static final int CONSOLE_TIMEOUT_MS = 30_000;

    /** 控制台长命令（install / upgrade / syncpkgs）超时 */
    public static final int CONSOLE_LONG_TIMEOUT_MS = 300_000;

    /** 命令输出历史环形缓冲容量（每实例） */
    public static final int CONSOLE_HISTORY_LIMIT = 200;

    // ==================== 数据布局（相对实例数据根目录） ====================

    /** 主日志（30MB × 5 滚动） */
    public static final String LOG_FILE = "freekill.log";

    /** 服务器配置（可选，不存在即用默认值） */
    public static final String SERVER_CONFIG_FILE = "freekill.server.config.json";

    /** 拓展包文件 md5 清单（自动生成，不是日志） */
    public static final String FLIST_FILE = "flist.txt";

    /** 账号库目录 */
    public static final String SERVER_DIR = "server";

    /** 拓展包目录（每个包是一个 git clone） */
    public static final String PACKAGES_DIR = "packages";

    /** 拓展包清单库 */
    public static final String PACKAGES_DB = "packages/packages.db";

    /** 可执行文件名（必须从工作目录运行） */
    public static final String SERVER_BINARY = "./freekill-asio";

    /** compose 主服务名（与 FreekillDeployConfig 的 composeTemplate 一致） */
    public static final String COMPOSE_SERVICE_NAME = "freekill";

    // ==================== 合规常量 ====================

    /** 官方文档：1Mbps 带宽约支持 300 名玩家同时在线（经验值，用于前端提示） */
    public static final int PLAYERS_PER_MBPS = 300;

    /** 官方文档：200 人在线时进程内存约 230MB */
    public static final int MEMORY_MB_AT_200_PLAYERS = 230;
}
