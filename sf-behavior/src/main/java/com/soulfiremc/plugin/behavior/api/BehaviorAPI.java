package com.soulfiremc.plugin.behavior.api;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.state.EngineeringState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.Objects;
import java.util.function.Consumer;

/** Public static control facade for sf-behavior integrations. */
public final class BehaviorAPI {
    private BehaviorAPI() {
    }

    public static void startFollow(BotConnection bot, String playerName) {
        startFollow(bot, playerName, 2.5D);
    }

    public static void startFollow(BotConnection bot, String playerName, double stopDistance) {
        if (!Double.isFinite(stopDistance) || stopDistance < 0.5D || stopDistance > 64.0D) {
            throw new IllegalArgumentException("stopDistance must be finite and between 0.5 and 64 blocks");
        }
        var checkedPlayerName = requirePlayerName(playerName);
        enqueueChange(bot, state -> state.startFollow(checkedPlayerName, stopDistance));
    }

    public static void startGoto(BotConnection bot, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("goto coordinates must be finite");
        }
        enqueueChange(bot, state -> state.startGoto(x, y, z));
    }

    public static void startAttack(BotConnection bot, String playerName) {
        var checkedPlayerName = requirePlayerName(playerName);
        enqueueChange(bot, state -> state.startAttack(checkedPlayerName));
    }

    public static void startGuard(BotConnection bot, String playerName) {
        startGuard(bot, playerName, 6.0D);
    }

    public static void startGuard(BotConnection bot, String playerName, double radius) {
        if (!Double.isFinite(radius) || radius < 1.0D || radius > 64.0D) {
            throw new IllegalArgumentException("guard radius must be finite and between 1 and 64 blocks");
        }
        var checkedPlayerName = requirePlayerName(playerName);
        enqueueChange(bot, state -> state.startGuard(checkedPlayerName, radius));
    }

    public static void stopBehavior(BotConnection bot) {
        enqueueChange(bot, BehaviorState::stopBehavior);
    }

    /** Enables or disables smooth camera easing for this Bot. */
    public static boolean setSmoothCameraEnabled(BotConnection bot, boolean enabled) {
        return enqueueChange(bot, state -> state.setSmoothCameraEnabled(enabled));
    }

    /** Enables or disables safe, forward-only gap bridging for this Bot. */
    public static boolean setBridgeEnabled(BotConnection bot, boolean enabled) {
        return enqueueChange(bot, state -> state.setBridgeEnabled(enabled));
    }

    /** Enables or disables bounded two-to-three-block step scaffolding for this Bot. */
    public static boolean setScaffoldEnabled(BotConnection bot, boolean enabled) {
        return enqueueChange(bot, state -> state.setScaffoldEnabled(enabled));
    }

    /** Starts a bounded, one-shot natural-block corridor clear using the default three-block range. */
    public static boolean startClear(BotConnection bot) {
        return startClear(bot, EngineeringState.DEFAULT_CLEAR_DISTANCE);
    }

    /** Starts a bounded, one-shot natural-block corridor clear for this Bot. */
    public static boolean startClear(BotConnection bot, int distance) {
        if (distance < 1 || distance > EngineeringState.MAX_CLEAR_DISTANCE) {
            throw new IllegalArgumentException("clear distance must be between 1 and "
                + EngineeringState.MAX_CLEAR_DISTANCE);
        }
        return enqueueChange(bot, state -> state.startClear(distance));
    }

    /** Requests cancellation of an active corridor clear. */
    public static boolean stopClear(BotConnection bot) {
        return enqueueChange(bot, BehaviorState::stopClear);
    }

    /**
     * Returns this Bot's attached state, creating its default configuration on first access.
     * Use for observation only off the Bot tick thread; enqueue mutations with
     * {@link #enqueueChange(BotConnection, Consumer)}.
     */
    public static BehaviorState getState(BotConnection bot) {
        return stateFor(bot);
    }

    /** Returns the state associated with a context, attaching it if it has not been created yet. */
    public static BehaviorState getState(BotContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed()) {
            throw new IllegalStateException("Cannot access BehaviorState for a closed BotContext");
        }
        synchronized (context) {
            var state = context.getAttachmentOrNull(BehaviorState.class);
            if (state == null || state.isDisposed()) {
                state = new BehaviorState();
                context.setAttachment(BehaviorState.class, state);
            }
            return state;
        }
    }

    private static String requirePlayerName(String playerName) {
        Objects.requireNonNull(playerName, "playerName must not be null");
        var checkedName = playerName.strip();
        if (checkedName.isEmpty()) {
            throw new IllegalArgumentException("playerName must not be blank");
        }
        return checkedName;
    }

    /** Enqueues a custom state mutation for the beginning of this Bot's next Tick. */
    public static boolean enqueueChange(BotConnection bot, Consumer<BehaviorState> change) {
        Objects.requireNonNull(bot, "bot must not be null");
        Objects.requireNonNull(change, "change must not be null");
        return enqueueChange(CoreAPI.getBotContext(bot), change);
    }

    /** Enqueues a custom state mutation for the beginning of this Bot's next Tick. */
    public static boolean enqueueChange(BotContext context, Consumer<BehaviorState> change) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(change, "change must not be null");
        return context.enqueueTask(tickContext -> change.accept(getState(tickContext)));
    }

    private static BehaviorState stateFor(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return getState(CoreAPI.getBotContext(bot));
    }
}
