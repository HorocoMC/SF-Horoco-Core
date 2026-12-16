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

    public ElytraPlugin() {
        super(new PluginInfo(
            "sf-elytra",
            "1.0.0",
            "Independent per-Bot Elytra flight navigation, firework boosting, and fall rescue.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        if (!CoreAPI.isEnabled()) {
            throw new IllegalStateException("sf-core must be enabled before sf-elytra");
        }

        var registeredCommands = 0;
        try {
            for (var command : commands) {
                CoreAPI.registerCommand(command);
                registeredCommands++;
            }
            CoreAPI.registerTickListener(tickListener);
            LOGGER.info("sf-elytra enabled with {} commands", registeredCommands);
        } catch (RuntimeException | Error failure) {
            for (var index = 0; index < registeredCommands; index++) {
                CoreAPI.unregisterCommand(commands[index].getName());
            }
            throw failure;
        }
    }

    @Override
    public void onDisable() {
        if (!CoreAPI.isEnabled()) {
            return;
        }
        CoreAPI.unregisterTickListener(tickListener);
        for (var command : commands) {
            CoreAPI.unregisterCommand(command.getName());
        }

        var contexts = CoreAPI.botContextManager().allContexts();
        for (var context : contexts) {
            ElytraState state = context.getAttachmentOrNull(ElytraState.class);
            if (state == null) {
                continue;
            }
            try {
                var bot = context.connection();
                var minecraft = bot.minecraft();
                LocalPlayer player = minecraft == null ? null : minecraft.player;
                var fullyRestored = ElytraController.shutdown(context, state, player);
                if (fullyRestored && !state.rescueActive()) {
                    context.removeAttachment(ElytraState.class);
                } else {
                    LOGGER.info("Keeping pending Elytra restoration state for Bot {}", context.getBotName());
                }
            } catch (IllegalStateException closing) {
                // BotContext shutdown clears the state attachment after the connection is detached.
            }
        }
        LOGGER.info("sf-elytra disabled");
    }

    private void onBotTick(BotContext context) {
        if (!CoreAPI.isEnabled() || context.isClosed()) {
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
