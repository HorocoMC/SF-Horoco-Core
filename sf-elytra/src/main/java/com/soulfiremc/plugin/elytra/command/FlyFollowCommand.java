package com.soulfiremc.plugin.elytra.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class FlyFollowCommand extends ElytraCommand {
    @Override
    public String getName() {
        return "flyfollow";
    }

    @Override
    public String getDescription() {
        return "Glide after a player: #flyfollow <player> [stop-distance].";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() < 1 || args.size() > 2) {
            reply(context, "Usage: #flyfollow <player> [stop-distance]");
            return;
        }
        var playerName = args.get(0).strip();
        if (playerName.isEmpty() || playerName.equalsIgnoreCase(context.getBotName())) {
            reply(context, "Choose another online player to follow.");
            return;
        }
        var stopDistance = 8.0D;
        if (args.size() == 2) {
            try {
                stopDistance = Double.parseDouble(args.get(1));
            } catch (NumberFormatException invalidNumber) {
                reply(context, "Stop distance must be a number between 2 and 64.");
                return;
            }
        }
        if (!inRange(stopDistance, 2.0D, 64.0D)) {
            reply(context, "Stop distance must be between 2 and 64 blocks.");
            return;
        }
        state(context).startFlyFollow(playerName, stopDistance);
        reply(context, "Elytra following " + playerName + " (stop distance " + stopDistance + " blocks).");
    }
}
