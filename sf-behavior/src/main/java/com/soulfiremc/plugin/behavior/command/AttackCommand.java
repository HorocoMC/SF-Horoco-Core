package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class AttackCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "attack";
    }

    @Override
    public String getDescription() {
        return "Attack a non-friendly player: #attack <player>.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #attack <player>");
            return;
        }
        var targetName = args.get(0);
        if (targetName.equalsIgnoreCase(context.getBotName())
            || CoreAPI.botContextManager().isBotNameOnline(targetName)) {
            reply(context, "Refusing to attack a managed SoulFire Bot: " + targetName + ".");
            return;
        }
        state(context).startAttack(targetName);
        reply(context, "Engaging " + targetName + ".");
    }
}
