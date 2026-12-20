package com.soulfiremc.plugin.extension.combat;

import com.soulfiremc.plugin.extension.state.ExtensionState;
import com.soulfiremc.server.bot.BotAttackSupport;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;

/**
 * Per-Bot hostile-mob target assist: bounded rotation, arbitration-aware melee attacks, and an
 * optional approach step. It never touches key bindings; movement goes through SoulFire's
 * headless ControlState and every shared action is leased from {@link BotResourceLock}.
 */
public final class PveAuraController {
    private static final String ROTATION_OWNER = "sf-extension:aura-rotation";
    private static final String ATTACK_OWNER = "sf-extension:aura-attack";
    private static final String MOVEMENT_OWNER = "sf-extension:aura-movement";
    private static final float MAX_ROTATION_DEGREES_PER_TICK = 30.0F;
    private static final double ATTACK_REACH_SQUARED = 3.5D * 3.5D;
    private static final double AIM_TOLERANCE_DEGREES_SQUARED = 10.0D * 10.0D;
    private static final int MAX_TARGET_LOST_TICKS = 40;
    private static final float MIN_ATTACK_STRENGTH = 0.95F;

    private PveAuraController() {
    }

    /** Runs from the owning Bot's serialized tick callback. */
    public static void tick(BotContext context, ExtensionState state, LocalPlayer player) {
        if (context == null || state == null || player == null || context.isClosed() || state.isDisposed()) {
            return;
        }
        if (!state.auraEnabled()) {
            releaseMovement(context, state);
            return;
        }

        var includePlayers = state.pvpEnabled();
        var target = TargetSelector.findTargetById(player, state.targetEntityId(), includePlayers);
        if (target == null) {
            target = TargetSelector.findNearestTarget(player, state.auraRangeSquared(), includePlayers);
            if (target == null) {
                releaseMovement(context, state);
                if (state.incrementTargetLostTicks() >= MAX_TARGET_LOST_TICKS) {
                    state.clearTarget();
                }
                return;
            }
            state.setTargetEntityId(target.getId());
        } else {
            state.resetTargetLostTicks();
        }

        var distanceSquared = TargetSelector.distanceToBoxSquared(player, target);
        var remainingAimSquared = faceTarget(context, state, player, target);
        if (!Float.isFinite(remainingAimSquared)) {
            releaseMovement(context, state);
            return;
        }

        if (distanceSquared > ATTACK_REACH_SQUARED) {
            if (state.approachEnabled()) {
                approach(context, state, player);
            } else {
                releaseMovement(context, state);
            }
            return;
        }

        releaseMovement(context, state);
        if (player.isUsingItem() || player.getAttackStrengthScale(0.0F) < MIN_ATTACK_STRENGTH
            || remainingAimSquared > AIM_TOLERANCE_DEGREES_SQUARED) {
            return;
        }

        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ATTACK_OWNER,
            ActionPriority.COMBAT_FOLLOW)) {
            return;
        }
        try {
            BotAttackSupport.tryAttack(context.connection(), target, player.isSprinting());
        } finally {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ATTACK_OWNER);
        }
    }

    /** Cancels every aura lease owned by this controller; safe to call repeatedly. */
    public static void stop(BotContext context, ExtensionState state) {
        if (context == null || context.isClosed()) {
            return;
        }
        releaseMovement(context, state);
        var lock = context.resourceLock();
        lock.release(BotResourceLock.ResourceType.ROTATION, ROTATION_OWNER);
        lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, ATTACK_OWNER);
    }

    private static float faceTarget(
        BotContext context,
        ExtensionState state,
        LocalPlayer player,
        LivingEntity target
    ) {
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.ROTATION, ROTATION_OWNER,
            ActionPriority.COMBAT_FOLLOW)) {
            return Float.POSITIVE_INFINITY;
        }
        AABB box = target.getBoundingBox();
        var aimX = clamp(player.getX(), box.minX, box.maxX);
        var aimY = clamp(player.getEyeY(), box.minY, box.maxY);
        var aimZ = clamp(player.getZ(), box.minZ, box.maxZ);
        RotationAngles.Mutable scratch = state.rotationScratch();
        LookAtCalculator.getLookAtAngles(
            player.getX(), player.getEyeY(), player.getZ(), aimX, aimY, aimZ, scratch);

        var currentYaw = player.getYRot();
        var currentPitch = player.getXRot();
        var yawDelta = AimMath.wrapDegrees(scratch.yaw() - currentYaw);
        var pitchDelta = scratch.pitch() - currentPitch;
        var scale = AimMath.limitScale(yawDelta, pitchDelta, MAX_ROTATION_DEGREES_PER_TICK);
        var newYaw = currentYaw + yawDelta * scale;
        var newPitch = currentPitch + pitchDelta * scale;
        player.setYRot(newYaw);
        player.setXRot(newPitch);
        player.setYHeadRot(newYaw);
        return AimMath.remainingSquared(scratch.yaw(), scratch.pitch(), newYaw, newPitch);
    }

    private static void approach(BotContext context, ExtensionState state, LocalPlayer player) {
        var lock = context.resourceLock();
        if (!lock.tryAcquire(BotResourceLock.ResourceType.MOVEMENT, MOVEMENT_OWNER,
            ActionPriority.COMBAT_FOLLOW)) {
            return;
        }
        state.setMovementOwned(true);
        var control = context.connection().controlState();
        // This owner holds MOVEMENT, so stale inputs from a preempted controller are cleared first.
        control.resetAll();
        control.up(true);
        control.sprint(true);
        control.jump(player.horizontalCollision);
    }

    private static void releaseMovement(BotContext context, ExtensionState state) {
        if (state == null || !state.movementOwned()) {
            return;
        }
        state.setMovementOwned(false);
        var lock = context.resourceLock();
        if (lock.isOwnedBy(BotResourceLock.ResourceType.MOVEMENT, MOVEMENT_OWNER)) {
            context.connection().controlState().resetAll();
            lock.release(BotResourceLock.ResourceType.MOVEMENT, MOVEMENT_OWNER);
        }
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}