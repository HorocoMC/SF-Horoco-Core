package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.plugin.behavior.api.BehaviorAPI;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

/** Shared chat authorization, parsing helpers, and Bot reply behavior for sf-behavior commands. */
abstract class BehaviorCommand implements TypedSubCommand {
    @Override
    public final boolean canExecute(CommandSource source) {
        return source == CommandSource.IN_GAME_CHAT || source == CommandSource.CLIENT_CONSOLE;
    }

    @Override
    public final void execute(BotContext context, CommandInvocation invocation) {
        execute(context, invocation.positionalArguments());
    }

    protected abstract void execute(BotContext context, List<String> args);

    protected static BehaviorState state(BotContext context) {
        return BehaviorAPI.getState(context);
    }

    protected static void reply(BotContext context, String message) {
        if (!context.isClosed()) {
            context.sendCommandOutput(message);
        }
    }

    protected static boolean isFiniteInRange(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }
}
