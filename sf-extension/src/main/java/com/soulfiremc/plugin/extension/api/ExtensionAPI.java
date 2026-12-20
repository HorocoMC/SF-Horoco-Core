package com.soulfiremc.plugin.extension.api;

import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.Objects;
import java.util.function.Consumer;

/** Public per-Bot controls for the sf-extension PvE assist plugin. */
public final class ExtensionAPI {
    private ExtensionAPI() {
    }

    public static ExtensionState getState(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return getState(CoreAPI.getBotContext(bot));
    }

    /**
     * Returns this Bot's assist state, creating its defaults on first access. Use for observation
     * only off the Bot tick thread; enqueue mutations with {@link #enqueueChange}.
     */
    public static ExtensionState getState(BotContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed()) {
            throw new IllegalStateException("Cannot access ExtensionState for a closed BotContext");
        }
        synchronized (context) {
            var state = context.getAttachmentOrNull(ExtensionState.class);
            if (state == null || state.isDisposed()) {
                state = new ExtensionState();
                context.setAttachment(ExtensionState.class, state);
            }
            return state;
        }
    }

    /** Enqueues a state mutation for the beginning of this Bot's next Tick. */
    public static boolean enqueueChange(BotConnection bot, Consumer<ExtensionState> change) {
        Objects.requireNonNull(bot, "bot must not be null");
        Objects.requireNonNull(change, "change must not be null");
        return enqueueChange(CoreAPI.getBotContext(bot), change);
    }

    /** Enqueues a state mutation for the beginning of this Bot's next Tick. */
    public static boolean enqueueChange(BotContext context, Consumer<ExtensionState> change) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(change, "change must not be null");
        return context.enqueueTask(tickContext -> change.accept(getState(tickContext)));
    }
}