package com.gameplatform.plugin.freekill.extension;

import com.gameplatform.api.extension.AbstractExtension;
import com.gameplatform.plugin.extension.ExtensionModel;
import com.gameplatform.plugin.extension.Strategy;
import com.gameplatform.plugin.freekill.extension.spec.FkSpecs;

/**
 * 玩家档案资源（插件隔离策略，物理表 {@code ext_plugin-freekill}）
 * <p>
 * 契约 §4 指定 FreeKill 插件的持久化资源类为 {@code FkPlayerProfile}，用途「玩家档案」。
 * <p>
 * 为什么用 {@link Strategy#PLUGIN_ISOLATED} 而不是 {@code MODEL_ISOLATED}：本插件只有一个
 * 扩展资源模型，数据量小（每个玩家一行），建一张独立表没收益；
 * 插件隔离已经保证跨插件不可见。
 *
 * @author GamePlatform
 * @version 1.0.0
 */
@ExtensionModel(strategy = Strategy.PLUGIN_ISOLATED, kind = "PlayerProfile")
public class FkPlayerProfile extends AbstractExtension<FkSpecs.PlayerProfile> {
}
