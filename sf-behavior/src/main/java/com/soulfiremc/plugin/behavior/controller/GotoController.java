package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotConnection;
import net.minecraft.client.player.LocalPlayer;

/** Direct-line coordinate navigation; a full navigation/pathfinding system is intentionally separate. */
public final class GotoController {
    private static final double ARRIVAL_DISTANCE_SQUARED = 0.25D;

    private GotoController() {
    }

    public static void tick(BotConnection bot, BehaviorState state, LocalPlayer player) {
        var x = state.gotoX();
        var y = state.gotoY();
        var z = state.gotoZ();
        var distanceSquared = player.distanceToSqr(x, y, z);
        if (distanceSquared <= ARRIVAL_DISTANCE_SQUARED) {
            state.stopBehavior();
            return;
        }

        MovementHelper.moveToward(
            bot, player, x, y, z,
            distanceSquared > 100.0D,
            state.rotationScratch());
    }
}
