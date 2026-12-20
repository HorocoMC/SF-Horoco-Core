package com.soulfiremc.plugin.extension;

import com.soulfiremc.plugin.extension.api.ExtensionAPI;
import com.soulfiremc.plugin.extension.combat.PveAuraController;
import com.soulfiremc.plugin.extension.command.ExtensionCommand;
import com.soulfiremc.plugin.extension.equipment.AutoArmorController;
import com.soulfiremc.plugin.extension.equipment.AutoWeaponController;
import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.event.EventBus;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers the sf-extension command set and drives per-Bot PvE assist controllers from sf-core ticks. */
public final class ExtensionPlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(ExtensionPlugin.class);

    private final ISubCommand[] commands = {
        new ExtensionCommand()
    };
    private final EventBus.BotTickCallback tickListener = this::onBotTick;
    private volatile boolean active;

    public ExtensionPlugin() {
        super(new PluginInfo(
            "sf-extension",
            "1.2.1",
            "Per-Bot PvP/PvE assist: target selection with automatic Bot whitelisting, auto armor, and auto weapon.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        active = false;
        if (!CoreAPI.isAvailable()) {
            LOGGER.warn("sf-core API is unavailable; sf-extension is standing by without registering commands or Tick listeners");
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
            LOGGER.info("sf-extension enabled with {} commands", registeredCommands);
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
                LOGGER.warn("sf-core became unavailable during sf-extension startup; remaining in standby", failure);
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
            if (!context.enqueueTask(ExtensionPlugin::shutdownStateOnTick)) {
                LOGGER.debug("Bot {} is closing; its ExtensionState will be disposed with the context", context.getBotName());
            }
        }
        LOGGER.info("sf-extension disabled; queued Bot-thread resource release");
    }

    private static void shutdownStateOnTick(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        var state = context.getAttachmentOrNull(ExtensionState.class);
        if (state == null) {
            return;
        }
        PveAuraController.stop(context, state);
        context.removeAttachment(ExtensionState.class);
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

        final ExtensionState state;
        try {
            state = ExtensionAPI.getState(context);
        } catch (IllegalStateException contextClosedDuringTick) {
            return;
        }
        if (state.isDisposed()) {
            return;
        }

        state.tickCooldowns();
        AutoWeaponController.tick(context, state, player);
        AutoArmorController.tick(context, state, player);
        PveAuraController.tick(context, state, player);
    }
}