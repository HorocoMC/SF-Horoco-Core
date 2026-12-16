package com.soulfiremc.plugin.swarm;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point for the independently loadable sf-swarm plugin. */
public final class SwarmMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new SwarmPlugin());
    }
}
