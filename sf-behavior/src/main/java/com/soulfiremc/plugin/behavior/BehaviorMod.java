package com.soulfiremc.plugin.behavior;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point for the independently loadable sf-behavior plugin. */
public final class BehaviorMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new BehaviorPlugin());
    }
}
