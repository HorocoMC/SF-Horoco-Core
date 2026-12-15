package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class GotoCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "goto";
    }

    @Override
    public String getDescription() {
        return "Move to coordinates: #goto <x> <y> <z>.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 3) {
            reply(context, "Usage: #goto <x> <y> <z>");
            return;
        }
        final double x;
        final double y;
        final double z;
        try {
            x = Double.parseDouble(args.get(0));
            y = Double.parseDouble(args.get(1));
            z = Double.parseDouble(args.get(2));
        } catch (NumberFormatException invalidNumber) {
            reply(context, "Coordinates must be finite numbers.");
            return;
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
            || Math.abs(x) > 30_000_000.0D || Math.abs(z) > 30_000_000.0D) {
            reply(context, "Coordinates are outside the supported world bounds.");
            return;
        }
        state(context).startGoto(x, y, z);
        reply(context, "Moving to " + x + " " + y + " " + z + ".");
    }
}
