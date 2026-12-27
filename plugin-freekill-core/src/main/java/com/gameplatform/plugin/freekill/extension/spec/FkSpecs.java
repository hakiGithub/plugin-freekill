package com.gameplatform.plugin.freekill.extension.spec;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * FreeKill 扩展资源 Spec 集合
 * <p>
 * 业务数据以静态嵌套类集中声明，经 Jackson 序列化进扩展资源的 spec 列。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
public final class FkSpecs {

    private FkSpecs() {
    }

    /**
     * 玩家档案
     * <p>
     * 字段只保留「控制台能拿到 + 平台侧有运维价值」的部分。胜率/时长等战绩数据
     * 存在服务端 {@code server/users.db} 的 {@code usergameinfo} / {@code pWinRate} 表里，
     * 但本插件<b>不直连 SQLite</b>（服务端对 users.db 有长事务、内存缓存不会因外部写入刷新，
     * 见调研 §3.2⑤），所以不在这里镜像它们。
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class PlayerProfile {
        /** 实例 ID */
        private Long instanceId;
        /** 玩家名（服务端按名字定位玩家） */
        private String playerName;
        /** lsplayer 给出的 state 码（随版本语义可能变化，仅作参考） */
        private Integer state;
        /** 首次被本插件观测到的时间（epochMilli） */
        private Long firstSeenAt;
        /** 最近一次在线被观测到的时间（epochMilli） */
        private Long lastSeenAt;
    }
}
