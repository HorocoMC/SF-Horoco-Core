package com.soulfiremc.plugin.elytra.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class FlyToCommand extends ElytraCommand {
    @Override
    public String getName() {
        return "flyto";
    }

    @Override
    public String getDescription() {
        return "Glide to coordinates: #flyto <x> <y> <z>.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (args.size() != 3) {
            reply(context, "Usage: #flyto <x> <y> <z>");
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
        if (!inRange(x, -30_000_000.0D, 30_000_000.0D)
            || !inRange(z, -30_000_000.0D, 30_000_000.0D)
            || !inRange(y, -2_048.0D, 30_000.0D)) {
            reply(context, "Coordinates are outside the supported world bounds.");
            return;
        }
        state(context).startFlyTo(x, y, z);
        reply(context, "Elytra navigation started toward " + x + " " + y + " " + z + ".");
    }
}
