package com.soulfiremc.plugin.swarm;

import com.soulfiremc.plugin.swarm.command.SwarmCommand;
import com.soulfiremc.plugin.swarm.formation.SwarmCoordinator;
import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;
import com.soulfiremc.plugin.swarm.state.SwarmState;
import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.event.EventBus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers the global #swarm command and drives each Bot's formation slot on core ticks. */
public final class SwarmPlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(SwarmPlugin.class);

    private final ISubCommand command = new SwarmCommand();
    private final EventBus.BotTickCallback tickListener = SwarmCoordinator::tick;

    public SwarmPlugin() {
        super(new PluginInfo(
            "sf-swarm",
            "1.0.0",
            "N-tier Bot command trees, collision-aware formations, and swarm command control.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        if (!CoreAPI.isEnabled()) {
            throw new IllegalStateException("sf-core must be enabled before sf-swarm");
        }

        var commandRegistered = false;
        try {
            CoreAPI.registerCommand(command);
            commandRegistered = true;
            CoreAPI.registerTickListener(tickListener);
            LOGGER.info("sf-swarm enabled with the #swarm command");
        } catch (RuntimeException | Error failure) {
            CoreAPI.unregisterTickListener(tickListener);
            if (commandRegistered) {
                CoreAPI.unregisterCommand(command.getName());
            }
            throw failure;
        }
    }

    @Override
    public void onDisable() {
        if (!CoreAPI.isEnabled()) {
            SwarmGlobalConfig.getInstance().shutdown();
            return;
        }

        CoreAPI.unregisterTickListener(tickListener);
        CoreAPI.unregisterCommand(command.getName());
        for (var context : CoreAPI.botContextManager().allContexts()) {
            context.enqueueTask(SwarmPlugin::detachState);
        }
        SwarmGlobalConfig.getInstance().shutdown();
        LOGGER.info("sf-swarm disabled and detached Bot states");
    }

    private static void detachState(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        SwarmState swarmState = context.getAttachmentOrNull(SwarmState.class);
        if (swarmState == null) {
            return;
        }
        SwarmCoordinator.stopSwarmCommand(context, swarmState);
        SwarmCoordinator.releaseFormation(context, swarmState);
        context.removeAttachment(SwarmState.class);
    }
}
