package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.BotContext;
import net.minecraft.client.player.LocalPlayer;

/** Direct-line coordinate navigation; a full navigation/pathfinding system is intentionally separate. */
public final class GotoController {
    private static final double ARRIVAL_DISTANCE_SQUARED = 0.25D;

    private GotoController() {
    }

    public static void tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (player == null) {
            return;
        }
        var x = state.gotoX();
        var y = state.gotoY();
        var z = state.gotoZ();
        var distanceSquared = player.distanceToSqr(x, y, z);
        if (distanceSquared <= ARRIVAL_DISTANCE_SQUARED) {
            state.stopBehavior();
            return;
        }

        MovementHelper.moveToward(
            context, state, player, x, y, z,
            distanceSquared > 100.0D,
            state.rotationScratch());
    }
}
