package com.soulfiremc.plugin.extension;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point for the independently loadable sf-extension plugin. */
public final class ExtensionMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new ExtensionPlugin());
    }
}