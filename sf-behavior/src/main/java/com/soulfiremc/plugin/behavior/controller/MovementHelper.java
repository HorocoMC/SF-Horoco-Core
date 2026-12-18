package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.engineering.BridgingHelper;
import com.soulfiremc.plugin.behavior.engineering.ScaffoldingHelper;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Movement helpers routed through SoulFire's ControlState and the shared per-Bot resource arbiter.
 * A reusable sidestep recovery handles stalls; blacklisted mining targets trigger checked detours,
 * while support, fluid, and loaded-chunk probes brake unsafe or unknown ground moves.
 */
public final class MovementHelper {
    public static final float MAX_ROTATION_DEGREES_PER_TICK = 45.0F;
    private static final String OWNER_ID = "sf-behavior:movement";
    private static final String PORTAL_OWNER_ID = "sf-behavior:portal-transit";
    private static final int PORTAL_MOVEMENT_PRIORITY = ActionPriority.BRIDGE_CANCEL_HOLD.value();
    private static final double TARGET_PREDICTION_TICKS = 4.0D;
    private static final double MAX_TARGET_HORIZONTAL_LEAD = 1.75D;
    private static final double MAX_TARGET_VERTICAL_LEAD = 1.0D;
    private static final double LOOKAHEAD_DISTANCE = 1.2D;
    private static final double MAX_HORIZONTAL_COORDINATE = 30_000_000.0D;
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
        return setInput(context, state, forward, backward, left, right, jump, shift, sprint,
            ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Sets input under the caller's shared-resource priority and stable owner identity. */
    public static boolean setInput(
        BotContext context,
        BehaviorState state,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right,
        boolean jump,
        boolean shift,
        boolean sprint,
        ActionPriority priority,
        String ownerId
    ) {
        if (!acquireMovement(context, priority, ownerId)) {
            return false;
        }
        var bot = context.connection();
        var minecraft = bot.minecraft();
        var player = minecraft == null ? null : minecraft.player;
        var blacklistDetour = state == null || player == null ? 0
            : steerAroundBlacklistedMiningTarget(state, player, forward, backward, left, right);
        if (blacklistDetour != 0) {
            var control = bot.controlState();
            if (blacklistDetour > 0) {
                control.up(false);
                control.down(false);
                control.left(blacklistDetour == 1);
                control.right(blacklistDetour == 2);
                control.jump(false);
                control.shift(false);
                control.sprint(false);
            } else {
                control.resetAll();
                context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, ownerId);
            }
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
            state.updateMovementProgress(0.0D, 0.0D, false);
            return blacklistDetour > 0;
        }
        if (state != null && player != null
            && BridgingHelper.handle(context, state, player, forward, backward, left, right)) {
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
            state.updateMovementProgress(0.0D, 0.0D, false);
            return true;
        }
        if (state != null && player != null
            && ScaffoldingHelper.handle(context, state, player, forward, backward, left, right)) {
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
            state.updateMovementProgress(0.0D, 0.0D, false);
            return true;
        }
        if (state != null && player != null && shouldBrakeForHazard(
            context, state, player, forward, backward, left, right)) {
            bot.controlState().resetAll();
            state.updateMovementProgress(0.0D, 0.0D, false);
            context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, ownerId);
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
        clearInput(context, state, ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Resets controls while holding or preempting only the caller's declared movement priority. */
    public static void clearInput(
        BotContext context,
        BehaviorState state,
        ActionPriority priority,
        String ownerId
    ) {
        if (state != null) {
            state.updateMovementProgress(0.0D, 0.0D, false);
        }
        if (context != null && !context.isClosed()
            && context.resourceLock().isOwnedBy(BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID)) {
            context.connection().controlState().resetAll();
            context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID);
        }
        if (!acquireMovement(context, priority, ownerId)) {
            return;
        }
        context.connection().controlState().resetAll();
        context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, ownerId);
        context.resourceLock().release(BotResourceLock.ResourceType.ROTATION, ownerId);
    }

    /**
     * Releases this owner's leases and clears movement controls only if it still owns movement.
     * Repeated calls are idempotent and cannot reset controls belonging to flight or survival.
     */
    public static boolean clearInputIfOwned(
        BotContext context,
        BehaviorState state,
        ActionPriority priority,
        String ownerId
    ) {
        if (context == null || context.isClosed() || priority == null || ownerId == null || ownerId.isBlank()) {
            return false;
        }
        var lock = context.resourceLock();
        var ownsMovement = lock.isOwnedBy(BotResourceLock.ResourceType.MOVEMENT, ownerId);
        var ownsRotation = lock.isOwnedBy(BotResourceLock.ResourceType.ROTATION, ownerId);
        if (!ownsMovement && !ownsRotation) {
            return false;
        }
        if (state != null) {
            state.updateMovementProgress(0.0D, 0.0D, false);
        }
        if (ownsMovement) {
            context.connection().controlState().resetAll();
            lock.release(BotResourceLock.ResourceType.MOVEMENT, ownerId);
        }
        if (ownsRotation) {
            lock.release(BotResourceLock.ResourceType.ROTATION, ownerId);
        }
        return true;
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
        return faceToward(context, player, targetX, targetEyeY, targetZ, scratch,
            priority, ownerId, MAX_ROTATION_DEGREES_PER_TICK);
    }

    /** Turns toward a point with an explicit per-tick cap and shared-resource priority. */
    public static float faceToward(
        BotContext context,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        RotationAngles.Mutable scratch,
        ActionPriority priority,
        String ownerId,
        float maxDegreesPerTick
    ) {
        if (context == null || context.isClosed() || player == null || scratch == null
            || priority == null || ownerId == null || ownerId.isBlank()
            || !Float.isFinite(maxDegreesPerTick) || maxDegreesPerTick <= 0.0F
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
        var requestedYaw = scratch.yaw();
        var requestedPitch = scratch.pitch();
        BehaviorState behaviorState = context.getAttachmentOrNull(BehaviorState.class);
        if (behaviorState != null && behaviorState.smoothCameraHelper().isEnabled()) {
            behaviorState.smoothCameraHelper().step(currentYaw, currentPitch, requestedYaw, requestedPitch,
                maxDegreesPerTick, scratch);
        } else {
            var yawDelta = wrapDegrees(requestedYaw - currentYaw);
            var pitchDelta = requestedPitch - currentPitch;
            var deltaSquared = yawDelta * yawDelta + pitchDelta * pitchDelta;
            var maxDeltaSquared = maxDegreesPerTick * maxDegreesPerTick;
            if (deltaSquared > maxDeltaSquared) {
                var scale = maxDegreesPerTick / (float) Math.sqrt(deltaSquared);
                yawDelta *= scale;
                pitchDelta *= scale;
            }
            scratch.set(currentYaw + yawDelta, currentPitch + pitchDelta);
        }
        var newYaw = scratch.yaw();
        var newPitch = scratch.pitch();
        player.setYRot(newYaw);
        player.setXRot(newPitch);
        player.setYHeadRot(newYaw);

        var remainingYaw = wrapDegrees(requestedYaw - newYaw);
        var remainingPitch = requestedPitch - newPitch;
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
        moveForward(context, state, player, sprint, jump, ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Moves under the caller's action priority and reports whether movement input was accepted. */
    public static boolean moveForward(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        boolean sprint,
        boolean jump,
        ActionPriority priority,
        String ownerId
    ) {
        if (context == null || context.isClosed() || state == null || player == null
            || !acquireMovement(context, priority, ownerId)) {
            return false;
        }
        var sidestep = state.updateMovementProgress(player.getX(), player.getZ(), true);
        var recoveryJump = state.consumeStuckJumpRequest();
        return setInput(context, state, true, false, sidestep < 0, sidestep > 0,
            jump || recoveryJump, false, sprint, priority, ownerId);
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
        moveToward(context, state, player, targetX, targetEyeY, targetZ, sprint, scratch,
            MAX_ROTATION_DEGREES_PER_TICK, ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    /** Turns and moves using the supplied cap and priority; useful for lower-priority formations. */
    public static boolean moveToward(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        double targetX,
        double targetEyeY,
        double targetZ,
        boolean sprint,
        RotationAngles.Mutable scratch,
        float maxDegreesPerTick,
        ActionPriority priority,
        String ownerId
    ) {
        if (context == null || context.isClosed() || player == null) {
            return false;
        }
        var remainingAngle = faceToward(context, player, targetX, targetEyeY, targetZ,
            scratch, priority, ownerId, maxDegreesPerTick);
        if (!Float.isFinite(remainingAngle)) {
            return false;
        }
        return moveForward(context, state, player, sprint, player.horizontalCollision, priority, ownerId);
    }

    /**
     * Turns and walks toward a portal using a dedicated high-priority lease. Unlike ordinary
     * movement this does not invoke bridge/scaffold placement while a Bot is entering a portal.
     * Ground hazard checks still brake a dangerous approach, and no transient input objects are
     * allocated on the tick path.
     */
    public static boolean moveTowardPortal(
        BotContext context,
        BehaviorState state,
        LocalPlayer player,
        double targetX,
        double targetY,
        double targetZ
    ) {
        if (context == null || context.isClosed() || state == null || player == null
            || !Double.isFinite(targetX) || !Double.isFinite(targetY) || !Double.isFinite(targetZ)) {
            return false;
        }
        var remainingAngle = faceToward(
            context, player, targetX, targetY, targetZ, state.rotationScratch(),
            ActionPriority.BRIDGE_CANCEL_HOLD, PORTAL_OWNER_ID, MAX_ROTATION_DEGREES_PER_TICK);
        if (!Float.isFinite(remainingAngle)
            || !context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID, PORTAL_MOVEMENT_PRIORITY)) {
            return false;
        }
        if (shouldBrakeForHazard(context, state, player, true, false, false, false)) {
            stopMovement(context, state);
            return true;
        }
        var control = context.connection().controlState();
        control.resetAll();
        control.up(true);
        state.updateMovementProgress(0.0D, 0.0D, false);
        return true;
    }

    /** Applies a portal-owned forward/backward input with every other key explicitly cleared. */
    public static boolean setPortalInput(
        BotContext context,
        BehaviorState state,
        boolean forward,
        boolean backward
    ) {
        if (context == null || context.isClosed() || state == null || (forward && backward)
            || !context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID, PORTAL_MOVEMENT_PRIORITY)) {
            return false;
        }
        var control = context.connection().controlState();
        control.resetAll();
        control.up(forward);
        control.down(backward);
        state.updateMovementProgress(0.0D, 0.0D, false);
        return true;
    }

    /** Stops all Bot input while renewing the portal lease so later movement listeners cannot push it. */
    public static boolean stopMovement(BotContext context, BehaviorState state) {
        if (context == null || context.isClosed()
            || !context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID, PORTAL_MOVEMENT_PRIORITY)) {
            return false;
        }
        context.connection().controlState().resetAll();
        if (state != null) {
            state.updateMovementProgress(0.0D, 0.0D, false);
        }
        return true;
    }

    /** Releases the portal movement/rotation lease after the state machine has finished its hold. */
    public static void releasePortalMovement(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        context.resourceLock().release(BotResourceLock.ResourceType.MOVEMENT, PORTAL_OWNER_ID);
        context.resourceLock().release(BotResourceLock.ResourceType.ROTATION, PORTAL_OWNER_ID);
    }

    /**
     * Sidesteps a mined-out-unbreakable coordinate before ordinary movement can walk into it.
     * Returns 1 for left, 2 for right, -1 when both directions are unsafe, and 0 when unblocked.
     */
    private static int steerAroundBlacklistedMiningTarget(
        BehaviorState state,
        LocalPlayer player,
        boolean forward,
        boolean backward,
        boolean left,
        boolean right
    ) {
        if (!forward || backward || left || right || player.isFallFlying() || !player.onGround()) {
            return 0;
        }
        var level = player.level();
        var playerX = player.getX();
        var playerY = player.getY();
        var playerZ = player.getZ();
        if (level == null || !Double.isFinite(playerX) || !Double.isFinite(playerY)
            || !Double.isFinite(playerZ) || Math.abs(playerX) > MAX_HORIZONTAL_COORDINATE
            || Math.abs(playerZ) > MAX_HORIZONTAL_COORDINATE) {
            return 0;
        }

        var yaw = Math.toRadians(player.getYRot());
        var forwardX = -Math.sin(yaw);
        var forwardZ = Math.cos(yaw);
        var probeX = (int) Math.floor(playerX + forwardX * LOOKAHEAD_DISTANCE);
        var probeY = (int) Math.floor(playerY);
        var probeZ = (int) Math.floor(playerZ + forwardZ * LOOKAHEAD_DISTANCE);
        var dimension = level.dimension();
        var nowNanos = System.nanoTime();
        var engineering = state.engineeringState();
        var probe = state.blockPositionScratch();
        var blacklisted = false;
        for (var height = 0; height < 2; height++) {
            probe.set(probeX, probeY + height, probeZ);
            if (!level.hasChunkAt(probe)) {
                return 0;
            }
            if (engineering.isMiningTargetBlacklisted(probe, dimension, nowNanos)) {
                blacklisted = true;
                break;
            }
        }
        if (!blacklisted) {
            return 0;
        }

        var leftX = -Math.cos(yaw);
        var leftZ = -Math.sin(yaw);
        if (isSafeBlacklistedDetour(level, state, player, leftX, leftZ, probeY, dimension, nowNanos)) {
            return 1;
        }
        var rightX = Math.cos(yaw);
        var rightZ = Math.sin(yaw);
        if (isSafeBlacklistedDetour(level, state, player, rightX, rightZ, probeY, dimension, nowNanos)) {
            return 2;
        }
        return -1;
    }

    /** Checks loaded feet, head, and support cells before steering laterally around a blacklist entry. */
    private static boolean isSafeBlacklistedDetour(
        Level level,
        BehaviorState state,
        LocalPlayer player,
        double directionX,
        double directionZ,
        int feetY,
        ResourceKey<Level> dimension,
        long nowNanos
    ) {
        var targetX = player.getX() + directionX * LOOKAHEAD_DISTANCE;
        var targetZ = player.getZ() + directionZ * LOOKAHEAD_DISTANCE;
        if (!Double.isFinite(targetX) || !Double.isFinite(targetZ)
            || Math.abs(targetX) > MAX_HORIZONTAL_COORDINATE
            || Math.abs(targetZ) > MAX_HORIZONTAL_COORDINATE
            || feetY <= -2_048 || feetY >= 30_000) {
            return false;
        }

        var blockX = (int) Math.floor(targetX);
        var blockZ = (int) Math.floor(targetZ);
        var probe = state.blockPositionScratch();
        var engineering = state.engineeringState();
        probe.set(blockX, feetY, blockZ);
        if (!level.hasChunkAt(probe) || engineering.isMiningTargetBlacklisted(probe, dimension, nowNanos)) {
            return false;
        }
        BlockState feet = level.getBlockState(probe);
        if (!feet.getFluidState().isEmpty() || !feet.getCollisionShape(level, probe).isEmpty()) {
            return false;
        }

        probe.set(blockX, feetY + 1, blockZ);
        if (!level.hasChunkAt(probe) || engineering.isMiningTargetBlacklisted(probe, dimension, nowNanos)) {
            return false;
        }
        BlockState head = level.getBlockState(probe);
        if (!head.getFluidState().isEmpty() || !head.getCollisionShape(level, probe).isEmpty()) {
            return false;
        }

        probe.set(blockX, feetY - 1, blockZ);
        if (!level.hasChunkAt(probe)) {
            return false;
        }
        BlockState support = level.getBlockState(probe);
        return support.getFluidState().isEmpty() && !support.getCollisionShape(level, probe).isEmpty();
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
            state.clearMovementHazardProbe();
            return false;
        }

        var level = player.level();
        if (level == null) {
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
            return false;
        }
        var forwardInput = (forward ? 1.0D : 0.0D) - (backward ? 1.0D : 0.0D);
        var rightInput = (right ? 1.0D : 0.0D) - (left ? 1.0D : 0.0D);
        if (forwardInput == 0.0D && rightInput == 0.0D) {
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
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
        if (!Double.isFinite(directionLength) || directionLength <= 1.0E-9D) {
            state.markMovementHazard(false);
            state.clearMovementHazardProbe();
            return false;
        }
        directionX /= directionLength;
        directionZ /= directionLength;

        var currentTick = context.tickScheduler().tickCounter();
        var probeX = (int) Math.floor(player.getX() + directionX * LOOKAHEAD_DISTANCE);
        var probeZ = (int) Math.floor(player.getZ() + directionZ * LOOKAHEAD_DISTANCE);
        var probeY = (int) Math.floor(player.getY()) - 1;
        BlockPos.MutableBlockPos position = state.blockPositionScratch();
        position.set(probeX, probeY, probeZ);
        if (!level.hasChunkAt(position)) {
            // An unloaded column is unknown, not a gap. Brake without caching or warning so a
            // newly loaded chunk can be re-probed immediately on a later tick.
            state.clearMovementHazardProbe();
            state.markMovementHazard(false);
            return true;
        }
        if (!context.tickScheduler().isStaggeredTick(3)
            && state.hasReusableMovementHazardProbe(
                currentTick, player.getX(), player.getZ(), directionX, directionZ)) {
            var cachedHazard = state.movementHazardProbeResult();
            if (state.markMovementHazard(cachedHazard)) {
                context.connection().sendChatMessage("[sf-behavior] Unsafe gap or lava ahead; movement stopped.");
            }
            return cachedHazard;
        }

        var supported = false;
        var lava = false;
        for (var depth = 0; depth < HAZARD_DEPTH; depth++) {
            position.set(probeX, probeY - depth, probeZ);
            if (!level.hasChunkAt(position)) {
                // Do not collapse an incomplete support scan into the unsafe-gap result.
                state.clearMovementHazardProbe();
                state.markMovementHazard(false);
                return true;
            }
            BlockState blockState = level.getBlockState(position);
            if (blockState.getFluidState().is(FluidTags.LAVA)) {
                lava = true;
                break;
            }
            if (!blockState.getCollisionShape(level, position).isEmpty()) {
                supported = true;
                break;
            }
        }

        var hazardous = lava || !supported;
        state.recordMovementHazardProbe(
            currentTick, player.getX(), player.getZ(), directionX, directionZ, hazardous);
        if (state.markMovementHazard(hazardous)) {
            context.connection().sendChatMessage("[sf-behavior] Unsafe gap or lava ahead; movement stopped.");
        }
        return hazardous;
    }

    private static boolean acquireMovement(BotContext context) {
        return acquireMovement(context, ActionPriority.COMBAT_FOLLOW, OWNER_ID);
    }

    private static boolean acquireMovement(BotContext context, ActionPriority priority, String ownerId) {
        return context != null && !context.isClosed() && priority != null && ownerId != null && !ownerId.isBlank()
            && context.resourceLock().tryAcquire(
                BotResourceLock.ResourceType.MOVEMENT, ownerId, priority);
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
