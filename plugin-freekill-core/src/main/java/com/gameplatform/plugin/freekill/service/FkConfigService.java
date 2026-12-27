package com.gameplatform.plugin.freekill.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.gameplatform.plugin.freekill.FreekillConstants;
import com.gameplatform.plugin.service.InstanceFileService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 服务器配置服务（{@code freekill.server.config.json}）
 *
 * <h3>为什么直接改文件而不是走控制台</h3>
 * FreeKill 的配置<b>没有</b>控制台写命令，只有 {@code reloadconf}（让服务端重读文件）。
 * 所以流程是：宿主 {@code InstanceFileService} 改写 JSON → 控制台 {@code reloadconf} 热生效
 * （<b>不需要重启</b>）。这是本插件里唯一一处「改文件而不是发命令」的写操作，
 * 也是唯一安全的那种——配置文件只被服务端读，没有被内存事务钉住。
 *
 * <h3>字段依据：官方 config.html + freekill.server.config.json.example</h3>
 * <table>
 *   <tr><th>字段</th><th>含义</th></tr>
 *   <tr><td>capacity</td><td>全服最大玩家容量</td></tr>
 *   <tr><td>description</td><td>服务器简介（加入界面显示）</td></tr>
 *   <tr><td>iconUrl</td><td>图标 URL，必须是网络图片</td></tr>
 *   <tr><td>motd</td><td>进大厅公告，支持 markdown</td></tr>
 *   <tr><td>banwords</td><td>违禁词数组</td></tr>
 *   <tr><td>tempBanTime</td><td>逃跑玩家自动封禁分钟数，0=关闭</td></tr>
 *   <tr><td>hiddenPacks</td><td>对玩家隐藏的拓展包</td></tr>
 *   <tr><td>disabledFeatures</td><td>禁用功能（AddRobot / ChangeRoom）</td></tr>
 *   <tr><td>enableWhitelist</td><td>白名单开关</td></tr>
 *   <tr><td>roomCountPerThread</td><td>每个 Lua 线程承载的房间数</td></tr>
 *   <tr><td>maxPlayersPerDevice</td><td>每设备最多注册账号数</td></tr>
 * </table>
 * <b>注意</b>：配置里<b>没有端口项</b>（端口只能 {@code -p} 命令行参数）、
 * <b>没有管理密码项</b>（服务端无管理密码）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
@Service
public class FkConfigService {

    /** 允许通过本页面修改的字段白名单（写回时只覆盖这些键，其余原样保留） */
    public static final List<String> EDITABLE_FIELDS = List.of(
            "capacity", "description", "iconUrl", "motd", "banwords", "tempBanTime",
            "hiddenPacks", "disabledFeatures", "enableWhitelist", "roomCountPerThread", "maxPlayersPerDevice");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InstanceFileService instanceFileService;
    private final FkConsoleService consoleService;
    private final FkQueryService queryService;

    public FkConfigService(InstanceFileService instanceFileService, FkConsoleService consoleService,
                           FkQueryService queryService) {
        this.instanceFileService = instanceFileService;
        this.consoleService = consoleService;
        this.queryService = queryService;
    }

    /**
     * 读取服务器配置。
     * <p>
     * 配置文件是<b>可选</b>的（不存在即用服务端默认值），所以文件缺失时返回
     * {@code exists=false} 而不是报错。
     *
     * @param instanceId 实例 ID
     * @return 配置内容 + 元信息
     */
    public Map<String, Object> readConfig(long instanceId) {
        Map<String, Object> result = new LinkedHashMap<>();
        String raw = null;
        try {
            if (instanceFileService.exists(instanceId, FreekillConstants.SERVER_CONFIG_FILE)) {
                raw = instanceFileService.readTextFile(instanceId, FreekillConstants.SERVER_CONFIG_FILE);
            }
        } catch (RuntimeException e) {
            result.put("exists", false);
            result.put("error", "读取配置文件失败: " + e.getMessage());
            return result;
        }
        if (raw == null || raw.isBlank()) {
            result.put("exists", false);
            result.put("config", defaultConfig());
            result.put("note", "未找到 freekill.server.config.json，服务端正在使用内置默认值；保存后将生成该文件");
            return result;
        }
        try {
            JsonNode node = MAPPER.readTree(raw);
            @SuppressWarnings("unchecked")
            Map<String, Object> map = MAPPER.convertValue(node, Map.class);
            result.put("exists", true);
            result.put("config", map);
            result.put("path", FreekillConstants.SERVER_CONFIG_FILE);
        } catch (Exception e) {
            result.put("exists", true);
            result.put("error", "配置文件不是合法 JSON: " + e.getMessage());
            result.put("raw", raw.length() > 4000 ? raw.substring(0, 4000) + "…" : raw);
        }
        return result;
    }

    /**
     * 保存配置并热重载。
     *
     * <p>写回策略：<b>读-合并-写</b>。只覆盖 {@link #EDITABLE_FIELDS} 里出现过的键，
     * 其余键（包括未来版本新增的字段）原样保留——否则一次保存就会把服务端不认识
     * 但实际生效的配置项抹掉。
     *
     * @param instanceId   实例 ID
     * @param patch        只含要改的键
     * @param reload       是否下发 {@code reloadconf} 热生效
     * @return 保存结果
     */
    public Map<String, Object> saveConfig(long instanceId, Map<String, Object> patch, boolean reload) {
        if (patch == null || patch.isEmpty()) {
            throw new IllegalArgumentException("没有需要保存的配置项");
        }
        ObjectNode root = readRawObject(instanceId);
        List<String> applied = new ArrayList<>();
        Iterator<Map.Entry<String, Object>> it = patch.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Object> entry = it.next();
            String key = entry.getKey();
            if (!EDITABLE_FIELDS.contains(key)) {
                throw new IllegalArgumentException("不允许修改的配置项: " + key
                        + "（可改：" + String.join(", ", EDITABLE_FIELDS) + "）");
            }
            root.set(key, MAPPER.valueToTree(entry.getValue()));
            applied.add(key);
        }
        String content;
        try {
            content = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("配置序列化失败: " + e.getMessage(), e);
        }
        // 文字里的换行必须转义（官方文档：motd 换行需转成 \n），否则服务端 JSON 解析会失败
        instanceFileService.writeTextFile(instanceId, FreekillConstants.SERVER_CONFIG_FILE, content);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("applied", applied);
        result.put("path", FreekillConstants.SERVER_CONFIG_FILE);
        String reloadOutput = null;
        if (reload) {
            try {
                reloadOutput = consoleService.execute(instanceId, "reloadconf");
                result.put("reloaded", true);
            } catch (RuntimeException e) {
                // 配置已落盘，但热重载失败：服务端仍是旧配置，必须让用户知道
                result.put("reloaded", false);
                result.put("reloadError", e.getMessage());
            }
        }
        result.put("reloadOutput", reloadOutput);
        return result;
    }

    /**
     * 综合状态：实例连通性 + UDP 详情 + 配置 + 拓展包影响说明（给「服务器配置」页用）。
     *
     * @param instanceId 实例 ID
     * @return 状态集合
     */
    public Map<String, Object> status(long instanceId) {
        Map<String, Object> result = new LinkedHashMap<>();
        FkDetailParser.Detail detail = queryService.queryDetail(instanceId);
        Map<String, Object> udp = new LinkedHashMap<>();
        udp.put("available", detail.available());
        udp.put("onlinePlayers", detail.onlinePlayers());
        udp.put("capacity", detail.capacity());
        udp.put("minClientVersion", detail.minClientVersion());
        udp.put("description", detail.description());
        udp.put("iconUrl", detail.iconUrl());
        udp.put("elementCount", detail.elementCount());
        udp.put("warning", detail.warning());
        result.put("udp", udp);
        result.put("console", consoleService.testConnection(instanceId));
        result.put("versionWarning",
                "服务端与客户端版本强绑定（握手用 semver 区间硬校验）：升级服务端后，"
                        + "低于服务端要求版本的旧客户端会直接握手失败并断线，玩家必须先升级客户端。");
        result.put("portHint",
                "端口由 -p 参数决定（TCP/UDP 共用）。FreeKill 对非法端口（<1024 或 >65535）"
                        + "不会报错，而是随机选一个端口——所以本插件在部署向导里就拦住了非法值。");
        return result;
    }

    private ObjectNode readRawObject(long instanceId) {
        try {
            if (instanceFileService.exists(instanceId, FreekillConstants.SERVER_CONFIG_FILE)) {
                String raw = instanceFileService.readTextFile(instanceId, FreekillConstants.SERVER_CONFIG_FILE);
                if (raw != null && !raw.isBlank()) {
                    JsonNode node = MAPPER.readTree(raw);
                    if (node.isObject()) {
                        return (ObjectNode) node;
                    }
                    log.warn("FreeKill 配置文件根节点不是对象，将重建: instanceId={}", instanceId);
                }
            }
        } catch (RuntimeException | java.io.IOException e) {
            log.warn("读取 FreeKill 配置文件失败，将以默认值重建: instanceId={}, err={}",
                    instanceId, e.getMessage());
        }
        return MAPPER.createObjectNode();
    }

    /** 与服务端 {@code freekill.server.config.json.example} 对齐的默认值 */
    private static Map<String, Object> defaultConfig() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("banwords", List.of());
        m.put("description", "FreeKill Server");
        m.put("iconUrl", "default");
        m.put("capacity", 100);
        m.put("tempBanTime", 20);
        m.put("motd", "Welcome!");
        m.put("hiddenPacks", List.of());
        m.put("disabledFeatures", List.of("AddRobot"));
        m.put("enableWhitelist", false);
        m.put("roomCountPerThread", 2000);
        m.put("maxPlayersPerDevice", 50);
        return m;
    }
}
