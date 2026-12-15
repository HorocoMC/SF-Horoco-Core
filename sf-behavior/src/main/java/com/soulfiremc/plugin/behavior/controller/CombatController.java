package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.survival.AutoShieldController;
import com.soulfiremc.server.bot.BotAttackSupport;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/** Cooldown-aware melee controller with collision-box aim, friendly-Bot protection, and strafing. */
public final class CombatController {
    private static final double ATTACK_REACH_SQUARED = 3.5D * 3.5D;
    private static final double SPRINT_DISTANCE_SQUARED = 100.0D;
    private static final double MAX_AIM_ERROR_SQUARED = 10.0D * 10.0D;
    private static final int MAX_TARGET_LOST_TICKS = 200;
    private static final String OWNER_ID = "sf-behavior:combat";

    private CombatController() {
    }

    public static void tickPlayerTarget(BotContext context, BehaviorState state, LocalPlayer player) {
        var targetName = state.targetName();
        Player target = EntityFinder.findOnlinePlayerOrNull(player, targetName);
        if (target == null || target == player) {
            MovementHelper.clearInput(context, state);
            if (state.incrementTargetLostTicks() >= MAX_TARGET_LOST_TICKS) {
                state.stopBehavior();
            }
            return;
        }
        if (isFriendlyBot(player, target)) {
            MovementHelper.clearInput(context, state);
            state.stopBehavior();
            return;
        }
        state.resetTargetLostTicks();
        engage(context, state, player, target);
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
        engage(context, state, player, target);
    }

    /** True for this Bot itself or another active Bot managed by sf-core. */
    public static boolean isFriendlyBot(LocalPlayer self, Player candidate) {
        if (candidate == self) {
            return true;
        }
        var candidateName = candidate.getGameProfile().name();
        return candidateName != null && CoreAPI.isEnabled()
            && CoreAPI.botContextManager().isBotNameOnline(candidateName);
    }

    private static void engage(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        LivingEntity target
    ) {
        var bot = context.connection();
        var distanceSquared = MovementHelper.distanceToEntityBoxSquared(player, target);
        var aimErrorSquared = MovementHelper.faceTowardEntity(context, state, player, target, state.rotationScratch());

        if (distanceSquared > ATTACK_REACH_SQUARED) {
            state.consumeShieldAttackWindow();
            MovementHelper.moveForward(context, state, player,
                distanceSquared > SPRINT_DISTANCE_SQUARED, player.horizontalCollision);
            return;
        }

        if (state.isEatingNow() || state.isEatingSwapPending() || state.isEatingRestorePending()
            || state.isOffhandSwapPending()) {
            state.consumeShieldAttackWindow();
            MovementHelper.clearInput(context, state);
            return;
        }

        if (state.autoCriticals()) {
            if (player.onGround()) {
                state.consumeShieldAttackWindow();
                if (distanceSquared <= 16.0D) {
                    MovementHelper.setInput(context, state, false, false, false, false, true, false, false);
                } else {
                    MovementHelper.clearInput(context, state);
                }
                return;
            }
            if (player.fallDistance <= 0.0F) {
                state.consumeShieldAttackWindow();
                MovementHelper.clearInput(context, state);
                return;
            }
        }

        var attackStrength = player.getAttackStrengthScale(0.0F);
        if (attackStrength < 0.95F) {
            state.consumeShieldAttackWindow();
            var strafeDirection = state.nextCombatStrafeDirection();
            MovementHelper.setInput(context, state, false, false,
                strafeDirection < 0, strafeDirection > 0, false, false, false);
            return;
        }

        // A release is deliberately separated from the attack by one full Bot tick so the server
        // observes the shield-down packet before the melee hit; shield use then resumes next tick.
        if (state.isShieldBlocking()) {
            AutoShieldController.stopBlocking(context, state, player);
            state.setShieldReleaseTicks(1);
            MovementHelper.clearInput(context, state);
            return;
        }

        state.consumeShieldAttackWindow();
        if (aimErrorSquared >= MAX_AIM_ERROR_SQUARED) {
            MovementHelper.clearInput(context, state);
            return;
        }

        var resourceLock = context.resourceLock();
        if (!resourceLock.tryAcquire(
            BotResourceLock.ResourceType.MAIN_HAND_ACTION,
            OWNER_ID,
            ActionPriority.COMBAT_FOLLOW)) {
            MovementHelper.clearInput(context, state);
            return;
        }
        try {
            if (BotAttackSupport.tryAttack(bot, target, player.isSprinting())) {
                MovementHelper.clearInput(context, state);
            }
        } finally {
            resourceLock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        }
    }
}
