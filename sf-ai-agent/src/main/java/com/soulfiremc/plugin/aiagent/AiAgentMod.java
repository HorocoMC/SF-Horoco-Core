package com.soulfiremc.plugin.aiagent;

import com.soulfiremc.server.api.SoulFireAPI;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point that registers sf-ai-agent with the SoulFire plugin lifecycle. */
public final class AiAgentMod implements ModInitializer {
    @Override
    public void onInitialize() {
        SoulFireAPI.loadPlugin(new AiAgentPlugin());
    }
}
