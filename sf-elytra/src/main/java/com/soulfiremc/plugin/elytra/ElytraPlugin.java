package com.soulfiremc.plugin.elytra;

import com.soulfiremc.plugin.elytra.api.ElytraAPI;
import com.soulfiremc.plugin.elytra.command.ElytraConfigCommand;
import com.soulfiremc.plugin.elytra.command.FlyFollowCommand;
import com.soulfiremc.plugin.elytra.command.FlyStopCommand;
import com.soulfiremc.plugin.elytra.command.FlyToCommand;
import com.soulfiremc.plugin.elytra.flight.ElytraController;
import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.event.EventBus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers Elytra commands and drives flight/rescue state from sf-core's per-Bot tick bus. */
public final class ElytraPlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(ElytraPlugin.class);

    private final ISubCommand[] commands = {
        new FlyToCommand(),
        new FlyFollowCommand(),
        new FlyStopCommand(),
        new ElytraConfigCommand()
    };
    private final EventBus.BotTickCallback tickListener = this::onBotTick;
    private volatile boolean active;

    public ElytraPlugin() {
        super(new PluginInfo(
            "sf-elytra",
            "1.2.2-Beta",
            "Independent per-Bot Elytra flight navigation, firework boosting, and fall rescue.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        active = false;
        if (!CoreAPI.isAvailable()) {
            LOGGER.warn("sf-core API is unavailable; sf-elytra is standing by without registering commands or Tick listeners");
            return;
        }

        var registeredCommands = 0;
        try {
            for (var command : commands) {
                CoreAPI.registerCommand(command);
                registeredCommands++;
            }
            CoreAPI.registerTickListener(tickListener);
            active = true;
            LOGGER.info("sf-elytra enabled with {} commands", registeredCommands);
        } catch (RuntimeException | Error failure) {
            active = false;
            try {
                if (CoreAPI.isAvailable()) {
                    CoreAPI.unregisterTickListener(tickListener);
                    for (var index = 0; index < registeredCommands; index++) {
                        CoreAPI.unregisterCommand(commands[index].getName());
                    }
                }
            } catch (RuntimeException | LinkageError cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            if (!CoreAPI.isAvailable()) {
                LOGGER.warn("sf-core became unavailable during sf-elytra startup; remaining in standby", failure);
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
            return;
        }
        CoreAPI.unregisterTickListener(tickListener);
        for (var command : commands) {
            CoreAPI.unregisterCommand(command.getName());
        }

        for (var context : CoreAPI.botContextManager().allContexts()) {
            if (!context.enqueueTask(ElytraPlugin::shutdownStateOnTick)) {
                LOGGER.debug("Bot {} is closing; its ElytraState will be disposed with the context", context.getBotName());
            }
        }
        LOGGER.info("sf-elytra disabled; queued Bot-thread flight and inventory restoration");
    }

    private static void shutdownStateOnTick(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        var state = context.getAttachmentOrNull(ElytraState.class);
        if (state == null) {
            return;
        }
        final boolean fullyRestored;
        try {
            var bot = context.connection();
            var minecraft = bot.minecraft();
            LocalPlayer player = minecraft == null ? null : minecraft.player;
            fullyRestored = ElytraController.shutdown(context, state, player);
        } catch (IllegalStateException closing) {
            return;
        }
        if (fullyRestored) {
            context.removeAttachment(ElytraState.class);
        } else if (!context.enqueueTask(ElytraPlugin::shutdownStateOnTick)) {
            LOGGER.debug("Bot {} closed while Elytra restoration was pending", context.getBotName());
        }
    }

    private void onBotTick(BotContext context) {
        if (!active || !CoreAPI.isEnabled() || context.isClosed()) {
            return;
        }

        final BotConnection bot;
        try {
            bot = context.connection();
        } catch (IllegalStateException closedDuringTick) {
            return;
        }
        if (bot.isDisconnecting()) {
            return;
        }

        var minecraft = bot.minecraft();
        var player = minecraft == null ? null : minecraft.player;
        if (player == null || player.isRemoved() || !(player.level() instanceof ClientLevel)) {
            return;
        }

        final ElytraState state;
        try {
            state = ElytraAPI.getState(context);
        } catch (IllegalStateException contextClosedDuringTick) {
            return;
        }
        ElytraController.tick(context, state, player);
    }
}
