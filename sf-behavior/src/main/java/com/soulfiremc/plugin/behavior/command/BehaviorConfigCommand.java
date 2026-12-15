package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Locale;

public final class BehaviorConfigCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "bconfig";
    }

    @Override
    public String getDescription() {
        return "Configure per-Bot tactics: #bconfig <crit|totem|eat> <on|off>.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 2) {
            reply(context, "Usage: #bconfig <crit|totem|eat> <on|off>");
            return;
        }
        var enabled = switch (args.get(1).toLowerCase(Locale.ROOT)) {
            case "on" -> Boolean.TRUE;
            case "off" -> Boolean.FALSE;
            default -> null;
        };
        if (enabled == null) {
            reply(context, "Value must be on or off.");
            return;
        }

        BehaviorState state = state(context);
        switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "crit" -> state.setAutoCriticals(enabled);
            case "totem" -> state.setAutoTotem(enabled);
            case "eat" -> state.setAutoEat(enabled);
            default -> {
                reply(context, "Setting must be crit, totem, or eat.");
                return;
            }
        }
        reply(context, "Behavior setting " + args.get(0).toLowerCase(Locale.ROOT)
            + " set to " + (enabled ? "on" : "off") + ".");
    }
}
