package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class StopCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "stop";
    }

    @Override
    public String getDescription() {
        return "Stop the active behavior and neutralize movement input.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (!args.isEmpty()) {
            reply(context, "Usage: #stop");
            return;
        }
        state(context).stopBehavior();
        reply(context, "Behavior stopped.");
    }
}
