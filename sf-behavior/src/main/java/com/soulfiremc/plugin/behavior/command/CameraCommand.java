package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Locale;

/** #camera smooth <on|off> */
public final class CameraCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "camera";
    }

    @Override
    public String getDescription() {
        return "Configure camera smoothing: #camera smooth <on|off>.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 2 || !args.get(0).equalsIgnoreCase("smooth")) {
            reply(context, "Usage: #camera smooth <on|off>");
            return;
        }
        var enabled = parseOnOff(args.get(1));
        if (enabled == null) {
            reply(context, "Value must be on or off.");
            return;
        }
        state(context).setSmoothCameraEnabled(enabled);
        reply(context, "Smooth camera " + (enabled ? "enabled" : "disabled") + ".");
    }

    private static Boolean parseOnOff(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "on" -> Boolean.TRUE;
            case "off" -> Boolean.FALSE;
            default -> null;
        };
    }
}
