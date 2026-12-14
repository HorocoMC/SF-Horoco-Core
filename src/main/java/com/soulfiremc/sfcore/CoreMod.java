package com.soulfiremc.sfcore;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/**
 * Fabric 模组入口。
 *
 * <p>SoulFire 插件本质上是普通 Fabric 模组：Fabric 在启动时调用本类的
 * {@link #onInitialize()}，我们再把 {@link CorePlugin} 注册进 SoulFire 的插件系统。
 * 构建产物（jar）放入 SoulFire 的 {@code minecraft/mods} 目录并重启 SoulFire 即可生效。</p>
 */
public final class CoreMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new CorePlugin());
    }
}
