package com.soulfiremc.plugin.behavior.command;

import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;

public final class StatusCommand extends BehaviorCommand {
    @Override
    public String getName() {
        return "status";
    }

    @Override
    public String getDescription() {
        return "Report behavior mode, survival toggles, health, and hunger.";
    }

    @Override
    protected void execute(BotContext context, List<String> args) {
        if (!args.isEmpty()) {
            reply(context, "Usage: #status");
            return;
        }
        var state = state(context);
        var minecraft = context.connection().minecraft();
        var player = minecraft == null ? null : minecraft.player;
        if (player == null) {
            reply(context, "Bot player is not ready.");
            return;
        }
        var target = state.targetName() == null ? "-" : state.targetName();
        reply(context, "mode=" + state.mode()
            + ", target=" + target
            + ", crit=" + onOff(state.autoCriticals())
            + ", totem=" + onOff(state.autoTotem())
            + ", totemLowHp=" + state.lowHpTotemThreshold()
            + ", shieldReturnHp=" + state.shieldReturnHealthThreshold()
            + ", eat=" + onOff(state.autoEat())
            + ", eating=" + onOff(state.isEatingNow())
            + ", shieldBlocking=" + onOff(state.isShieldBlocking())
            + ", health=" + player.getHealth()
            + ", food=" + player.getFoodData().getFoodLevel());
    }

    private static String onOff(boolean enabled) {
        return enabled ? "on" : "off";
    }
}
