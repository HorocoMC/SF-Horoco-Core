package com.soulfiremc.plugin.elytra.api;

import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.Objects;

/** Public per-Bot controls for the independent sf-elytra plugin. */
public final class ElytraAPI {
    private ElytraAPI() {
    }

    public static ElytraState getState(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return getState(CoreAPI.getBotContext(bot));
    }

    /** Returns this Bot's flight state, creating its default configuration on first access. */
    public static ElytraState getState(BotContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed()) {
            throw new IllegalStateException("Cannot access ElytraState for a closed BotContext");
        }
        synchronized (context) {
            var state = context.getAttachmentOrNull(ElytraState.class);
            if (state == null || state.isDisposed()) {
                state = new ElytraState();
                context.setAttachment(ElytraState.class, state);
            }
            return state;
        }
    }
}
