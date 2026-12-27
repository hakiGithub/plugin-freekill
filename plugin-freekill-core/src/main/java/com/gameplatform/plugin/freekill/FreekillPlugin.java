package com.gameplatform.plugin.freekill;

import lombok.extern.slf4j.Slf4j;
import org.pf4j.Plugin;
import org.pf4j.PluginWrapper;

/**
 * 新月杀（FreeKill）游戏服务器增强插件主类
 * <p>
 * 仅承担 PF4J 生命周期日志，业务全部在 Spring 子容器
 * （{@code com.gameplatform.plugin.freekill} 包下，由 {@link FreekillExtension#getBasePackage()} 指定扫描）。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@Slf4j
public class FreekillPlugin extends Plugin {

    public FreekillPlugin(PluginWrapper wrapper) {
        super(wrapper);
    }

    @Override
    public void start() {
        log.info("FreeKill 插件启动中... pluginId={}, version={}",
                wrapper.getPluginId(), wrapper.getDescriptor().getVersion());
    }

    @Override
    public void stop() {
        log.info("FreeKill 插件已停止");
    }

    @Override
    public void delete() {
        log.info("FreeKill 插件卸载中...");
        super.delete();
    }
}
