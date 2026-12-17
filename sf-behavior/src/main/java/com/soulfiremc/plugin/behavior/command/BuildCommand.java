package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.plugin.behavior.state.EngineeringState;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Locale;

/** #build bridge/scaffold <on|off> and the bounded, explicit #build clear [distance] operation. */
public final class BuildCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "build";
    }

    @Override
    public String getDescription() {
        return "Configure safe bridge/scaffold assists or clear a short natural-block corridor.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.isEmpty()) {
            reply(context, "Usage: #build bridge <on|off> | scaffold <on|off> | clear [1-4]");
            return;
        }
        var state = state(context);
        var operation = args.get(0).toLowerCase(Locale.ROOT);
        switch (operation) {
            case "bridge" -> {
                if (args.size() != 2) {
                    reply(context, "Usage: #build bridge <on|off>");
                    return;
                }
                var enabled = parseOnOff(args.get(1));
                if (enabled == null) {
                    reply(context, "Value must be on or off.");
                    return;
                }
                state.setBridgeEnabled(enabled);
                reply(context, "Safe bridge " + (enabled ? "enabled" : "disabled") + ".");
            }
            case "scaffold" -> {
                if (args.size() != 2) {
                    reply(context, "Usage: #build scaffold <on|off>");
                    return;
                }
                var enabled = parseOnOff(args.get(1));
                if (enabled == null) {
                    reply(context, "Value must be on or off.");
                    return;
                }
                state.setScaffoldEnabled(enabled);
                reply(context, "Safe scaffold " + (enabled ? "enabled" : "disabled") + ".");
            }
            case "clear" -> {
                if (args.size() > 2) {
                    reply(context, "Usage: #build clear [1-4]");
                    return;
                }
                var distance = EngineeringState.DEFAULT_CLEAR_DISTANCE;
                if (args.size() == 2) {
                    try {
                        distance = Integer.parseInt(args.get(1));
                    } catch (NumberFormatException invalidDistance) {
                        reply(context, "Clear distance must be an integer from 1 to 4.");
                        return;
                    }
                }
                if (distance < 1 || distance > EngineeringState.MAX_CLEAR_DISTANCE) {
                    reply(context, "Clear distance must be between 1 and 4 blocks.");
                    return;
                }
                state.startClear(distance);
                reply(context, "Safe corridor clear started (max " + distance + " blocks). Use #stop to cancel.");
            }
            default -> reply(context, "Usage: #build bridge <on|off> | scaffold <on|off> | clear [1-4]");
        }
    }

    private static Boolean parseOnOff(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "on" -> Boolean.TRUE;
            case "off" -> Boolean.FALSE;
            default -> null;
        };
    }
}
