package com.soulfiremc.plugin.behavior.api;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.Objects;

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
        stateFor(bot).startFollow(playerName, stopDistance);
    }

    public static void startGoto(BotConnection bot, double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("goto coordinates must be finite");
        }
        stateFor(bot).startGoto(x, y, z);
    }

    public static void startAttack(BotConnection bot, String playerName) {
        stateFor(bot).startAttack(playerName);
    }

    public static void startGuard(BotConnection bot, String playerName) {
        startGuard(bot, playerName, 6.0D);
    }

    public static void startGuard(BotConnection bot, String playerName, double radius) {
        if (!Double.isFinite(radius) || radius < 1.0D || radius > 64.0D) {
            throw new IllegalArgumentException("guard radius must be finite and between 1 and 64 blocks");
        }
        stateFor(bot).startGuard(playerName, radius);
    }

    public static void stopBehavior(BotConnection bot) {
        stateFor(bot).stopBehavior();
    }

    /** Returns this Bot's attached state, creating its default configuration on first access. */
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

    private static BehaviorState stateFor(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return getState(CoreAPI.getBotContext(bot));
    }
}
