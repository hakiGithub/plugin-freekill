package com.gameplatform.plugin.freekill;

import com.gameplatform.plugin.extension.DeployConfigDeclaration;
import com.gameplatform.plugin.extension.PluginMenuDeclaration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 扩展点契约测试
 *
 * <p>扩展点是宿主加载插件的契约面：字段写错会导致<b>菜单不显示</b>或<b>点击白屏</b>。
 * 这里锁住四类关键契约：
 * <ol>
 *   <li>游戏标识（gameCode 全局唯一，决定 API 前缀与插件目录）；</li>
 *   <li>菜单清单（契约 §2.2 的 7 项，逐字）；</li>
 *   <li><b>前端路由与 getMenus() 逐字对齐</b>——直接读 {@code frontend/src/router/index.ts}
 *       做交叉校验，这是"菜单点击白屏"的唯一防线；</li>
 *   <li>部署声明（docker-compose + tty/stdin_open + TCP/UDP 双映射）。</li>
 * </ol>
 */
@DisplayName("扩展点契约")
class FreekillExtensionTest {

    private final FreekillExtension extension = new FreekillExtension();

    /** 契约 §2.2 冻结的 7 项（order / path / title / icon） */
    private static final List<String[]> CONTRACT_MENUS = List.of(
            new String[]{"1", "/dashboard", "概览", "Odometer"},
            new String[]{"10", "/console", "控制台", "Monitor"},
            new String[]{"20", "/players", "玩家管理", "User"},
            new String[]{"30", "/rooms", "房间", "Grid"},
            new String[]{"40", "/packages", "拓展包", "Box"},
            new String[]{"50", "/settings", "服务器配置", "Setting"},
            new String[]{"60", "/logs", "日志", "Document"}
    );

    // ==================== 标识 ====================

    @Test
    @DisplayName("游戏标识与常量一致（契约 §1 命名）")
    void exposesGameIdentity() {
        assertThat(extension.getGameCode()).isEqualTo(FreekillConstants.GAME_CODE).isEqualTo("freekill");
        assertThat(extension.getGameName()).isEqualTo("新月杀");
        assertThat(extension.getVersion()).isNotBlank();
        assertThat(extension.getDescription()).isNotBlank();
        assertThat(FreekillConstants.API_PREFIX).isEqualTo("/api/plugin/freekill");
    }

    @Test
    @DisplayName("前端入口指向 index.html，图标非空")
    void exposesFrontendEntry() {
        assertThat(extension.getFrontendEntry()).isEqualTo("index.html");
        assertThat(extension.getIcon()).isNotBlank();
    }

    // ==================== 菜单（契约 §2.2） ====================

    @Test
    @DisplayName("菜单严格按契约 §2.2：7 项，path/title/icon/order 逐字一致")
    void declaresContractMenus() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        assertThat(menus).hasSize(CONTRACT_MENUS.size());
        for (int i = 0; i < CONTRACT_MENUS.size(); i++) {
            String[] expected = CONTRACT_MENUS.get(i);
            PluginMenuDeclaration actual = menus.get(i);
            assertThat(String.valueOf(actual.getOrder())).as("order #%d", i).isEqualTo(expected[0]);
            assertThat(actual.getPath()).as("path #%d", i).isEqualTo(expected[1]);
            assertThat(actual.getTitle()).as("title #%d", i).isEqualTo(expected[2]);
            assertThat(actual.getIcon()).as("icon #%d", i).isEqualTo(expected[3]);
        }
    }

    @Test
    @DisplayName("菜单 path 唯一、order 严格递增、全部 requireInstance=true")
    void menusAreOrderedUniqueAndInstanceScoped() {
        List<PluginMenuDeclaration> menus = extension.getMenus();

        assertThat(menus).extracting(PluginMenuDeclaration::getPath).doesNotHaveDuplicates();
        List<Integer> orders = menus.stream().map(PluginMenuDeclaration::getOrder).toList();
        assertThat(orders).doesNotContainNull().isSorted().doesNotHaveDuplicates();
        assertThat(menus).allSatisfy(m -> {
            assertThat(m.getIcon()).isNotBlank();
            assertThat(m.getRequireInstance()).isTrue();
            assertThat(m.getPath()).startsWith("/");
        });
    }

    // ==================== 前后端路由交叉校验（防白屏） ====================

    @Test
    @DisplayName("前端 router/index.ts 的路由与 getMenus() 的 path 逐字一致")
    void frontendRoutesMatchMenus() throws IOException {
        Path routerFile = Paths.get("..", "frontend", "src", "router", "index.ts");
        if (!Files.exists(routerFile)) {
            routerFile = Paths.get("frontend", "src", "router", "index.ts");
        }
        // 前端尚未构建/检出时跳过（例如只构建后端），不阻断后端 UT
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.exists(routerFile),
                "未找到前端路由文件（前端未检出）: " + routerFile.toAbsolutePath());

        String source = Files.readString(routerFile, StandardCharsets.UTF_8);
        List<String> frontendPaths = new ArrayList<>();
        // 只取 `path: '/xxx'` 形式的静态路由，忽略 '/' 重定向与 catch-all
        Matcher m = Pattern.compile("path:\\s*'([^'*:]+)'").matcher(source);
        while (m.find()) {
            String path = m.group(1);
            if (!path.equals("/")) {
                frontendPaths.add(path);
            }
        }

        List<String> menuPaths = extension.getMenus().stream().map(PluginMenuDeclaration::getPath).toList();
        assertThat(frontendPaths)
                .as("前端路由 %s 必须与 getMenus() %s 完全一致，否则点击菜单白屏", frontendPaths, menuPaths)
                .containsExactlyInAnyOrderElementsOf(menuPaths);
    }

    // ==================== 部署声明（契约 §8） ====================

    @Test
    @DisplayName("部署声明只有 docker-compose 一种")
    void declaresDockerComposeOnly() {
        List<DeployConfigDeclaration> configs = extension.getDeployConfigs();
        assertThat(configs).hasSize(1);
        assertThat(configs.get(0).deployType()).isEqualTo("docker-compose");
    }

    @Test
    @DisplayName("compose 模板必须有 tty/stdin_open（否则控制台通道完全不可用）")
    @SuppressWarnings("unchecked")
    void composeTemplateRequiresTtyAndStdin() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();
        String template = (String) config.get("composeTemplate");

        assertThat(template).contains("tty: true");
        assertThat(template).contains("stdin_open: true");
        assertThat(config.get("workingDir")).isEqualTo("/app");
        assertThat((List<String>) config.get("namedVolumes"))
                .containsExactlyInAnyOrder("freekill-packages", "freekill-server");
    }

    @Test
    @DisplayName("compose 模板必须同时映射 9527 的 TCP 与 UDP（缺 UDP 则在线人数不可用）")
    @SuppressWarnings("unchecked")
    void composeTemplateMapsBothTcpAndUdp() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();
        String template = (String) config.get("composeTemplate");

        assertThat(template).contains("\"${PORT}:9527\"");
        assertThat(template).contains("\"${PORT}:9527/udp\"");
        // 绝不暴露 9000（内建 Admin API 无鉴权 + CORS *，见风险 R4）
        assertThat(template).doesNotContain("9000");
    }

    @Test
    @DisplayName("镜像钉死社区镜像版本，注释说明滞后于上游（不用 latest）")
    @SuppressWarnings("unchecked")
    void composeTemplatePinsImage() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();
        String template = (String) config.get("composeTemplate");
        List<Map<String, Object>> variables = (List<Map<String, Object>>) config.get("variables");

        assertThat(template).contains("${IMAGE_REPO}:${IMAGE_TAG}");
        Map<String, Object> imageTag = variables.stream()
                .filter(v -> "IMAGE_TAG".equals(v.get("name"))).findFirst().orElseThrow();
        assertThat(imageTag.get("defaultValue")).isEqualTo("0.1.14");
        assertThat(String.valueOf(imageTag.get("description"))).contains("0.1.17");
        Map<String, Object> imageRepo = variables.stream()
                .filter(v -> "IMAGE_REPO".equals(v.get("name"))).findFirst().orElseThrow();
        assertThat(imageRepo.get("defaultValue")).isEqualTo("firfe/freekill");
    }

    @Test
    @DisplayName("PORT 变量默认 9527 且描述里说明了非法端口会被静默随机（R9）")
    @SuppressWarnings("unchecked")
    void portVariableDocumentsSilentFallback() {
        Map<String, Object> config = extension.getDeployConfigs().get(0).config();
        List<Map<String, Object>> variables = (List<Map<String, Object>>) config.get("variables");
        Map<String, Object> port = variables.stream()
                .filter(v -> "PORT".equals(v.get("name"))).findFirst().orElseThrow();

        assertThat(port.get("defaultValue")).isEqualTo("9527");
        assertThat(String.valueOf(port.get("description")))
                .contains("1024").contains("随机");
    }

    // ==================== manifest ====================

    @Test
    @DisplayName("manifest 端点全部落在 /api/plugin/freekill 前缀下")
    @SuppressWarnings("unchecked")
    void manifestEndpointsUseCorrectPrefix() {
        Map<String, Object> manifest = extension.getManifest();

        assertThat(manifest).containsEntry("gameCode", "freekill");
        assertThat(manifest).containsKeys("gameName", "version", "description", "apiEndpoints", "channel");
        Map<String, String> endpoints = (Map<String, String>) manifest.get("apiEndpoints");
        assertThat(endpoints).containsKeys("dashboard", "console", "players", "rooms", "packages",
                "settings", "logs");
        assertThat(endpoints.values()).allSatisfy(url -> assertThat(url).startsWith("/api/plugin/freekill"));
        Map<String, Object> channel = (Map<String, Object>) manifest.get("channel");
        assertThat(channel).containsEntry("requiresTty", true).containsEntry("requiresUdpMapping", true);
    }
}
