package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class FollowCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "follow";
    }

    @Override
    public String getDescription() {
        return "Follow a player: #follow <player> [stop-distance].";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() < 1 || args.size() > 2) {
            reply(context, "Usage: #follow <player> [stop-distance]");
            return;
        }
        var stopDistance = 2.5D;
        if (args.size() == 2) {
            try {
                stopDistance = Double.parseDouble(args.get(1));
            } catch (NumberFormatException invalidNumber) {
                reply(context, "Stop distance must be a number between 0.5 and 64.");
                return;
            }
        }
        if (!isFiniteInRange(stopDistance, 0.5D, 64.0D)) {
            reply(context, "Stop distance must be between 0.5 and 64 blocks.");
            return;
        }
        state(context).startFollow(args.get(0), stopDistance);
        reply(context, "Following " + args.get(0) + " (stop distance " + stopDistance + " blocks).");
    }
}
