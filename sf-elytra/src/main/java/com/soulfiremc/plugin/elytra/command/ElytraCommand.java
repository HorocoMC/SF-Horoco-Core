package com.soulfiremc.plugin.elytra.command;

import com.soulfiremc.plugin.elytra.api.ElytraAPI;
import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

/** Shared in-game authorization, parsing, state access, and reply behavior for Elytra commands. */
abstract class ElytraCommand implements TypedSubCommand {
    @Override
    public final boolean canExecute(CommandSource source) {
        return source == CommandSource.IN_GAME_CHAT || source == CommandSource.CLIENT_CONSOLE;
    }

    @Override
    public final void execute(BotContext context, CommandInvocation invocation) {
        execute(context, invocation.positionalArguments());
    }

    protected abstract void execute(BotContext context, List<String> args);

    protected static ElytraState state(BotContext context) {
        return ElytraAPI.getState(context);
    }

    protected static void reply(BotContext context, String message) {
        if (!context.isClosed()) {
            context.sendCommandOutput(message);
        }
    }

    protected static boolean inRange(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }
}
