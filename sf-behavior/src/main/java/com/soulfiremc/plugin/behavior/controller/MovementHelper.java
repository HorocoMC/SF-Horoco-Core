package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Movement helpers routed through SoulFire's ControlState and the shared per-Bot resource arbiter.
 * A reusable sidestep recovery handles stalls; support and fluid probes brake unsafe ground moves.
 */
public final class MovementHelper {
    public static final float MAX_ROTATION_DEGREES_PER_TICK = 45.0F;
    private static final String OWNER_ID = "sf-behavior:movement";
    private static final double TARGET_PREDICTION_TICKS = 4.0D;
    private static final double MAX_TARGET_HORIZONTAL_LEAD = 1.75D;
    private static final double MAX_TARGET_VERTICAL_LEAD = 1.0D;
    private static final double LOOKAHEAD_DISTANCE = 1.2D;
    private static final int HAZARD_DEPTH = 3;

    private MovementHelper() {
    }

    /** Sets one tick of input if no higher-priority controller owns movement. */
    public static boolean setInput(
        BotContext context,
        BehaviorState state,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right,
        boolean jump,
        boolean shift,
        boolean sprint
    ) {
        if (!acquireMovement(context)) {
            return false;
        }
        var bot = context.connection();
        var minecraft = bot.minecraft();
        var player = minecraft == null ? null : minecraft.player;
        if (state != null && player != null && shouldBrakeForHazard(
            context, state, player, forward, backward, left, right)) {
            bot.controlState().resetAll();
            state.updateMovementProgress(0.0D, 0.0D, false);
            context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, OWNER_ID);
            return false;
        }

        var control = bot.controlState();
        control.up(forward);
        control.down(backward);
        control.left(left);
        control.right(right);
        control.jump(jump);
        control.shift(shift);
        control.sprint(sprint);
        return true;
    }

    /** Resets behavior-owned controls without clobbering a higher-priority flight action. */
    public static void clearInput(BotContext context, BehaviorState state) {
        if (state != null) {
            state.updateMovementProgress(0.0D, 0.0D, false);
        }
        if (!acquireMovement(context)) {
            return;
        }
        context.connection().controlState().resetAll();
        context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, OWNER_ID);
        context.resourceLock().release(BotResourceLock.ResourceType.ROTATION, OWNER_ID);
    }

    /** Turns toward a point, capped per tick, and returns the squared remaining angular error. */
    public static float faceToward(
        BotContext context,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        RotationAngles.Mutable scratch
    ) {
        return faceToward(context, player, targetX, targetEyeY, targetZ, scratch,
            ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Turns toward a point using the caller's priority and action identity. */
    public static float faceToward(
        BotContext context,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        RotationAngles.Mutable scratch,
        ActionPriority priority,
        String ownerId
    ) {
        if (context == null || context.isClosed() || player == null || scratch == null
            || !context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.ROTATION, ownerId, priority)) {
            return Float.POSITIVE_INFINITY;
        }

        LookAtCalculator.getLookAtAngles(
            player.getX(), player.getEyeY(), player.getZ(),
            targetX, targetEyeY, targetZ,
            scratch);

        var currentYaw = player.getYRot();
        var currentPitch = player.getXRot();
        var yawDelta = wrapDegrees(scratch.yaw() - currentYaw);
        var pitchDelta = scratch.pitch() - currentPitch;
        var deltaSquared = yawDelta * yawDelta + pitchDelta * pitchDelta;
        var maxDeltaSquared = MAX_ROTATION_DEGREES_PER_TICK * MAX_ROTATION_DEGREES_PER_TICK;
        if (deltaSquared > maxDeltaSquared) {
            var scale = MAX_ROTATION_DEGREES_PER_TICK / (float) Math.sqrt(deltaSquared);
            yawDelta *= scale;
            pitchDelta *= scale;
        }
        var newYaw = currentYaw + yawDelta;
        var newPitch = currentPitch + pitchDelta;
        player.setYRot(newYaw);
        player.setXRot(newPitch);
        player.setYHeadRot(newYaw);

        var remainingYaw = wrapDegrees(scratch.yaw() - newYaw);
        var remainingPitch = scratch.pitch() - newPitch;
        return remainingYaw * remainingYaw + remainingPitch * remainingPitch;
    }

    /** Aims at a collision-box point with bounded target-velocity lead and caller priority. */
    public static float faceTowardEntity(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        Entity target,
        RotationAngles.Mutable scratch
    ) {
        return faceTowardEntity(context, state, player, target, scratch,
            ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Aims at a collision-box point with smoothed, clamped target motion. */
    public static float faceTowardEntity(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        Entity target,
        RotationAngles.Mutable scratch,
        ActionPriority priority,
        String ownerId
    ) {
        if (state == null || target == null || player == null) {
            return Float.POSITIVE_INFINITY;
        }
        var velocity = target.getDeltaMovement();
        state.updateSmoothedTargetVelocity(target.getId(), velocity.x, velocity.y, velocity.z);
        var leadX = clamp(
            state.smoothedTargetVelocityX() * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_HORIZONTAL_LEAD,
            MAX_TARGET_HORIZONTAL_LEAD);
        var leadY = clamp(
            state.smoothedTargetVelocityY() * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_VERTICAL_LEAD,
            MAX_TARGET_VERTICAL_LEAD);
        var leadZ = clamp(
            state.smoothedTargetVelocityZ() * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_HORIZONTAL_LEAD,
            MAX_TARGET_HORIZONTAL_LEAD);
        var box = target.getBoundingBox();
        var aimX = clamp(player.getX(), box.minX, box.maxX) + leadX;
        var aimY = clamp(player.getEyeY(), box.minY, box.maxY) + leadY;
        var aimZ = clamp(player.getZ(), box.minZ, box.maxZ) + leadZ;
        return faceToward(context, player, aimX, aimY, aimZ, scratch, priority, ownerId);
    }

    /** Compatibility overload for callers without a BehaviorState; prediction is still bounded. */
    public static float faceTowardEntity(
        BotContext context,
        LocalPlayer player,
        Entity target,
        RotationAngles.Mutable scratch
    ) {
        return faceTowardEntity(context, player, target, scratch, ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Compatibility overload for integrations without a state-owned velocity filter. */
    public static float faceTowardEntity(
        BotContext context,
        LocalPlayer player,
        Entity target,
        RotationAngles.Mutable scratch,
        ActionPriority priority,
        String ownerId
    ) {
        if (target == null || player == null) {
            return Float.POSITIVE_INFINITY;
        }
        var velocity = target.getDeltaMovement();
        var leadX = clamp(velocity.x * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_HORIZONTAL_LEAD, MAX_TARGET_HORIZONTAL_LEAD);
        var leadY = clamp(velocity.y * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_VERTICAL_LEAD, MAX_TARGET_VERTICAL_LEAD);
        var leadZ = clamp(velocity.z * TARGET_PREDICTION_TICKS,
            -MAX_TARGET_HORIZONTAL_LEAD, MAX_TARGET_HORIZONTAL_LEAD);
        var box = target.getBoundingBox();
        var aimX = clamp(player.getX(), box.minX, box.maxX) + leadX;
        var aimY = clamp(player.getEyeY(), box.minY, box.maxY) + leadY;
        var aimZ = clamp(player.getZ(), box.minZ, box.maxZ) + leadZ;
        return faceToward(context, player, aimX, aimY, aimZ, scratch, priority, ownerId);
    }

    /** Squared eye-to-AABB distance used for practical melee reach checks. */
    public static double distanceToEntityBoxSquared(LocalPlayer player, Entity target) {
        if (player == null || target == null) {
            return Double.POSITIVE_INFINITY;
        }
        AABB box = target.getBoundingBox();
        var dx = player.getX() - clamp(player.getX(), box.minX, box.maxX);
        var dy = player.getEyeY() - clamp(player.getEyeY(), box.minY, box.maxY);
        var dz = player.getZ() - clamp(player.getZ(), box.minZ, box.maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    /** Moves forward, adding a twenty-tick alternating sidestep after a prolonged stall. */
    public static void moveForward(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        boolean sprint,
        boolean jump
    ) {
        if (context == null || context.isClosed() || state == null || player == null
            || !acquireMovement(context)) {
            return;
        }
        var sidestep = state.updateMovementProgress(player.getX(), player.getZ(), true);
        var recoveryJump = state.consumeStuckJumpRequest();
        setInput(context, state, true, false, sidestep < 0, sidestep > 0,
            jump || recoveryJump, false, sprint);
    }

    /** Turns toward a destination and moves forward with obstacle jumps and stall recovery. */
    public static void moveToward(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        boolean sprint,
        RotationAngles.Mutable scratch
    ) {
        if (player == null) {
            return;
        }
        faceToward(context, player, targetX, targetEyeY, targetZ, scratch);
        moveForward(context, state, player, sprint, player.horizontalCollision);
    }

    /**
     * Tests the support column in the attempted ground-movement direction. An empty three-block
     * fall, lava at the leading floor, or any out-of-world empty support stops the Bot.
     */
    private static boolean shouldBrakeForHazard(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right
    ) {
        if (player.isFallFlying() || !player.onGround()) {
            state.markMovementHazard(false);
            return false;
        }

        var forwardInput = (forward ? 1.0D : 0.0D) - (backward ? 1.0D : 0.0D);
        var rightInput = (right ? 1.0D : 0.0D) - (left ? 1.0D : 0.0D);
        if (forwardInput == 0.0D && rightInput == 0.0D) {
            state.markMovementHazard(false);
            return false;
        }

        var yaw = Math.toRadians(player.getYRot());
        var forwardX = -Math.sin(yaw);
        var forwardZ = Math.cos(yaw);
        var rightX = Math.cos(yaw);
        var rightZ = Math.sin(yaw);
        var directionX = forwardX * forwardInput + rightX * rightInput;
        var directionZ = forwardZ * forwardInput + rightZ * rightInput;
        var directionLength = Math.sqrt(directionX * directionX + directionZ * directionZ);
        if (directionLength <= 0.0D) {
            state.markMovementHazard(false);
            return false;
        }
        directionX /= directionLength;
        directionZ /= directionLength;

        var probeX = (int) Math.floor(player.getX() + directionX * LOOKAHEAD_DISTANCE);
        var probeZ = (int) Math.floor(player.getZ() + directionZ * LOOKAHEAD_DISTANCE);
        var probeY = (int) Math.floor(player.getY()) - 1;
        BlockPos.MutableBlockPos position = state.blockPositionScratch();
        var supported = false;
        var lava = false;
        for (var depth = 0; depth < HAZARD_DEPTH; depth++) {
            position.set(probeX, probeY - depth, probeZ);
            BlockState blockState = player.level().getBlockState(position);
            if (blockState.getFluidState().is(FluidTags.LAVA)) {
                lava = true;
                break;
            }
            if (!blockState.getCollisionShape(player.level(), position).isEmpty()) {
                supported = true;
                break;
            }
        }

        var hazardous = lava || !supported;
        if (state.markMovementHazard(hazardous)) {
            context.connection().sendChatMessage("[sf-behavior] Unsafe gap or lava ahead; movement stopped.");
        }
        return hazardous;
    }

    private static boolean acquireMovement(BotContext context) {
        return context != null && !context.isClosed()
            && context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.MOVEMENT, OWNER_ID, ActionPriority.COMBAT_FOLLOW);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static float wrapDegrees(float angle) {
        var wrapped = angle % 360.0F;
        if (wrapped >= 180.0F) {
            wrapped -= 360.0F;
        }
        if (wrapped < -180.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }
}
