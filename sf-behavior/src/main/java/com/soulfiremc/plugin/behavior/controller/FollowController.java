package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;

/** Zero-stream follow controller with bounded target-loss recovery. */
public final class FollowController {
    private static final int MAX_TARGET_LOST_TICKS = 200;

    private FollowController() {
    }

    public static void tick(BotContext context, BehaviorState state, LocalPlayer player) {
        var bot = context.connection();
        var targetName = state.targetName();
        Player target = EntityFinder.findOnlinePlayerOrNull(player, targetName);
        if (target == null || target == player) {
            MovementHelper.clearInput(bot, player);
            if (state.incrementTargetLostTicks() >= MAX_TARGET_LOST_TICKS) {
                state.stopBehavior();
            }
            return;
        }

        state.resetTargetLostTicks();
        var distanceSquared = player.distanceToSqr(target);
        var stopDistance = state.followStopDistance();
        MovementHelper.faceToward(
            player, target.getX(), target.getEyeY(), target.getZ(), state.rotationScratch());

        if (distanceSquared <= stopDistance * stopDistance) {
            MovementHelper.clearInput(bot, player);
            return;
        }

        var sprintDistance = stopDistance + 8.0D;
        var sprint = distanceSquared > sprintDistance * sprintDistance;
        MovementHelper.moveForward(bot, player, sprint, player.horizontalCollision);
    }
}
