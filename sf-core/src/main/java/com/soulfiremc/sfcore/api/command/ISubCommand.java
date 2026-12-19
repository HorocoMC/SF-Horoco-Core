package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.sfcore.api.context.BotContext;

/**
 * Raw-string compatibility interface for sf-core chat subcommands.
 *
 * <p>Commands are registered through {@code CoreAPI.registerCommand(...)} and can respond to
 * {@code #name args...}. Implementations may instead implement {@link TypedSubCommand} to receive
 * a structured {@link CommandInvocation}. A command is denied for in-game chat by default; opt
 * into that untrusted source explicitly by overriding {@link #canExecute(CommandSource)}.</p>
 *
 * <p>The same command instance may be invoked concurrently by multiple bots. Implementations are
 * responsible for synchronizing shared mutable state.</p>
 */
public interface ISubCommand {
    /** @return command name without the prefix; whitespace is not permitted */
    String getName();

    /** @return short human-readable description */
    String getDescription();

    /**
     * Authorization hook evaluated before a BotContext is created or the command is executed.
     *
     * @param source invocation origin; null is always denied
     * @return true when this command accepts the source
     */
    default boolean canExecute(CommandSource source) {
        return source != null && source != CommandSource.IN_GAME_CHAT;
    }

    /**
     * Whether the terminal bridge should invoke this command only once for a selected Bot scope,
     * rather than once per visible Bot. Use this for instance/global operations whose handler still
     * requires a {@link BotContext} for its existing API and reply routing.
     */
    default boolean executeOnceForClientConsole() {
        return false;
    }

    /**
     * Execute this command. The array excludes the command name and is a fresh copy for each call.
     *
     * @param ctx context of the bot that received the command
     * @param args original argument tokens, excluding the command name
     */
    void execute(BotContext ctx, String[] args);
}
