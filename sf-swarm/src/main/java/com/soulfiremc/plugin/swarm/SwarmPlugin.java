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
    private final EventBus.BotTickCallback tickListener = this::onBotTick;
    private volatile boolean active;

    public SwarmPlugin() {
        super(new PluginInfo(
            "sf-swarm",
            "1.2.2-Beta",
            "N-tier Bot command trees, collision-aware formations, and swarm command control.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        active = false;
        if (!CoreAPI.isAvailable()) {
            LOGGER.warn("sf-core API is unavailable; sf-swarm is standing by without registering its command or Tick listener");
            return;
        }

        var commandRegistered = false;
        try {
            CoreAPI.registerCommand(command);
            commandRegistered = true;
            CoreAPI.registerTickListener(tickListener);
            active = true;
            LOGGER.info("sf-swarm enabled with the #swarm command");
        } catch (RuntimeException | Error failure) {
            active = false;
            try {
                if (CoreAPI.isAvailable()) {
                    CoreAPI.unregisterTickListener(tickListener);
                    if (commandRegistered) {
                        CoreAPI.unregisterCommand(command.getName());
                    }
                }
            } catch (RuntimeException | LinkageError cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            if (!CoreAPI.isAvailable()) {
                LOGGER.warn("sf-core became unavailable during sf-swarm startup; remaining in standby", failure);
                return;
            }
            throw failure;
        }
    }

    @Override
    public void onDisable() {
        var wasActive = active;
        active = false;
        if (!wasActive || !CoreAPI.isAvailable()) {
            SwarmGlobalConfig.getInstance().shutdown();
            return;
        }

        try {
            CoreAPI.unregisterTickListener(tickListener);
            CoreAPI.unregisterCommand(command.getName());
            for (var context : CoreAPI.botContextManager().allContexts()) {
                if (!context.enqueueTask(SwarmPlugin::detachState) && !context.isClosed()) {
                    LOGGER.warn("Could not queue swarm-state cleanup for Bot {}", context.getBotName());
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // If sf-core is shutting down concurrently, its context close path disposes Bot attachments.
            LOGGER.debug("sf-core became unavailable while sf-swarm was closing", unavailable);
        } finally {
            SwarmGlobalConfig.getInstance().shutdown();
        }
        LOGGER.info("sf-swarm disabled; queued Bot-state cleanup");
    }

    private void onBotTick(BotContext context) {
        if (active) {
            SwarmCoordinator.tick(context);
        }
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
        SwarmCoordinator.releasePortalControl(context);
        context.removeAttachment(SwarmState.class);
    }
}
