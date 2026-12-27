package com.gameplatform.plugin.freekill.service;

import java.util.regex.Pattern;

/**
 * {@code freekill.log} 事件正则集合
 *
 * <h3>格式</h3>
 * 文件 sink（非彩色）：{@code %C-%m-%d %H:%M:%S.%e %t[%L] %v}
 * <pre>
 * 2026-12-24 02:11:02.123456 Shell[I] 玩家名[/1.2.3.4] logged in (uid=12,connid=34)
 * </pre>
 * 因此所有事件正则都是<b>子串匹配</b>（{@code find()}），不带行首锚点。
 *
 * <p>来源：调研 §3.2④，逐条核对过 {@code user_manager.cpp} / {@code serverplayer.cpp}
 * / {@code auth.cpp} / {@code shell.cpp} 的 spdlog 调用。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FkLogParser {

    private FkLogParser() {
    }

    /** 登录：{@code {name}[/{ip}] logged in (uid={uid},connid={connid})} */
    public static final Pattern LOGIN = Pattern.compile(
            "(?<name>[^/\\s]+)\\[/(?<ip>[^\\]]+)\\] logged in \\(uid=(?<uid>\\d+),connid=(?<connid>\\d+)\\)");

    /** 重连：与登录同形，动词换成 reconnected */
    public static final Pattern RECONNECT = Pattern.compile(
            "(?<name>[^/\\s]+)\\[/(?<ip>[^\\]]+)\\] reconnected \\(uid=(?<uid>\\d+),connid=(?<connid>\\d+)\\)");

    /** 登出：{@code {name} ({connid}) logged out} */
    public static final Pattern LOGOUT = Pattern.compile(
            "(?<name>\\S+) \\((?<connid>\\d+)\\) logged out");

    /** 断线：{@code client {ip} lost connection: {reason}} */
    public static final Pattern LOST_CONNECTION = Pattern.compile(
            "client (?<ip>\\S+) lost connection: (?<reason>.*)");

    /** 封设备码：{@code Refused banned UUID: {uuid}} */
    public static final Pattern BANNED_UUID = Pattern.compile(
            "Refused banned UUID: (?<uuid>\\S+)");

    /** 临时封禁：{@code Temp banned {name} for {min} minute(s).} */
    public static final Pattern TEMP_BAN = Pattern.compile(
            "Temp banned (?<name>.+?) for (?<min>\\d+) minute\\(s\\)\\.");

    /** 启动就绪：{@code server is ready to listen on [{addr}]:{port}} */
    public static final Pattern SERVER_READY = Pattern.compile(
            "server is ready to listen on \\[(?<addr>[^\\]]+)\\]:(?<port>\\d+)");
}
