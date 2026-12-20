package com.soulfiremc.plugin.behavior;

import com.soulfiremc.plugin.behavior.api.BehaviorAPI;
import com.soulfiremc.plugin.behavior.command.AttackCommand;
import com.soulfiremc.plugin.behavior.command.BehaviorConfigCommand;
import com.soulfiremc.plugin.behavior.command.BuildCommand;
import com.soulfiremc.plugin.behavior.command.CameraCommand;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.plugin.behavior.command.FollowCommand;
import com.soulfiremc.plugin.behavior.command.GotoCommand;
import com.soulfiremc.plugin.behavior.command.GuardCommand;
import com.soulfiremc.plugin.behavior.command.StatusCommand;
import com.soulfiremc.plugin.behavior.command.StopCommand;
import com.soulfiremc.plugin.behavior.controller.CombatController;
import com.soulfiremc.plugin.behavior.controller.FollowController;
import com.soulfiremc.plugin.behavior.controller.GotoController;
import com.soulfiremc.plugin.behavior.controller.GuardController;
import com.soulfiremc.plugin.behavior.controller.MovementHelper;
import com.soulfiremc.plugin.behavior.engineering.BridgingHelper;
import com.soulfiremc.plugin.behavior.engineering.ObstacleClearer;
import com.soulfiremc.plugin.behavior.engineering.PortalTravelManager;
import com.soulfiremc.plugin.behavior.state.BehaviorMode;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.survival.AutoEatController;
import com.soulfiremc.plugin.behavior.survival.AutoShieldController;
import com.soulfiremc.plugin.behavior.survival.OffhandManager;
import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.event.EventBus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Registers the behavior command set and drives the per-Bot controllers from sf-core ticks. */
public final class BehaviorPlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(BehaviorPlugin.class);

    private final ISubCommand[] commands = {
        new FollowCommand(),
        new GotoCommand(),
        new AttackCommand(),
        new GuardCommand(),
        new StopCommand(),
        new StatusCommand(),
        new BehaviorConfigCommand(),
        new CameraCommand(),
        new BuildCommand()
    };
    private final EventBus.BotTickCallback tickListener = this::onBotTick;
    private volatile boolean active;

    public BehaviorPlugin() {
        super(new PluginInfo(
            "sf-behavior",
            "1.2.2-Beta",
            "Per-Bot navigation, survival, smooth-camera, and safe PvE engineering controllers.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public void onEnable(ServerContext context) {
        active = false;
        if (!CoreAPI.isAvailable()) {
            LOGGER.warn("sf-core API is unavailable; sf-behavior is standing by without registering commands or Tick listeners");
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
            LOGGER.info("sf-behavior enabled with {} commands", registeredCommands);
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
                LOGGER.warn("sf-core became unavailable during sf-behavior startup; remaining in standby", failure);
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
            if (!context.enqueueTask(BehaviorPlugin::releaseStateOnTick)) {
                LOGGER.debug("Bot {} is closing; its BehaviorState will be disposed with the context", context.getBotName());
            }
        }
        LOGGER.info("sf-behavior disabled; queued Bot-thread state restoration");
    }

    /** Consumes a mode/feature-change request that may invalidate a pending bridge placement. */
    static boolean consumeBridgeCancellationRequest(BehaviorState state) {
        if (state == null) {
            return false;
        }
        var engineering = state.engineeringState();
        return engineering.consumeBridgeCancelRequest()
            || (!state.bridgeEnabled() && engineering.bridgePlacementPending());
    }

    /**
     * Runs obstacle clearing and the active navigation/combat mode only when bridge cancellation
     * did not claim this tick. The first condition short-circuits before either can move the Bot.
     */
    static boolean shouldRunMovementControllers(
        boolean bridgeMustHoldAtEdge,
        BotContext context,
        BehaviorState state,
        LocalPlayer player
    ) {
        return !bridgeMustHoldAtEdge && !ObstacleClearer.tick(context, state, player);
    }

    private static void releaseStateOnTick(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        var state = context.getAttachmentOrNull(BehaviorState.class);
        if (state == null) {
            return;
        }
        if (releaseControls(context, state)) {
            context.removeAttachment(BehaviorState.class);
        } else if (!context.enqueueTask(BehaviorPlugin::releaseStateOnTick)) {
            LOGGER.debug("Bot {} closed while BehaviorState restoration was pending", context.getBotName());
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

        final BehaviorState state;
        try {
            state = BehaviorAPI.getState(context);
        } catch (IllegalStateException contextClosedDuringTick) {
            return;
        }
        if (state.isDisposed()) {
            return;
        }

        if (state.consumeInputResetRequest()) {
            MovementHelper.clearInput(context, state);
        }
        var bridgeCancellationRequested = consumeBridgeCancellationRequest(state);
        var bridgeMustHoldAtEdge = bridgeCancellationRequested
            && BridgingHelper.cancelForTick(context, state, player);

        var offhandAction = OffhandManager.tick(context, state, player);
        if (!offhandAction) {
            AutoEatController.tick(context, state, player);
        }
        AutoShieldController.tick(context, state, player);

        var portalJourneyActive = state.portalPhase() != BehaviorState.PortalPhase.NONE
            || state.portalAbortExitTicks() > 0;
        var portalManagedMovement = state.mode() == BehaviorMode.FOLLOW
            && (!bridgeMustHoldAtEdge || portalJourneyActive)
            && PortalTravelManager.tickFollow(context, state, player);
        if (!portalManagedMovement && shouldRunMovementControllers(bridgeMustHoldAtEdge, context, state, player)) {
            switch (state.mode()) {
                case IDLE -> {
                    // Survival controllers continue to run while no movement/combat behavior is active.
                }
                case FOLLOW -> FollowController.tick(context, state, player);
                case GOTO -> GotoController.tick(context, state, player);
                case ATTACK -> CombatController.tickPlayerTarget(context, state, player);
                case GUARD -> GuardController.tick(context, state, player);
            }
        }

        // Also handle one-shot reset requests created by a controller that completed this tick.
        if (state.consumeInputResetRequest()) {
            MovementHelper.clearInput(context, state);
        }
    }

    private static boolean releaseControls(BotContext context, BehaviorState state) {
        if (context.isClosed()) {
            return false;
        }
        try {
            var bot = context.connection();
            var minecraft = bot.minecraft();
            LocalPlayer player = minecraft == null ? null : minecraft.player;
            BridgingHelper.cancel(context, state, player);
            ObstacleClearer.cancel(context, state, player);
            if (player != null) {
                AutoShieldController.stopBlocking(context, state, player);
                AutoEatController.stop(context, state, player);
                MovementHelper.clearInput(context, state);
            }
            state.stopBehavior();
            return !state.isEatingNow() && !state.isShieldBlocking();
        } catch (IllegalStateException ignored) {
            // The connection may already have been detached during plugin shutdown.
            return false;
        }
    }
}
