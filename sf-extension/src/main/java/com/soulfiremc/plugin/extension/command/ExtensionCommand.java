package com.soulfiremc.plugin.extension.command;

import com.soulfiremc.plugin.extension.api.ExtensionAPI;
import com.soulfiremc.plugin.extension.combat.PveAuraController;
import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Single terminal/chat entry point for the sf-extension assist controls. */
public final class ExtensionCommand implements TypedSubCommand {
    @Override
    public String getName() {
        return "extension";
    }

    @Override
    public String getDescription() {
        return "Assist: #extension <aura|pvp|armor|weapon|approach|range|whitelist|status|stop> [on|off|value]";
    }

    @Override
    public boolean canExecute(CommandSource source) {
        return source == CommandSource.IN_GAME_CHAT || source == CommandSource.CLIENT_CONSOLE;
    }

    @Override
    public void execute(BotContext context, CommandInvocation invocation) {
        var args = invocation.positionalArguments();
        final ExtensionState state;
        try {
            state = ExtensionAPI.getState(context);
        } catch (IllegalStateException closed) {
            return;
        }
        if (args.isEmpty() || equalsIgnoreCase(args.get(0), "status")) {
            replyStatus(context, state);
            return;
        }
        switch (args.get(0).toLowerCase(Locale.ROOT)) {
            case "aura" -> applySwitch(context, args, "aura", state.auraEnabled(), state::setAuraEnabled);
            case "pvp" -> applySwitch(context, args, "pvp", state.pvpEnabled(), state::setPvpEnabled);
            case "armor" -> applySwitch(context, args, "armor", state.autoArmorEnabled(), state::setAutoArmorEnabled);
            case "weapon" -> applySwitch(context, args, "weapon", state.autoWeaponEnabled(), state::setAutoWeaponEnabled);
            case "approach" -> applySwitch(context, args, "approach", state.approachEnabled(), state::setApproachEnabled);
            case "range" -> applyRange(context, state, args);
            case "whitelist" -> replyWhitelist(context);
            case "stop" -> stopAll(context, state);
            case "help" -> reply(context, getDescription());
            default -> reply(context, "Unknown option '" + args.get(0) + "'. " + getDescription());
        }
    }

    private static void applySwitch(
        BotContext context,
        List<String> args,
        String label,
        boolean current,
        Consumer<Boolean> setter
    ) {
        var requested = parseSwitch(args, 1, current);
        if (requested == null) {
            reply(context, "Usage: #extension " + label + " <on|off|toggle>");
            return;
        }
        setter.accept(requested);
        reply(context, label + " " + (requested ? "enabled" : "disabled") + ".");
    }

    private static void applyRange(BotContext context, ExtensionState state, List<String> args) {
        if (args.size() < 2) {
            reply(context, "Usage: #extension range <2.0-6.0> (current " + state.auraRange() + ")");
            return;
        }
        try {
            state.setAuraRange(Double.parseDouble(args.get(1)));
            reply(context, "Aura range set to " + state.auraRange() + " blocks.");
        } catch (NumberFormatException invalidNumber) {
            reply(context, "Range must be a number between "
                + ExtensionState.MIN_AURA_RANGE + " and " + ExtensionState.MAX_AURA_RANGE + ".");
        } catch (IllegalArgumentException rejected) {
            reply(context, rejected.getMessage());
        }
    }

    /** Reports the live automatic Bot whitelist used by player targeting. */
    private static void replyWhitelist(BotContext context) {
        var builder = new StringBuilder("auto-whitelisted Bots:");
        var count = 0;
        for (var managed : CoreAPI.botContextManager().allContexts()) {
            builder.append(' ').append(managed.getBotName());
            count++;
        }
        if (count == 0) {
            builder.append(" none");
        }
        reply(context, builder.toString());
    }

    private static void stopAll(BotContext context, ExtensionState state) {
        state.setAuraEnabled(false);
        state.setPvpEnabled(false);
        state.setAutoArmorEnabled(false);
        state.setAutoWeaponEnabled(false);
        PveAuraController.stop(context, state);
        reply(context, "Assist stopped; aura leases released.");
    }

    private static void replyStatus(BotContext context, ExtensionState state) {
        var target = state.targetEntityId() < 0 ? "none" : Integer.toString(state.targetEntityId());
        reply(context, "aura=" + onOff(state.auraEnabled())
            + " pvp=" + onOff(state.pvpEnabled())
            + " range=" + state.auraRange()
            + " approach=" + onOff(state.approachEnabled())
            + " target=" + target
            + " | armor=" + onOff(state.autoArmorEnabled())
            + " weapon=" + onOff(state.autoWeaponEnabled()));
    }

    /** Returns the requested switch value, the inverse for "toggle"/no argument, or null when invalid. */
    private static Boolean parseSwitch(List<String> args, int index, boolean current) {
        if (args.size() <= index) {
            return !current;
        }
        return switch (args.get(index).toLowerCase(Locale.ROOT)) {
            case "on", "true", "enable", "enabled" -> Boolean.TRUE;
            case "off", "false", "disable", "disabled" -> Boolean.FALSE;
            case "toggle" -> !current;
            default -> null;
        };
    }

    private static boolean equalsIgnoreCase(String value, String expected) {
        return value != null && value.equalsIgnoreCase(expected);
    }

    private static String onOff(boolean enabled) {
        return enabled ? "on" : "off";
    }

    private static void reply(BotContext context, String message) {
        if (context != null && !context.isClosed()) {
            context.sendCommandOutput(message);
        }
    }
}