package com.soulfiremc.plugin.elytra.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class FlyStopCommand extends ElytraCommand {
    @Override
    public String getName() {
        return "flystop";
    }

    @Override
    public String getDescription() {
        return "Stop Elytra navigation and restore chest equipment after landing: #flystop.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (!args.isEmpty()) {
            reply(context, "Usage: #flystop");
            return;
        }
        state(context).requestStop();
        reply(context, "Elytra navigation stopped; chest equipment will be restored when grounded.");
    }
}
