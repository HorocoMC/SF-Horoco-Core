package com.soulfiremc.plugin.elytra.command;

import com.soulfiremc.plugin.elytra.state.ElytraState;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Locale;

public final class ElytraConfigCommand extends ElytraCommand {
    @Override
    public String getName() {
        return "elytraconfig";
    }

    @Override
    public String getDescription() {
        return "Show or configure Elytra rockets, cooldown, durability, and emergency rescue.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        var state = state(context);
        if (args.isEmpty()) {
            show(context, state);
            return;
        }
        if (args.size() != 2 && args.size() != 3) {
            usage(context);
            return;
        }

        var setting = args.get(0).toLowerCase(Locale.ROOT);
        try {
            switch (setting) {
                case "rockets" -> setRockets(context, state, args);
                case "cooldown" -> setInteger(context, state, setting, args, 5, 200);
                case "durability" -> setInteger(context, state, setting, args, 1, 432);
                case "distance" -> setDistance(context, state, args);
                case "rescue" -> setRescue(context, state, args);
                default -> usage(context);
            }
        } catch (IllegalArgumentException invalidValue) {
            reply(context, invalidValue.getMessage());
        }
    }

    private static void setRockets(BotContext context, ElytraState state, List<String> args) {
        if (args.size() != 2) {
            usage(context);
            return;
        }
        var enabled = switch (args.get(1).toLowerCase(Locale.ROOT)) {
            case "on" -> Boolean.TRUE;
            case "off" -> Boolean.FALSE;
            default -> null;
        };
        if (enabled == null) {
            reply(context, "Use #elytraconfig rockets <on|off>.");
            return;
        }
        state.setAutoRockets(enabled);
        reply(context, "Automatic firework boosting " + (enabled ? "enabled" : "disabled") + ".");
    }

    private static void setInteger(BotContext context, ElytraState state, String setting, List<String> args,
                                   int minimum, int maximum) {
        if (args.size() != 2) {
            usage(context);
            return;
        }
        final int value;
        try {
            value = Integer.parseInt(args.get(1));
        } catch (NumberFormatException invalidNumber) {
            reply(context, setting + " must be an integer between " + minimum + " and " + maximum + ".");
            return;
        }
        if (value < minimum || value > maximum) {
            reply(context, setting + " must be between " + minimum + " and " + maximum + ".");
            return;
        }
        if (setting.equals("cooldown")) {
            state.setRocketCooldownTicks(value);
            reply(context, "Rocket cooldown set to " + value + " ticks.");
        } else {
            state.setMinimumElytraDurability(value);
            reply(context, "Minimum remaining Elytra durability set to " + value + ".");
        }
    }

    private static void setDistance(BotContext context, ElytraState state, List<String> args) {
        if (args.size() != 2) {
            usage(context);
            return;
        }
        final double distance;
        try {
            distance = Double.parseDouble(args.get(1));
        } catch (NumberFormatException invalidNumber) {
            reply(context, "Flight stop distance must be a number between 2 and 64.");
            return;
        }
        if (!inRange(distance, 2.0D, 64.0D)) {
            reply(context, "Flight stop distance must be between 2 and 64 blocks.");
            return;
        }
        state.setStopDistance(distance);
        reply(context, "Flight stop distance set to " + distance + " blocks.");
    }

    private static void setRescue(BotContext context, ElytraState state, List<String> args) {
        if (args.size() != 3) {
            reply(context, "Use #elytraconfig rescue <altitude 64..30000> <fall-distance 4..100>.");
            return;
        }
        final double altitude;
        final float fallDistance;
        try {
            altitude = Double.parseDouble(args.get(1));
            fallDistance = Float.parseFloat(args.get(2));
        } catch (NumberFormatException invalidNumber) {
            reply(context, "Rescue altitude and fall distance must be finite numbers.");
            return;
        }
        if (!Double.isFinite(altitude) || !Float.isFinite(fallDistance)) {
            reply(context, "Rescue altitude and fall distance must be finite numbers.");
            return;
        }
        state.setRescueSettings(altitude, fallDistance);
        reply(context, "High-altitude rescue set to Y=" + altitude + ", fall distance=" + fallDistance + ".");
    }

    private static void show(BotContext context, ElytraState state) {
        reply(context, "Elytra mode=" + state.mode()
            + ", rockets=" + (state.autoRockets() ? "on" : "off")
            + ", cooldown=" + state.rocketCooldownTicks() + "t"
            + ", remainingCooldown=" + state.rocketCooldownRemaining() + "t"
            + ", minimumDurability=" + state.minimumElytraDurability()
            + ", stopDistance=" + state.stopDistance()
            + ", rescueY=" + state.rescueAltitude()
            + ", rescueFall=" + state.rescueFallDistance() + ".");
    }

    private static void usage(BotContext context) {
        reply(context, "Usage: #elytraconfig [rockets <on|off>|cooldown <5..200>|durability <1..432>"
            + "|distance <2..64>|rescue <altitude> <fall-distance>]");
    }
}
