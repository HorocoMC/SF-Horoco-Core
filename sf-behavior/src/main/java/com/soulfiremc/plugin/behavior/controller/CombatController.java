package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.server.bot.BotAttackSupport;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Cooldown-aware melee controller with friendly-Bot protection and optional falling criticals. */
public final class CombatController {
    private static final double ATTACK_REACH_SQUARED = 3.5D * 3.5D;
    private static final double SPRINT_DISTANCE_SQUARED = 100.0D;
    private static final double MAX_AIM_ERROR_SQUARED = 10.0D * 10.0D;
    private static final int MAX_TARGET_LOST_TICKS = 200;

    private CombatController() {
    }

    public static void tickPlayerTarget(BotContext context, BehaviorState state, LocalPlayer player) {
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
        if (isFriendlyBot(player, target)) {
            state.stopBehavior();
            return;
        }
        state.resetTargetLostTicks();
        engage(bot, state, player, target);
    }

    /** Used by GuardController after it has selected a hostile entity in the guard radius. */
    public static void engageThreat(BotContext context, BehaviorState state, LocalPlayer player, LivingEntity target) {
        if (target == null || target == player || target.isRemoved() || !target.isAlive()
            || target.level() != player.level()) {
            return;
        }
        if (target instanceof Player other && isFriendlyBot(player, other)) {
            return;
        }
        engage(context.connection(), state, player, target);
    }

    /** True for this Bot itself or another active Bot managed by sf-core. */
    public static boolean isFriendlyBot(LocalPlayer self, Player candidate) {
        if (candidate == self) {
            return true;
        }
        var candidateName = candidate.getGameProfile().name();
        return candidateName != null
            && CoreAPI.botContextManager().isBotNameOnline(candidateName);
    }

    private static void engage(BotConnection bot, BehaviorState state, LocalPlayer player, LivingEntity target) {
        var distanceSquared = player.distanceToSqr(target);
        var aimErrorSquared = MovementHelper.faceToward(
            player, target.getX(), target.getEyeY(), target.getZ(), state.rotationScratch());

        if (distanceSquared > ATTACK_REACH_SQUARED) {
            MovementHelper.moveForward(bot, player, distanceSquared > SPRINT_DISTANCE_SQUARED, player.horizontalCollision);
            return;
        }

        // Food use owns the main hand: keep positioning, but never issue a sword attack this tick.
        if (state.isEatingNow()) {
            MovementHelper.clearInput(bot, player);
            return;
        }

        var minecraft = bot.minecraft();
        if (minecraft == null || minecraft.gameMode == null
            || player.getAttackStrengthScale(0.0F) < 0.95F) {
            MovementHelper.clearInput(bot, player);
            return;
        }

        if (state.autoCriticals()) {
            if (player.onGround()) {
                if (distanceSquared <= 16.0D) {
                    MovementHelper.setInput(bot, player, false, false, false, false, true, false, false);
                } else {
                    MovementHelper.clearInput(bot, player);
                }
                return;
            }
            if (player.fallDistance <= 0.0F) {
                MovementHelper.clearInput(bot, player);
                return;
            }
        }

        if (aimErrorSquared >= MAX_AIM_ERROR_SQUARED || (state.autoCriticals() && player.onGround())) {
            MovementHelper.clearInput(bot, player);
            return;
        }

        BotAttackSupport.tryAttack(bot, target, player.isSprinting());
        MovementHelper.clearInput(bot, player);
    }
}
