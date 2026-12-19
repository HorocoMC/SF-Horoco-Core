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
        return "Configure tactics: #bconfig <crit|totem|eat|portal> <on|off>, or set lowhp/return health thresholds.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 2) {
            reply(context, "Usage: #bconfig <crit|totem|eat|portal> <on|off> | <lowhp|return> <health>");
            return;
        }
        var setting = args.get(0).toLowerCase(Locale.ROOT);
        BehaviorState state = state(context);
        if (setting.equals("return") || setting.equals("lowhp")) {
            configureHealthThreshold(context, state, setting, args.get(1));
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
        switch (setting) {
            case "crit" -> state.setAutoCriticals(enabled);
            case "totem" -> state.setAutoTotem(enabled);
            case "eat" -> state.setAutoEat(enabled);
            case "portal" -> state.setPortalTravelEnabled(enabled);
            default -> {
                reply(context, "Setting must be crit, totem, eat, portal, lowhp, or return.");
                return;
            }
        }
        reply(context, "Behavior setting " + setting + " set to " + (enabled ? "on" : "off") + ".");
    }

    private static void configureHealthThreshold(
        BotContext context,
        BehaviorState state,
        String setting,
        String rawValue
    ) {
        final float health;
        try {
            health = Float.parseFloat(rawValue);
        } catch (NumberFormatException invalidNumber) {
            reply(context, "Health threshold must be a finite number.");
            return;
        }
        if (!Float.isFinite(health)) {
            reply(context, "Health threshold must be a finite number.");
            return;
        }
        try {
            if (setting.equals("return")) {
                state.setShieldReturnHealthThreshold(health);
            } else {
                state.setLowHpTotemThreshold(health);
            }
        } catch (IllegalArgumentException invalidThreshold) {
            reply(context, "Thresholds must satisfy 1 <= lowhp <= 40 and lowhp + 4 <= return <= 100.");
            return;
        }
        reply(context, setting + " threshold set to " + health + " health.");
    }
}
