package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class GuardCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "guard";
    }

    @Override
    public String getDescription() {
        return "Guard a player: #guard <player> [radius].";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() < 1 || args.size() > 2) {
            reply(context, "Usage: #guard <player> [radius]");
            return;
        }
        var radius = 6.0D;
        if (args.size() == 2) {
            try {
                radius = Double.parseDouble(args.get(1));
            } catch (NumberFormatException invalidNumber) {
                reply(context, "Guard radius must be a number between 1 and 64.");
                return;
            }
        }
        if (!isFiniteInRange(radius, 1.0D, 64.0D)) {
            reply(context, "Guard radius must be between 1 and 64 blocks.");
            return;
        }
        state(context).startGuard(args.get(0), radius);
        reply(context, "Guarding " + args.get(0) + " within " + radius + " blocks.");
    }
}
