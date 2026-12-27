package com.gameplatform.plugin.freekill.deploy;

import com.gameplatform.plugin.freekill.FreekillConstants;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * FreeKill {@code docker-compose} 部署配置节
 *
 * <p>结构必须与平台 {@code games/*.yml} 的 {@code dockerCompose} 节完全同构
 * （{@code workingDir} / {@code composeTemplate} / {@code variables} / {@code namedVolumes}），
 * 因为平台的合并语义是<b>整节替换、零转换</b>。
 *
 * <h3>本模板的三个硬性要求（少一个就有一半功能不可用）</h3>
 * <ol>
 *   <li><b>{@code tty: true} + {@code stdin_open: true}</b>：控制台是 GNU readline 阻塞读 stdin
 *       （{@code shell.cpp} 的 {@code Shell::run()}）。容器不给 TTY、不留 stdin，
 *       「控制台通道」整条链路就是死的——踢人、封禁、广播、房间列表、拓展包管理全部失效。
 *       （风险 R2）</li>
 *   <li><b>9527 的 TCP 和 UDP 都要映射</b>：社区镜像 README 和作者推荐 compose 里写的是
 *       {@code 9527:9527}，<b>只映射 TCP</b>。而 UDP {@code fkGetDetail} 是在线人数/容量的
 *       <b>唯一</b>来源（风险 R5）。少了 {@code 9527:9527/udp}，仪表盘永远显示"未知"。</li>
 *   <li><b>{@code workingDir: /app}</b>：freekill-asio 的所有数据路径都是相对路径，
 *       <b>必须从工作目录运行</b>（README：「不能在 build 目录下运行」）。平台据此解析
 *       {@code InstanceFileService} 的相对路径。</li>
 * </ol>
 *
 * <h3>镜像选择</h3>
 * 默认用社区镜像 {@code firfe/freekill:0.1.14}——官方<b>没有</b> Docker 镜像
 * （{@code distro/docker/Dockerfile} 只有一行 {@code # 留作习题}）。
 * <b>注意社区镜像滞后于上游</b>：镜像停在 0.1.14（2026-07-05），上游已到 0.1.17（2026-08-30），
 * 因此镜像版<b>没有</b> 0.1.16 新增的内建 Admin HTTP API，也没有 0.1.17 的新客户端版本要求。
 * 想要跟上游，就自建镜像（官方静态包仅 5.11 MB，成本极低）：
 * <pre>
 * FROM debian:13-slim
 * RUN apt-get update &amp;&amp; apt-get install -y lua5.4 ca-certificates &amp;&amp; rm -rf /var/lib/apt/lists/*
 * COPY freekill-asio-static /app
 * WORKDIR /app
 * CMD ["./freekill-asio"]
 * </pre>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FreekillDeployConfig {

    /** 社区镜像仓库（官方无 Docker 镜像，见类注释） */
    public static final String DEFAULT_IMAGE_REPO = "firfe/freekill";

    /**
     * 默认镜像标签。
     * <p>
     * <b>必须钉死具体版本，不能用 {@code latest}</b>：社区镜像仓库里根本没有 {@code latest} 标签
     * （DockerHub 实测标签只有 0.1.0 / 0.1.2 / 0.1.14 及对应 {@code -kz} 变体），写 latest 会拉取失败。
     * <p>
     * 0.1.14 是社区镜像当前最高版本，但<b>落后上游 0.1.17 三个小版本</b>（见风险 R7）。
     */
    public static final String DEFAULT_IMAGE_TAG = "0.1.14";

    /** 容器内工作目录（freekill-asio 必须以工作目录为根运行） */
    public static final String CONTAINER_WORK_DIR = "/app";

    /** 默认容器名 */
    public static final String DEFAULT_CONTAINER_NAME = "freekill";

    /** 默认端口（TCP + UDP 共用） */
    public static final String DEFAULT_PORT = String.valueOf(FreekillConstants.DEFAULT_PORT);

    private FreekillDeployConfig() {
    }

    /**
     * 构建整节配置。
     *
     * @return 可直接交给 {@code DeployConfigDeclaration} 的 Map
     */
    public static Map<String, Object> build() {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("workingDir", CONTAINER_WORK_DIR);
        config.put("composeTemplate", composeTemplate());
        config.put("variables", variables());
        config.put("namedVolumes", List.of("freekill-packages", "freekill-server"));
        return config;
    }

    /**
     * compose 模板（参数化，变量由平台生成 {@code .env} 注入）。
     *
     * <p>逐项说明：
     * <ul>
     *   <li>{@code tty} / {@code stdin_open}：控制台通道的前置条件，<b>不可删</b>；</li>
     *   <li>{@code ports} 两行：{@code "${PORT}:9527"} 是 TCP（玩家连），
     *       {@code "${PORT}:9527/udp"} 是 UDP（{@code fkGetDetail} 查询），<b>缺 UDP 则在线人数不可用</b>；</li>
     *   <li>{@code volumes}：社区镜像 entrypoint 在 {@code /app/server} 或 {@code /app/packages}
     *       为空时从 {@code *-bak} 拷入默认内容，所以用<b>命名卷</b>而不是绑定挂载更安全；</li>
     *   <li>{@code logging}：镜像作者推荐，限制日志体积（应用自身还有 30MB×5 的滚动）；</li>
     *   <li>{@code restart}：官方推荐 {@code while true; do ./freekill-asio; sleep 2; done}，
     *       这里交给 compose 的 restart 策略等价实现。</li>
     * </ul>
     * <p><b>不映射 9000</b>：内建 Admin HTTP API 无鉴权、CORS 写死 {@code *}，
     * 暴露到公网等于把玩家名单公开（风险 R4），本插件也不用它。
     *
     * @return compose YAML 文本
     */
    static String composeTemplate() {
        return """
                services:
                  freekill:
                    image: ${IMAGE_REPO}:${IMAGE_TAG}
                    container_name: ${CONTAINER_NAME}
                    # 控制台是 GNU readline 阻塞读 stdin：没有 TTY / stdin，踢人封禁广播全部失效
                    tty: true
                    stdin_open: true
                    restart: unless-stopped
                    ports:
                      # TCP：玩家登录、对局、心跳
                      - "${PORT}:9527"
                      # UDP：fkGetDetail 服务器详情查询（在线人数/容量的唯一来源），缺了在线人数就永远是未知
                      - "${PORT}:9527/udp"
                    volumes:
                      # 拓展包（每个包是一个 git clone，体积大头）+ 账号/存档库
                      - freekill-packages:/app/packages
                      - freekill-server:/app/server
                    environment:
                      - TZ=${TZ}
                    logging:
                      driver: json-file
                      options:
                        max-size: 10m
                        max-file: '5'

                volumes:
                  freekill-packages:
                  freekill-server:
                """;
    }

    /**
     * 部署向导变量表。
     *
     * <p>变量名与 {@code composeTemplate} 里的 {@code ${...}} 一一对应；
     * 用户输入 &gt; defaultValue &gt; 字面量。
     *
     * @return 变量定义列表
     */
    static List<Map<String, Object>> variables() {
        return List.of(
                var("PORT", "服务器端口", "integer", DEFAULT_PORT, false, false,
                        "玩家连接与 UDP 查询共用此端口（容器内固定 9527）。必须在 1024–65535 之间："
                                + "FreeKill 对非法端口不会报错，而是随机选一个端口，导致实例看起来正常但谁也连不上。"),
                var("IMAGE_REPO", "镜像仓库", "string", DEFAULT_IMAGE_REPO, false, true,
                        "社区镜像（官方不提供 Docker 镜像）。自建镜像时改这里，例如 registry.example.com/freekill。"),
                var("IMAGE_TAG", "镜像版本", "string", DEFAULT_IMAGE_TAG, false, false,
                        "社区镜像最新为 0.1.14，落后上游 0.1.17。升级服务端前请阅读「已知限制」："
                                + "服务端与客户端版本强绑定，升级后旧客户端会连不上。"),
                var("TZ", "时区", "string", "Asia/Shanghai", false, true,
                        "容器时区，影响日志时间戳。"),
                var("CONTAINER_NAME", "容器名称", "string", DEFAULT_CONTAINER_NAME, false, true,
                        "Docker 容器名称，同一主机上多实例时必须唯一。")
        );
    }

    private static Map<String, Object> var(String name, String label, String type, String defaultValue,
                                           boolean required, boolean hidden, String description) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("name", name);
        v.put("label", label);
        v.put("type", type);
        if (defaultValue != null) {
            v.put("defaultValue", defaultValue);
        }
        v.put("required", required);
        v.put("hidden", hidden);
        v.put("description", description);
        return v;
    }
}
