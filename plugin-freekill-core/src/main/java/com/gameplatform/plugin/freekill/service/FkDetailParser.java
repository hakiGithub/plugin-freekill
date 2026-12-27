package com.gameplatform.plugin.freekill.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * UDP {@code fkGetDetail} 响应解析器
 *
 * <h3>协议原文</h3>
 * {@code src/network/server_socket.cpp} 的 {@code udpListener()}：
 * <pre>
 * } else if (sv.starts_with("fkGetDetail,")) {
 *     auto json = nlohmann::json {
 *         "0.5.22+",                        // [0] 最低客户端版本要求
 *         conf.iconUrl,                     // [1] 服务器图标 URL
 *         conf.description,                 // [2] 服务器描述
 *         conf.capacity,                    // [3] 容量
 *         um.getPlayers().size(),           // [4] 当前在线人数
 *         std::string(sv).substr(12)        // [5] 原样回显请求逗号后内容
 *     }.dump();
 * }
 * </pre>
 *
 * <h3>为什么要做容错</h3>
 * <b>这是一个位置敏感、没有字段名的裸数组。</b>上游只要在中间插一个字段，后面全部错位：
 * 把描述当人数、把人数当容量，界面上就是「在线 890 人 / 容量 12」这种荒唐数字。
 * 因此本解析器：
 * <ol>
 *   <li><b>只取前 5 个元素</b>（下标 0–4），第 6 个是回显，忽略；</li>
 *   <li><b>长度容错</b>：少于 3 个元素直接判定「不可信」返回 {@link Detail#unavailable}；
 *       3–4 个元素时缺失字段为 null，而不是 0；</li>
 *   <li><b>类型校验</b>：人数/容量必须是数字节点或「纯数字字符串」；
 *       元素 4 不是数字时<b>不猜</b>（可能是上游新增了字段导致错位），直接置 null 并记 warning；</li>
 *   <li><b>从不抛异常</b>：非 JSON、超长、乱码一律返回 unavailable。</li>
 * </ol>
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FkDetailParser {

    /** 最低可信元素数（0 版本、1 图标、2 描述） */
    public static final int MIN_ELEMENTS = 3;

    /** 协议当前定义的元素数（含回显共 6，前 5 个是数据） */
    public static final int DATA_ELEMENTS = 5;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private FkDetailParser() {
    }

    /**
     * 解析 UDP 响应。
     *
     * @param payload UDP 收到的原始字节（UTF-8 JSON 数组）
     * @return 解析结果；不可信时 {@link Detail#available()} 为 false
     */
    public static Detail parse(byte[] payload) {
        if (payload == null || payload.length == 0) {
            return Detail.unavailable("UDP 响应为空", 0);
        }
        String text = new String(payload, java.nio.charset.StandardCharsets.UTF_8).strip();
        return parseText(text);
    }

    /**
     * 解析 UDP 响应文本。
     *
     * @param text 响应文本
     * @return 解析结果
     */
    public static Detail parseText(String text) {
        if (text == null || text.isBlank()) {
            return Detail.unavailable("UDP 响应为空", 0);
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (Exception e) {
            return Detail.unavailable("UDP 响应不是合法 JSON: " + abbreviate(text), 0);
        }
        if (root == null || !root.isArray()) {
            return Detail.unavailable("UDP 响应不是 JSON 数组", 0);
        }
        int size = root.size();
        if (size < MIN_ELEMENTS) {
            return Detail.unavailable(
                    "UDP 响应元素数 " + size + " 少于协议下界 " + MIN_ELEMENTS + "（协议可能已变更）", size);
        }

        String minClientVersion = asText(root.get(0));
        String iconUrl = asText(root.get(1));
        String description = asText(root.get(2));

        // 只取前 5 个：下标 3 = 容量，下标 4 = 在线人数
        Integer capacity = size > 3 ? asInt(root.get(3)) : null;
        Integer online = size > 4 ? asInt(root.get(4)) : null;

        String warning = null;
        if (size > 4 && online == null) {
            // 位置敏感：元素 4 不是数字，很可能是上游在 3 之前插了字段
            warning = "元素[4] 不是数字，在线人数不可信（服务端可能已新增字段导致错位）";
            capacity = null;
        } else if (size <= 4) {
            warning = "响应只有 " + size + " 个元素，缺少在线人数字段";
        }
        if (!looksLikeVersion(minClientVersion)) {
            minClientVersion = null;
            warning = warning == null
                    ? "元素[0] 不是版本号（0.x+ 形式），最低客户端版本不可信"
                    : warning;
        }
        return new Detail(true, minClientVersion, iconUrl, description, capacity, online, size, warning);
    }

    /**
     * 构造 UDP 请求载荷：{@code fkGetDetail,<任意字符串>}。
     * <p>
     * 服务端 {@code starts_with("fkGetDetail,")} 判断，回显 {@code substr(12)}（"fkGetDetail," 恰好 12 字符），
     * 回显内容不影响任何功能，这里带上 {@code FreeKillPlugin} 便于在服务端抓包时识别来源。
     *
     * @return 请求载荷
     */
    public static byte[] buildRequest() {
        return ("fkGetDetail,GamePlatform").getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static boolean looksLikeVersion(String s) {
        if (s == null || s.isBlank()) {
            return false;
        }
        return s.matches("^\\d+\\.\\d+(\\.\\d+)?[^\\s]*$") || s.matches("^\\d+(\\.\\d+)*[+$]?$");
    }

    private static String asText(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isTextual()) {
            String s = node.asText().strip();
            return s.isEmpty() ? null : s;
        }
        if (node.isNumber() || node.isBoolean()) {
            return node.asText();
        }
        // 对象/数组不是文本字段，视为异常但保留 JSON 原文便于排错
        return node.toString();
    }

    /**
     * 数字字段解析：数字节点直接取；纯数字字符串兼容（某些构建把 int 序列化成带引号）；
     * <b>负数或非整数一律视为不可信</b>。
     */
    private static Integer asInt(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isNumber()) {
            double d = node.asDouble();
            if (d < 0 || d != Math.floor(d) || d > Integer.MAX_VALUE) {
                return null;
            }
            return (int) d;
        }
        if (node.isTextual()) {
            String s = node.asText().strip();
            if (!s.matches("^\\d{1,9}$")) {
                return null;
            }
            return Integer.parseInt(s);
        }
        return null;
    }

    private static String abbreviate(String s) {
        String t = s.strip();
        return t.length() <= 120 ? t : t.substring(0, 120) + "...";
    }

    /**
     * UDP 详情解析结果。
     *
     * @param available        是否可信（false 表示下游应降级为「未知」，不要展示数字）
     * @param minClientVersion 最低客户端版本要求（服务端与客户端版本强绑定，升级服务端后旧客户端连不上）
     * @param iconUrl          图标 URL
     * @param description      服务器描述
     * @param capacity         全服容量（下标 3）
     * @param onlinePlayers    在线人数（下标 4）
     * @param elementCount     实际收到的元素个数
     * @param warning          容错提示（非致命，前端可展示）
     */
    public record Detail(boolean available, String minClientVersion, String iconUrl, String description,
                         Integer capacity, Integer onlinePlayers, int elementCount, String warning) {

        /** 不可用结果 */
        public static Detail unavailable(String reason, int elementCount) {
            return new Detail(false, null, null, null, null, null, elementCount, reason);
        }

        /** 人数上限是否可用 */
        public boolean hasCapacity() {
            return capacity != null && capacity > 0;
        }
    }
}
