package com.soulfiremc.plugin.behavior.engineering;

import com.soulfiremc.plugin.behavior.controller.BehaviorTargetFinder;
import com.soulfiremc.plugin.behavior.controller.MovementHelper;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.behavior.state.BehaviorState.PortalPhase;
import com.soulfiremc.sfcore.api.context.BotContext;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import java.util.Arrays;

/**
 * Per-Bot, zero-transient-allocation portal follow state machine. A bounded primitive BFS only runs
 * when a dimension mismatch is known (or a recently observed leader vanished beside a portal); all
 * world reads are guarded by {@link Level#hasChunkAt(BlockPos)} so unloaded terrain is never treated
 * as air. The static search buffers are serialized and reused across Bot ticks.
 */
public final class PortalTravelManager {
    public static final int MAX_PORTAL_WAIT_TICKS = 120;
    public static final int MAX_STEP_OUT_TICKS = 20;
    public static final int PORTAL_RECOVERY_TICKS = 20;
    public static final int PORTAL_SEARCH_RADIUS = 24;
    public static final int LEADER_PORTAL_SEARCH_RADIUS = 3;
    public static final int PORTAL_SEARCH_INTERVAL_TICKS = 20;
    public static final int MAX_LEADER_POSITION_AGE_TICKS = 200;
    private static final int TIMEOUT_EXIT_TICKS = 12;
    private static final int TIMEOUT_SEARCH_COOLDOWN_TICKS = 120;
    private static final int MAX_HORIZONTAL_COORDINATE = 30_000_000;
    private static final int MIN_SEARCH_Y = -2_048;
    private static final int MAX_SEARCH_Y = 30_000;
    private static final int MAX_GRID_WIDTH = PORTAL_SEARCH_RADIUS * 2 + 1;
    private static final int MAX_GRID_PLANE = MAX_GRID_WIDTH * MAX_GRID_WIDTH;
    private static final int MAX_GRID_CELLS = MAX_GRID_PLANE * MAX_GRID_WIDTH;
    private static final String LOGGER_PREFIX = "[sf-behavior] ";

    /* One reusable primitive work queue and bitset: no per-search collections or BlockPos objects. */
    private static final int[] SEARCH_QUEUE = new int[MAX_GRID_CELLS];
    private static final long[] SEARCH_VISITED = new long[(MAX_GRID_CELLS + Long.SIZE - 1) / Long.SIZE];

    private PortalTravelManager() {
    }

    /**
     * Drives portal following for #follow. The ordinary target finder remains the single source of
     * truth for same-world player validity and uses the Bot's cached UUID/staggered name lookup.
     */
    public static boolean tickFollow(BotContext context, BehaviorState state, LocalPlayer self) {
        if (context == null || context.isClosed() || state == null || self == null) {
            return false;
        }
        if (state.portalMovementManagedBySwarm()) {
            return true;
        }
        Player leader = state.portalPhase() == PortalPhase.NONE && state.portalTravelEnabled()
            ? BehaviorTargetFinder.find(context, state, self, state.targetName())
            : null;
        return tick(context, state, self, leader, null, 0.0D, 0.0D, 0.0D, false, true, 0);
    }

    /**
     * Drives one portal tick. A swarm caller may supply its most recent cross-Bot leader snapshot and
     * gate portal entry until the preceding two-soldier wave has changed dimensions.
     *
     * @param remoteLeaderWorldKey namespaced world key as published by sf-swarm, or null
     * @param remoteLeaderX leader X from the same snapshot
     * @param remoteLeaderY leader Y from the same snapshot
     * @param remoteLeaderZ leader Z from the same snapshot
     * @param remoteLeaderKnown whether the supplied snapshot is usable
     * @param portalEntryAllowed false while a swarm Bot must hold at the three-block staging line
     * @param stagingIndex stable sibling/soldier index used to spread waiters along the queue line
     * @return true when this state machine owns the current movement tick
     */
    public static boolean tick(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        Player leader,
        String remoteLeaderWorldKey,
        double remoteLeaderX,
        double remoteLeaderY,
        double remoteLeaderZ,
        boolean remoteLeaderKnown,
        boolean portalEntryAllowed,
        int stagingIndex
    ) {
        if (context == null || context.isClosed() || state == null || self == null
            || self.isRemoved() || self.level() == null) {
            return false;
        }

        var level = self.level();
        ResourceKey<Level> currentDimension = level.dimension();
        var tick = context.tickScheduler().tickCounter();
        state.initializePortalDimension(currentDimension);

        var phase = state.portalPhase();
        var previousDimension = state.lastKnownDimension();
        if (previousDimension != null && !previousDimension.equals(currentDimension)) {
            // Only a portal journey that was already underway should trigger the exit protocol.
            state.updateLastKnownDimension(currentDimension);
            if (phase == PortalPhase.APPROACHING || phase == PortalPhase.STANDING_IN_PORTAL
                || state.portalAbortExitTicks() > 0) {
                state.setPortalPhase(PortalPhase.STEPPING_OUT, tick);
                phase = PortalPhase.STEPPING_OUT;
            }
        } else if (phase == PortalPhase.NONE && previousDimension == null) {
            state.updateLastKnownDimension(currentDimension);
        }
        var currentDimensionString = state.lastKnownDimensionString();

        if (state.portalAbortExitTicks() > 0) {
            return continueTimeoutExit(context, state, self, currentDimension, tick);
        }

        phase = state.portalPhase();
        if (phase == PortalPhase.STEPPING_OUT) {
            return stepOutOfPortal(context, state, tick);
        }
        if (phase == PortalPhase.RECOVERING) {
            return recoverAfterTransit(context, state, self, currentDimension, tick);
        }

        if (!state.portalTravelEnabled()) {
            if (phase == PortalPhase.APPROACHING || phase == PortalPhase.STANDING_IN_PORTAL) {
                cancelDisabledJourney(context, state, self, currentDimension, tick);
                return true;
            }
            state.updateLastKnownDimension(currentDimension);
            return false;
        }

        if (phase == PortalPhase.STANDING_IN_PORTAL) {
            if (!portalEntryAllowed) {
                state.setPortalPhase(PortalPhase.APPROACHING, tick);
                return approachPortal(
                    context, state, self, level, currentDimension, tick, false, stagingIndex);
            }
            MovementHelper.stopMovement(context, state);
            if (state.advancePortalTicks(tick) > MAX_PORTAL_WAIT_TICKS) {
                context.connection().sendChatMessage(LOGGER_PREFIX
                    + "Portal transit timed out after 120 ticks; leaving the portal and cancelling this attempt.");
                state.beginPortalTimeoutExit(
                    currentDimension, tick, TIMEOUT_EXIT_TICKS, TIMEOUT_SEARCH_COOLDOWN_TICKS);
                return continueTimeoutExit(context, state, self, currentDimension, tick);
            }
            return true;
        }

        if (phase == PortalPhase.APPROACHING) {
            return approachPortal(
                context, state, self, level, currentDimension, tick, portalEntryAllowed, stagingIndex);
        }

        checkPortalTrigger(
            context,
            state,
            self,
            leader,
            currentDimension,
            currentDimensionString,
            remoteLeaderWorldKey,
            remoteLeaderX,
            remoteLeaderY,
            remoteLeaderZ,
            remoteLeaderKnown,
            tick);
        return state.portalPhase() != PortalPhase.NONE;
    }

    private static void checkPortalTrigger(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        Player leader,
        ResourceKey<Level> currentDimension,
        String currentDimensionString,
        String remoteLeaderWorldKey,
        double remoteLeaderX,
        double remoteLeaderY,
        double remoteLeaderZ,
        boolean remoteLeaderKnown,
        long tick
    ) {
        boolean visibleInCurrentDimension = leader != null && leader != self
            && !leader.isRemoved() && leader.isAlive() && leader.level() == self.level();
        if (visibleInCurrentDimension) {
            state.recordLastKnownLeaderPosition(
                leader.getX(), leader.getY(), leader.getZ(), currentDimension, tick);
            return;
        }

        boolean remoteSnapshotInCurrentDimension = remoteLeaderKnown
            && currentDimensionString.equals(remoteLeaderWorldKey)
            && Double.isFinite(remoteLeaderX) && Double.isFinite(remoteLeaderY) && Double.isFinite(remoteLeaderZ);
        if (remoteSnapshotInCurrentDimension) {
            state.recordLastKnownLeaderPosition(
                remoteLeaderX, remoteLeaderY, remoteLeaderZ, currentDimension, tick);
        }

        boolean dimensionMismatch = (leader != null && leader != self && !leader.isRemoved()
                && leader.level() != null && !currentDimension.equals(leader.level().dimension()))
            || (remoteLeaderKnown && remoteLeaderWorldKey != null
                && !currentDimensionString.equals(remoteLeaderWorldKey));
        boolean recentSameDimensionLeaderPosition = hasRecentLeaderPosition(state, currentDimension, tick);
        boolean inferredPortalDeparture = leader == null && !remoteSnapshotInCurrentDimension
            && recentSameDimensionLeaderPosition;
        if (!dimensionMismatch && !inferredPortalDeparture) {
            return;
        }
        if (!state.shouldSearchForPortal(
            tick, PORTAL_SEARCH_INTERVAL_TICKS, dimensionMismatch, dimensionMismatch)) {
            return;
        }

        var output = state.portalSearchScratch();
        boolean found = false;
        if (recentSameDimensionLeaderPosition) {
            var leaderX = state.lastKnownLeaderX();
            var leaderY = state.lastKnownLeaderY();
            var leaderZ = state.lastKnownLeaderZ();
            if (isValidSearchCenter(leaderX, leaderY, leaderZ)) {
                found = findNearestPortal(
                    self.level(), floorToInt(leaderX), floorToInt(leaderY), floorToInt(leaderZ),
                    LEADER_PORTAL_SEARCH_RADIUS, output);
            }
        }
        if (!found && dimensionMismatch) {
            var selfX = self.getX();
            var selfY = self.getY();
            var selfZ = self.getZ();
            if (isValidSearchCenter(selfX, selfY, selfZ)) {
                found = findNearestPortal(
                    self.level(), floorToInt(selfX), floorToInt(selfY), floorToInt(selfZ),
                    PORTAL_SEARCH_RADIUS, output);
            }
        }
        if (!found || !state.beginPortalApproach(output, currentDimension, tick)) {
            return;
        }

        // Do not mine/place while changing dimensions; restore any temporary engineering state first.
        ObstacleClearer.cancel(context, state, self);
        BridgingHelper.cancel(context, state, self);
        MovementHelper.stopMovement(context, state);
    }

    private static boolean hasRecentLeaderPosition(
        BehaviorState state,
        ResourceKey<Level> currentDimension,
        long tick
    ) {
        if (!state.hasLastKnownLeaderPosition()
            || !currentDimension.equals(state.lastKnownLeaderDimension())) {
            return false;
        }
        var age = tick - state.lastKnownLeaderTick();
        return age >= 0L && age <= MAX_LEADER_POSITION_AGE_TICKS;
    }

    private static boolean approachPortal(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        Level level,
        ResourceKey<Level> currentDimension,
        long tick,
        boolean portalEntryAllowed,
        int stagingIndex
    ) {
        BlockPos portal = state.targetPortalPos();
        if (portal == null) {
            MovementHelper.stopMovement(context, state);
            state.beginPortalTimeoutExit(currentDimension, tick, 0, TIMEOUT_SEARCH_COOLDOWN_TICKS);
            MovementHelper.releasePortalMovement(context);
            return true;
        }
        if (!level.hasChunkAt(portal)) {
            // A portal target in an unloaded chunk is unknown; hold still until its chunk is present.
            MovementHelper.stopMovement(context, state);
            return true;
        }

        BlockState portalState = level.getBlockState(portal);
        if (!isPortalBlock(portalState)) {
            context.connection().sendChatMessage(LOGGER_PREFIX
                + "The selected portal is no longer active; cancelling the portal approach.");
            MovementHelper.stopMovement(context, state);
            state.beginPortalTimeoutExit(currentDimension, tick, 0, TIMEOUT_SEARCH_COOLDOWN_TICKS);
            MovementHelper.releasePortalMovement(context);
            return true;
        }

        if (!portalEntryAllowed) {
            return holdInSwarmQueue(context, state, self, level, portal, stagingIndex);
        }

        if (portalState.is(Blocks.NETHER_PORTAL) && isPlayerOverlappingBlock(self, portal)) {
            MovementHelper.stopMovement(context, state);
            state.setPortalPhase(PortalPhase.STANDING_IN_PORTAL, tick);
            return true;
        }

        if (portalState.is(Blocks.END_PORTAL) && isPlayerOverlappingBlock(self, portal)) {
            // End portals transfer on contact; waiting or forward input here could step off first.
            MovementHelper.stopMovement(context, state);
            return true;
        }

        var targetX = portal.getX() + 0.5D;
        var targetY = portal.getY() + 0.5D;
        var targetZ = portal.getZ() + 0.5D;
        if (!MovementHelper.moveTowardPortal(context, state, self, targetX, targetY, targetZ)) {
            MovementHelper.stopMovement(context, state);
        }
        return true;
    }

    private static boolean holdInSwarmQueue(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        Level level,
        BlockPos portal,
        int stagingIndex
    ) {
        if (isInsidePortalBlock(level, self, Blocks.NETHER_PORTAL, state)
            || isInsidePortalBlock(level, self, Blocks.END_PORTAL, state)) {
            // A roster change can put a Bot inside before its new queue slot is applied; walk it out.
            MovementHelper.setPortalInput(context, state, false, true);
            return true;
        }

        var dx = self.getX() - (portal.getX() + 0.5D);
        var dz = self.getZ() - (portal.getZ() + 0.5D);
        var length = Math.hypot(dx, dz);
        if (!Double.isFinite(length) || length < 1.0E-6D) {
            var yaw = Math.toRadians(self.getYRot());
            dx = Math.sin(yaw);
            dz = -Math.cos(yaw);
            length = Math.hypot(dx, dz);
        }
        if (!Double.isFinite(length) || length < 1.0E-6D) {
            MovementHelper.stopMovement(context, state);
            return true;
        }
        var outwardX = dx / length;
        var outwardZ = dz / length;
        var lane = Math.max(0, stagingIndex);
        var lateralMagnitude = ((lane + 1) / 2) * 0.7D;
        if (lane == 0) {
            lateralMagnitude = 0.0D;
        } else if ((lane & 1) == 0) {
            lateralMagnitude = -lateralMagnitude;
        }
        lateralMagnitude = Math.max(-3.0D, Math.min(3.0D, lateralMagnitude));
        var sideX = -outwardZ;
        var sideZ = outwardX;
        var stagingX = portal.getX() + 0.5D + outwardX * 3.0D + sideX * lateralMagnitude;
        var stagingZ = portal.getZ() + 0.5D + outwardZ * 3.0D + sideZ * lateralMagnitude;
        var stagingY = portal.getY();
        var distanceX = self.getX() - stagingX;
        var distanceZ = self.getZ() - stagingZ;
        if (distanceX * distanceX + distanceZ * distanceZ <= 0.8D * 0.8D) {
            MovementHelper.stopMovement(context, state);
            return true;
        }
        if (!MovementHelper.moveTowardPortal(context, state, self, stagingX, stagingY + 0.5D, stagingZ)) {
            MovementHelper.stopMovement(context, state);
        }
        return true;
    }

    private static boolean stepOutOfPortal(
        BotContext context,
        BehaviorState state,
        long tick
    ) {
        // Continue for roughly twenty game ticks after arriving, even if the hitbox has just
        // cleared the portal block. Stopping at the first clear tick can leave the Bot close enough
        // to be pulled back through the same door on the next server update.
        var stepTicks = state.advancePortalTicks(tick);
        if (stepTicks >= MAX_STEP_OUT_TICKS) {
            MovementHelper.stopMovement(context, state);
            state.setPortalPhase(PortalPhase.RECOVERING, tick);
            return true;
        }
        MovementHelper.setPortalInput(context, state, true, false);
        return true;
    }

    private static boolean recoverAfterTransit(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        ResourceKey<Level> currentDimension,
        long tick
    ) {
        MovementHelper.stopMovement(context, state);
        if (state.advancePortalTicks(tick) >= PORTAL_RECOVERY_TICKS) {
            state.finishPortalJourney(currentDimension);
            MovementHelper.releasePortalMovement(context);
        }
        return true;
    }

    private static boolean continueTimeoutExit(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        ResourceKey<Level> currentDimension,
        long tick
    ) {
        if (!isInsideAnyPortal(self.level(), self, state)) {
            MovementHelper.stopMovement(context, state);
            state.completePortalTimeoutExit(currentDimension);
            MovementHelper.releasePortalMovement(context);
            return true;
        }
        var remaining = state.advancePortalAbortExitTicks(tick);
        if (remaining <= 0) {
            MovementHelper.stopMovement(context, state);
            state.completePortalTimeoutExit(currentDimension);
            MovementHelper.releasePortalMovement(context);
            return true;
        }
        MovementHelper.setPortalInput(context, state, false, true);
        return true;
    }

    private static void cancelDisabledJourney(
        BotContext context,
        BehaviorState state,
        LocalPlayer self,
        ResourceKey<Level> currentDimension,
        long tick
    ) {
        if (isInsideAnyPortal(self.level(), self, state)) {
            state.beginPortalTimeoutExit(currentDimension, tick, TIMEOUT_EXIT_TICKS, TIMEOUT_SEARCH_COOLDOWN_TICKS);
            continueTimeoutExit(context, state, self, currentDimension, tick);
            return;
        }
        MovementHelper.stopMovement(context, state);
        state.finishPortalJourney(currentDimension);
        MovementHelper.releasePortalMovement(context);
    }

    private static boolean isPlayerOverlappingBlock(LocalPlayer self, BlockPos position) {
        if (self == null || position == null) {
            return false;
        }
        AABB box = self.getBoundingBox();
        return box.maxX > position.getX() && box.minX < position.getX() + 1.0D
            && box.maxY > position.getY() && box.minY < position.getY() + 1.0D
            && box.maxZ > position.getZ() && box.minZ < position.getZ() + 1.0D;
    }

    private static boolean isInsideAnyPortal(Level level, LocalPlayer self, BehaviorState state) {
        return isInsidePortalBlock(level, self, Blocks.NETHER_PORTAL, state)
            || isInsidePortalBlock(level, self, Blocks.END_PORTAL, state);
    }

    /** Checks every block overlapped by the player's current AABB without allocating an iterator. */
    private static boolean isInsidePortalBlock(Level level, LocalPlayer self, Block portalBlock, BehaviorState state) {
        if (level == null || self == null || state == null) {
            return false;
        }
        AABB box = self.getBoundingBox();
        if (!Double.isFinite(box.minX) || !Double.isFinite(box.minY) || !Double.isFinite(box.minZ)
            || !Double.isFinite(box.maxX) || !Double.isFinite(box.maxY) || !Double.isFinite(box.maxZ)
            || box.minX < -MAX_HORIZONTAL_COORDINATE || box.maxX > MAX_HORIZONTAL_COORDINATE
            || box.minZ < -MAX_HORIZONTAL_COORDINATE || box.maxZ > MAX_HORIZONTAL_COORDINATE
            || box.minY < MIN_SEARCH_Y || box.maxY > MAX_SEARCH_Y) {
            return false;
        }
        var minX = floorToInt(box.minX + 1.0E-7D);
        var minY = floorToInt(box.minY + 1.0E-7D);
        var minZ = floorToInt(box.minZ + 1.0E-7D);
        var maxX = floorToInt(box.maxX - 1.0E-7D);
        var maxY = floorToInt(box.maxY - 1.0E-7D);
        var maxZ = floorToInt(box.maxZ - 1.0E-7D);
        var probe = state.portalProbeScratch();
        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    probe.set(x, y, z);
                    if (!level.hasChunkAt(probe)) {
                        continue;
                    }
                    if (level.getBlockState(probe).is(portalBlock)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean isPortalBlock(BlockState state) {
        return state.is(Blocks.NETHER_PORTAL) || state.is(Blocks.END_PORTAL);
    }

    private static boolean isValidSearchCenter(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
            && Math.abs(x) <= MAX_HORIZONTAL_COORDINATE
            && Math.abs(z) <= MAX_HORIZONTAL_COORDINATE
            && y >= MIN_SEARCH_Y && y <= MAX_SEARCH_Y;
    }

    private static int floorToInt(double value) {
        return (int) Math.floor(value);
    }

    /**
     * Breadth-first search ordered by block-step distance. Search bounds are a cube clipped to a
     * Euclidean sphere; unloaded chunks are traversed as unknown coordinates but never read.
     */
    private static boolean findNearestPortal(
        Level level,
        int centerX,
        int centerY,
        int centerZ,
        int radius,
        BlockPos.MutableBlockPos output
    ) {
        if (level == null || output == null || radius < 1 || radius > PORTAL_SEARCH_RADIUS
            || Math.abs(centerX) > MAX_HORIZONTAL_COORDINATE
            || Math.abs(centerZ) > MAX_HORIZONTAL_COORDINATE
            || centerY < MIN_SEARCH_Y || centerY > MAX_SEARCH_Y) {
            return false;
        }
        synchronized (SEARCH_QUEUE) {
            var width = radius * 2 + 1;
            var plane = width * width;
            var cellCount = plane * width;
            Arrays.fill(SEARCH_VISITED, 0, (cellCount + Long.SIZE - 1) / Long.SIZE, 0L);

            var startIndex = radius * plane + radius * width + radius;
            SEARCH_QUEUE[0] = startIndex;
            SEARCH_VISITED[startIndex >>> 6] |= 1L << startIndex;
            var head = 0;
            var tail = 1;
            var radiusSquared = radius * radius;

            while (head < tail) {
                var index = SEARCH_QUEUE[head++];
                var offsetX = index / plane - radius;
                var inPlane = index % plane;
                var offsetY = inPlane / width - radius;
                var offsetZ = inPlane % width - radius;
                var x = centerX + offsetX;
                var y = centerY + offsetY;
                var z = centerZ + offsetZ;
                if (x >= -MAX_HORIZONTAL_COORDINATE && x <= MAX_HORIZONTAL_COORDINATE
                    && z >= -MAX_HORIZONTAL_COORDINATE && z <= MAX_HORIZONTAL_COORDINATE
                    && y >= MIN_SEARCH_Y && y <= MAX_SEARCH_Y) {
                    var probe = output.set(x, y, z);
                    if (level.hasChunkAt(probe)) {
                        BlockState blockState = level.getBlockState(probe);
                        if (isPortalBlock(blockState)) {
                            return true;
                        }
                    }
                }

                if (offsetX > -radius && withinSphere(offsetX - 1, offsetY, offsetZ, radiusSquared)) {
                    tail = enqueue(tail, index - plane, offsetX - 1, offsetY, offsetZ, width, radiusSquared);
                }
                if (offsetX < radius && withinSphere(offsetX + 1, offsetY, offsetZ, radiusSquared)) {
                    tail = enqueue(tail, index + plane, offsetX + 1, offsetY, offsetZ, width, radiusSquared);
                }
                if (offsetY > -radius && withinSphere(offsetX, offsetY - 1, offsetZ, radiusSquared)) {
                    tail = enqueue(tail, index - width, offsetX, offsetY - 1, offsetZ, width, radiusSquared);
                }
                if (offsetY < radius && withinSphere(offsetX, offsetY + 1, offsetZ, radiusSquared)) {
                    tail = enqueue(tail, index + width, offsetX, offsetY + 1, offsetZ, width, radiusSquared);
                }
                if (offsetZ > -radius && withinSphere(offsetX, offsetY, offsetZ - 1, radiusSquared)) {
                    tail = enqueue(tail, index - 1, offsetX, offsetY, offsetZ - 1, width, radiusSquared);
                }
                if (offsetZ < radius && withinSphere(offsetX, offsetY, offsetZ + 1, radiusSquared)) {
                    tail = enqueue(tail, index + 1, offsetX, offsetY, offsetZ + 1, width, radiusSquared);
                }
            }
        }
        return false;
    }

    private static int enqueue(
        int tail,
        int index,
        int offsetX,
        int offsetY,
        int offsetZ,
        int width,
        int radiusSquared
    ) {
        if (!withinSphere(offsetX, offsetY, offsetZ, radiusSquared)) {
            return tail;
        }
        var word = index >>> 6;
        var mask = 1L << (index & (Long.SIZE - 1));
        if ((SEARCH_VISITED[word] & mask) != 0L) {
            return tail;
        }
        SEARCH_VISITED[word] |= mask;
        SEARCH_QUEUE[tail] = index;
        return tail + 1;
    }

    private static boolean withinSphere(int x, int y, int z, int radiusSquared) {
        return x * x + y * y + z * z <= radiusSquared;
    }
}
