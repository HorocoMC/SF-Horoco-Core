package com.soulfiremc.sfcore.api;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.CoreRuntime;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import com.soulfiremc.sfcore.api.event.EventBus;

import java.util.Objects;
import java.util.Optional;

/** Public facade for sf-core's context, command, and Tick-listener APIs. */
public final class CoreAPI {
    private CoreAPI() {
    }

    /**
     * May be queried while plugins are loading. Returns the atomic API-availability state, which
     * becomes true only after the shared infrastructure has finished initializing during
     * {@code onLoad}, before any plugin {@code onEnable} hook runs.
     */
    public static boolean isAvailable() {
        return CoreRuntime.isInitialized();
    }

    /** Backward-compatible lifecycle name for {@link #isAvailable()}. */
    public static boolean isInitialized() {
        return isAvailable();
    }

    /** Backward-compatible alias for API availability, which is established during onLoad. */
    public static boolean isEnabled() {
        return isAvailable();
    }

    public static BotContext getBotContext(BotConnection bot) {
        requireEnabled();
        return BotContextManager.getInstance().getOrCreate(
            Objects.requireNonNull(bot, "bot must not be null"));
    }

    public static Optional<BotContext> removeBotContext(BotConnection bot) {
        requireEnabled();
        return BotContextManager.getInstance().remove(
            Objects.requireNonNull(bot, "bot must not be null"));
    }

    public static Optional<BotContext> findBotContext(BotConnection bot) {
        requireEnabled();
        return BotContextManager.getInstance().get(
            Objects.requireNonNull(bot, "bot must not be null"));
    }

    public static void registerCommand(ISubCommand command) {
        requireEnabled();
        CommandManager.getInstance().registerCommand(command);
    }

    public static Optional<ISubCommand> unregisterCommand(String name) {
        requireEnabled();
        return CommandManager.getInstance().unregisterCommand(name);
    }

    /** Handles a chat-originated message; commands reject this source unless explicitly authorized. */
    public static boolean handleInput(BotConnection bot, String rawMessage) {
        return handleInput(bot, rawMessage, CommandSource.IN_GAME_CHAT);
    }

    /** Handles a message with an explicit origin for source-aware command authorization. */
    public static boolean handleInput(BotConnection bot, String rawMessage, CommandSource source) {
        requireEnabled();
        return CommandManager.getInstance().handleInput(bot, rawMessage,
            Objects.requireNonNull(source, "source must not be null"));
    }

    public static void registerTickListener(EventBus.BotTickCallback callback) {
        requireEnabled();
        EventBus.getInstance().registerTickListener(callback);
    }

    public static boolean unregisterTickListener(EventBus.BotTickCallback callback) {
        requireEnabled();
        return EventBus.getInstance().unregisterTickListener(callback);
    }

    public static CommandManager commandManager() {
        requireEnabled();
        return CommandManager.getInstance();
    }

    public static EventBus eventBus() {
        requireEnabled();
        return EventBus.getInstance();
    }

    public static BotContextManager botContextManager() {
        requireEnabled();
        return BotContextManager.getInstance();
    }

    private static void requireEnabled() {
        if (!isAvailable()) {
            throw new IllegalStateException("sf-core API is not initialized; wait for the plugin onLoad lifecycle");
        }
    }
}
