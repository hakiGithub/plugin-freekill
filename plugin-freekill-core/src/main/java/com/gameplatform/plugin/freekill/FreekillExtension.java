package com.gameplatform.plugin.freekill;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.extension.GameEnhancementExtension;
import com.gameplatform.plugin.extension.PluginConfigField;
import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import com.gameplatform.plugin.freekill.deploy.FreekillDeployConfig;
import lombok.extern.slf4j.Slf4j;
import org.pf4j.Extension;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * FreeKill（新月杀）游戏增强扩展点实现
 *
 * <h3>菜单契约（冻结，见共享契约 §2.2）</h3>
 * 7 项，顺序与 path <b>逐字</b>对应 {@code frontend/src/router/index.ts}——
 * 任何不一致都会导致点击菜单白屏。
 *
 * <h3>通信路线（调研已定）</h3>
 * <ul>
 *   <li><b>在线人数</b>：UDP {@code fkGetDetail}（9527/udp）——官方内建、无鉴权、零成本；</li>
 *   <li><b>管理动作</b>：控制台 stdin（宿主机 {@code script + docker attach <容器>} 注入容器主 pty）——唯一覆盖
 *       踢人/封禁/广播/房间/拓展包全部能力且被社区验证过的通道；</li>
 *   <li><b>配置</b>：文件读写 {@code freekill.server.config.json} + {@code reloadconf} 热生效；</li>
 *   <li><b>日志</b>：{@code freekill.log}（30MB×5 滚动）+ 容器 stdout（崩溃栈只在这里）。</li>
 * </ul>
 * <b>不做</b>：CBOR 客户端协议（要维护一个游戏客户端）、Lua 桥（会污染玩家侧包清单）、
 * 内建 HTTP API（端口硬编码 9000、无鉴权、CORS *）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Extension
public class FreekillExtension implements GameEnhancementExtension {

    @Override
    public String getGameCode() {
        return FreekillConstants.GAME_CODE;
    }

    @Override
    public String getGameName() {
        return "新月杀";
    }

    @Override
    public String getVersion() {
        return "1.0.0";
    }

    @Override
    public String getDescription() {
        return "FreeKill（新月杀）服务器增强插件：UDP 在线人数查询 + 控制台管理通道 + 拓展包管理";
    }

    /**
     * 菜单清单：严格按契约 §2.2（7 项，order 1/10/20/30/40/50/60）。
     */
    @Override
    public List<PluginMenuDeclaration> getMenus() {
        return List.of(
                PluginMenuDeclaration.builder()
                        .title("概览").path("/dashboard").icon("Odometer").order(1)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("控制台").path("/console").icon("Monitor").order(10)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("玩家管理").path("/players").icon("User").order(20)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("房间").path("/rooms").icon("Grid").order(30)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("拓展包").path("/packages").icon("Box").order(40)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("服务器配置").path("/settings").icon("Setting").order(50)
                        .requireInstance(Boolean.TRUE).build(),
                PluginMenuDeclaration.builder()
                        .title("日志").path("/logs").icon("Document").order(60)
                        .requireInstance(Boolean.TRUE).build()
        );
    }

    /**
     * 部署声明：仅 docker-compose（用户既定决策，契约 §8）。
     * <p>
     * 关键要求写在 {@link FreekillDeployConfig}：{@code tty: true} + {@code stdin_open: true}
     * （否则控制台通道完全不可用）、9527 的 <b>TCP 与 UDP 都映射</b>（否则在线人数不可用）。
     */
    @Override
    public List<DeployConfigDeclaration> getDeployConfigs() {
        return List.of(new DeployConfigDeclaration("docker-compose", FreekillDeployConfig.build()));
    }

    /**
     * 插件级配置字段。
     * <p>
     * 这里<b>刻意保持精简</b>：所有真实运维配置都在服务端自己的
     * {@code freekill.server.config.json} 里，通过「服务器配置」页读写并由 {@code reloadconf} 热生效。
     * 在平台侧再镜像一份会导致"两边都能改、以谁为准"的语义混乱。
     */
    @Override
    public List<PluginConfigField> getConfigFields() {
        return List.of(
                PluginConfigField.builder()
                        .key("freekill_console_timeout_ms")
                        .label("控制台命令超时（毫秒）")
                        .type(PluginConfigField.FieldType.NUMBER)
                        .defaultValue(String.valueOf(FreekillConstants.CONSOLE_TIMEOUT_MS))
                        .required(false)
                        .description("单条控制台命令的宿主侧超时；拓展包安装/升级另有 5 分钟超时")
                        .build(),
                PluginConfigField.builder()
                        .key("freekill_udp_timeout_ms")
                        .label("UDP 查询超时（毫秒）")
                        .type(PluginConfigField.FieldType.NUMBER)
                        .defaultValue(String.valueOf(FreekillConstants.UDP_QUERY_TIMEOUT_MS))
                        .required(false)
                        .description("fkGetDetail 查询超时，超时后仪表盘在线人数降级为「未知」而不是 0")
                        .build()
        );
    }

    @Override
    public Map<String, Object> getManifest() {
        Map<String, Object> manifest = new HashMap<>();
        manifest.put("gameCode", getGameCode());
        manifest.put("gameName", getGameName());
        manifest.put("version", getVersion());
        manifest.put("description", getDescription());

        Map<String, String> endpoints = new HashMap<>();
        endpoints.put("dashboard", FreekillConstants.API_PREFIX + "/instances/{instanceId}/dashboard");
        endpoints.put("info", FreekillConstants.API_PREFIX + "/instances/{instanceId}/info");
        endpoints.put("console", FreekillConstants.API_PREFIX + "/instances/{instanceId}/console");
        endpoints.put("consoleHistory", FreekillConstants.API_PREFIX + "/instances/{instanceId}/console/history");
        endpoints.put("players", FreekillConstants.API_PREFIX + "/instances/{instanceId}/players");
        endpoints.put("rooms", FreekillConstants.API_PREFIX + "/instances/{instanceId}/rooms");
        endpoints.put("packages", FreekillConstants.API_PREFIX + "/instances/{instanceId}/packages");
        endpoints.put("settings", FreekillConstants.API_PREFIX + "/instances/{instanceId}/settings");
        endpoints.put("logs", FreekillConstants.API_PREFIX + "/instances/{instanceId}/logs");
        manifest.put("apiEndpoints", endpoints);

        manifest.put("channel", Map.of(
                "udpQuery", "fkGetDetail over udp/9527（在线人数/容量/客户端版本要求）",
                "console", "docker attach <容器> 主 pty（踢人/封禁/广播/房间/拓展包）",
                "requiresTty", true,
                "requiresUdpMapping", true
        ));
        return manifest;
    }

    @Override
    public String getIcon() {
        return "assets/icon.png";
    }

    @Override
    public String getFrontendEntry() {
        return "index.html";
    }
}
