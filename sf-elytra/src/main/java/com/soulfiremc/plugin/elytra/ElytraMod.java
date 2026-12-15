package com.soulfiremc.plugin.elytra;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point for the independently loadable sf-elytra plugin. */
public final class ElytraMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new ElytraPlugin());
    }
}
