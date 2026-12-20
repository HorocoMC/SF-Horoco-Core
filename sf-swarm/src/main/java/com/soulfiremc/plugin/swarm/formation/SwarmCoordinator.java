package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.behavior.api.BehaviorAPI;
import com.soulfiremc.plugin.behavior.controller.MovementHelper;
import com.soulfiremc.plugin.behavior.engineering.PortalTravelManager;
import com.soulfiremc.plugin.behavior.state.BehaviorMode;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.plugin.swarm.api.SwarmAPI;
import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;
import com.soulfiremc.plugin.swarm.state.SwarmRole;
import com.soulfiremc.plugin.swarm.state.SwarmState;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.math.EntityFinder;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;

/** O(1) Bot-local tick controller backed by the slow-path compiled N-tier tree. */
public final class SwarmCoordinator {
    public static final String FORMATION_OWNER_ID = "sf-swarm:formation";
    private static final long POSITION_PUBLISH_INTERVAL_NANOS = 100_000_000L;
    private static final double ARRIVAL_DISTANCE_SQUARED = 2.25D; // Charge-ring tolerance, not formation hysteresis.
    private static final double ENCIRCLEMENT_RADIUS = 3.15D;
    private static final int OPEN_ARC_PROBE_COUNT = 16;
    private static final int MAX_CHARGE_TARGET_LOST_TICKS = 200;
    private static final double MAX_ENCIRCLEMENT_RADIUS = 6.15D;
    private static final double MAX_HORIZONTAL_COORDINATE = 30_000_000.0D;
    private static final SwarmGlobalConfig GLOBAL = SwarmGlobalConfig.getInstance();

    private SwarmCoordinator() {
    }

    /** Called once per ready Bot tick from sf-core's serialized event bus. */
    public static void tick(BotContext context) {
        if (context == null || context.isClosed() || !CoreAPI.isEnabled()) {
            return;
        }

        final BotConnection bot;
        try {
            bot = context.connection();
        } catch (IllegalStateException closedDuringTick) {
            return;
        }
        var existingState = context.getAttachmentOrNull(SwarmState.class);
        if (bot.isDisconnecting()) {
            releaseFormation(context, existingState);
            return;
        }

        var configuration = GLOBAL.treeConfiguration();
        if (!configuration.active()) {
            stopInactiveState(context, existingState);
            return;
        }

        var minecraft = bot.minecraft();
        LocalPlayer player = minecraft == null ? null : minecraft.player;
        if (player == null || player.isRemoved()) {
            releaseFormation(context, existingState);
            return;
        }

        final SwarmState state;
        try {
            state = SwarmAPI.getState(context);
        } catch (IllegalStateException closedDuringTick) {
            return;
        }
        var nowNanos = System.nanoTime();
        var worldKey = state.worldKey(player.level().dimension());
        var botKey = state.normalizedBotName(context.getBotName());
        var publishedYaw = player.getYRot();
        if (GLOBAL.isCommanderKey(botKey)) {
            var velocity = player.getDeltaMovement();
            publishedYaw = GLOBAL.updateCommanderFormationYaw(
                botKey, player.getYRot(), velocity.x, velocity.z, player.isSprinting(), nowNanos);
            GLOBAL.observeCommanderFormationPositionNormalized(
                context.getBotName(), botKey, player.getX(), player.getY(), player.getZ(), publishedYaw,
                worldKey, player.getUUID(), nowNanos);
        }
        if (state.shouldPublishPosition(nowNanos, POSITION_PUBLISH_INTERVAL_NANOS)) {
            GLOBAL.observeBotPosition(context.getBotName(), player.getX(), player.getY(), player.getZ(),
                publishedYaw, worldKey, player.getUUID(), nowNanos);
        }

        var tree = GLOBAL.compiledTree();
        if (!GLOBAL.isCompiledTreeCurrent(tree)) {
            releaseFormation(context, state);
            return;
        }
        var newlyAssigned = false;
        if (state.treeGeneration() != tree.generation()) {
            var member = tree.membersByNormalizedName().get(botKey);
            if (member == null) {
                stopSwarmCommand(context, state);
                releaseFormation(context, state);
            }
            newlyAssigned = member != null && state.role() == SwarmRole.NONE;
            state.applyCompiledMember(member, tree.generation());
        }
        if (state.role() == SwarmRole.NONE) {
            releasePortalControlToBehavior(context, context.getAttachmentOrNull(BehaviorState.class));
            stopSwarmCommand(context, state);
            releaseFormation(context, state);
            state.clearAnchor();
            state.clearTarget();
            return;
        }

        BehaviorState behaviorState;
        try {
            behaviorState = BehaviorAPI.getState(context);
            behaviorState.setPortalMovementManagedBySwarm(true);
        } catch (IllegalStateException closedDuringTick) {
            releaseFormation(context, state);
            return;
        }
        var newSession = state.beginFormationSession(GLOBAL.formationSession());
        if (newSession || (newlyAssigned && !state.isCharging())) {
            stopSwarmCommand(context, state);
            behaviorState.stopBehavior();
            MovementHelper.clearInputIfOwned(context, behaviorState, ActionPriority.COMBAT_FOLLOW,
                "sf-behavior:movement");
        }
        if (state.isCharging()) {
            tickChargeFormation(context, state, player);
            state.clearAnchor();
            return;
        }

        var parentName = state.parentName();
        var parentKey = state.normalizedParentName();
        var visibleParent = parentName == null ? null
            : findVisibleParent(state, player, context.resourceLock().currentTick());

        var parentSnapshot = parentKey == null
            ? null : GLOBAL.latestPositionForNormalizedKey(parentKey, nowNanos);
        var portalEntryAllowed = portalEntryAllowed(
            state, behaviorState, tree, worldKey, nowNanos);
        var portalJourneyActive = behaviorState.portalPhase() != BehaviorState.PortalPhase.NONE
            || behaviorState.portalAbortExitTicks() > 0;
        var portalManagedMovement = parentKey != null || portalJourneyActive
            ? PortalTravelManager.tick(
                context,
                behaviorState,
                player,
                visibleParent,
                parentSnapshot == null ? null : parentSnapshot.worldKey(),
                parentSnapshot == null ? 0.0D : parentSnapshot.x(),
                parentSnapshot == null ? 0.0D : parentSnapshot.y(),
                parentSnapshot == null ? 0.0D : parentSnapshot.z(),
                parentSnapshot != null,
                portalEntryAllowed,
                state.slotIndex())
            : false;
        updatePortalTransitCompletion(state, tree, nowNanos);
        if (behaviorState.portalPhase() == BehaviorState.PortalPhase.APPROACHING
            && state.role() == SwarmRole.SOLDIER && state.portalTransitSession() == null) {
            acquirePortalTransitSession(state, behaviorState, worldKey, nowNanos);
        }
        discardAbortedPortalSession(state, behaviorState);
        if (portalManagedMovement) {
            if (behaviorState.portalPhase() == BehaviorState.PortalPhase.NONE) {
                state.clearPortalTransitSession();
            }
            state.clearAnchor();
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }
        if (behaviorState.portalPhase() == BehaviorState.PortalPhase.NONE) {
            state.clearPortalTransitSession();
        }

        if (parentName == null || parentKey == null
            || !resolveParentAnchor(state, player, worldKey, tree,
                context.resourceLock().currentTick(), nowNanos)) {
            state.clearAnchor();
            state.clearTarget();
            state.incrementTargetLostTicks();
            holdPosition(context, behaviorState);
            return;
        }

        // Only live, same-world entities supply velocity. Shared position snapshots have no
        // velocity or sprint field, so never extrapolate a stale snapshot.
        double leadX = 0.0D;
        double leadZ = 0.0D;
        boolean parentSprinting = false;
        if (visibleParent != null) {
            var velocity = visibleParent.getDeltaMovement();
            if (Double.isFinite(velocity.x) && Double.isFinite(velocity.z)) {
                leadX = velocity.x * 2.5D;
                leadZ = velocity.z * 2.5D;
            }
            parentSprinting = visibleParent.isSprinting();
        }
        var target = state.positionScratch();
        try {
            FormationSlotCalculator.toWorldPosition(
                state.offsetScratch().set(state.offsetRight(), state.offsetBack()),
                state.anchorX() + leadX,
                state.anchorY(),
                state.anchorZ() + leadZ,
                state.anchorYaw(),
                target);
        } catch (IllegalArgumentException invalidGeometry) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        var slotDx = target.x() - player.getX();
        var slotDz = target.z() - player.getZ();
        var slotDistanceSquared = slotDx * slotDx + slotDz * slotDz;
        var heightDifference = target.y() - player.getY();
        var inPosition = Math.abs(heightDifference) <= 3.5D
            && state.updateInPosition(slotDistanceSquared);
        if (Math.abs(heightDifference) > 3.5D) {
            // A vertically separated target directly above us is not a navigable direction.
            state.updateInPosition(Double.POSITIVE_INFINITY);
            if (slotDistanceSquared <= 0.45D * 0.45D) {
                state.setTarget(target.x(), target.y(), target.z());
                holdPosition(context, behaviorState);
                return;
            }
        }
        var tickScheduler = context.tickScheduler();
        if (inPosition || slotDistanceSquared < 1.8D * 1.8D) {
            state.resetCollisionAvoidance();
        } else if (!state.hasCollisionAvoidanceSample() || tickScheduler.isStaggeredTick(3)) {
            GLOBAL.collisionAvoidanceOffset(
                state.normalizedBotName(context.getBotName()), worldKey,
                player.getX(), player.getY(), player.getZ(),
                player.getYRot(), nowNanos, state.collisionAvoidanceScratch());
            state.updateCollisionAvoidance(
                state.collisionAvoidanceScratch().x(), state.collisionAvoidanceScratch().z());
        } else {
            state.decayCollisionAvoidance();
        }
        target.set(target.x() + state.collisionAvoidanceX(), target.y(), target.z() + state.collisionAvoidanceZ());

        if (Math.abs(target.x()) > MAX_HORIZONTAL_COORDINATE
            || Math.abs(target.z()) > MAX_HORIZONTAL_COORDINATE) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        state.setTarget(target.x(), target.y(), target.z());
        var distanceSquared = player.distanceToSqr(target.x(), target.y(), target.z());
        if (inPosition) {
            holdPosition(context, behaviorState);
            var rad = Math.toRadians(state.anchorYaw());
            MovementHelper.faceToward(context, player, player.getX() - Math.sin(rad), player.getEyeY(),
                player.getZ() + Math.cos(rad), behaviorState.rotationScratch(),
                ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
            return;
        }

        var sprint = (parentSprinting && slotDistanceSquared > 1.4D * 1.4D)
            || (slotDistanceSquared >= 4.5D * 4.5D && distanceSquared > 144.0D);
        // Steer horizontally: a large terrain height difference must not force the camera down
        // or cause us to walk in the wrong direction while the yaw is still catching up.
        var angle = MovementHelper.faceToward(context, player, target.x(), player.getEyeY(), target.z(),
            behaviorState.rotationScratch(), ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID,
            GLOBAL.formationTurnRateDegreesPerTick());
        if (Float.isFinite(angle) && angle > 45.0F * 45.0F) {
            holdPosition(context, behaviorState);
            return;
        }
        var accepted = Float.isFinite(angle) && MovementHelper.moveForward(context, behaviorState, player,
            sprint, player.horizontalCollision || shouldJumpStep(state, player)
                || (slotDistanceSquared > 1.7D * 1.7D && shouldJumpGap(state, player)),
            ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
        if (accepted) {
            state.markMovementActive();
        } else {
            state.takeMovementActive();
            // moveToward may have acquired rotation before a higher-priority movement lock
            // rejected the step; clean up any actual formation-owned lease regardless of the bit.
            MovementHelper.clearInputIfOwned(
                context, behaviorState, ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
        }
    }

    /** Conservative one-block step probe; unknown chunks, fluids and obstructed headroom fail closed. */
    private static boolean shouldJumpStep(SwarmState state, LocalPlayer player) {
        if (!player.onGround() || !(player.level() instanceof ClientLevel level)) {
            return false;
        }
        var yaw = Math.toRadians(player.getYRot());
        var x = (int) Math.floor(player.getX() - Math.sin(yaw) * 0.65D);
        var y = (int) Math.floor(player.getY());
        var z = (int) Math.floor(player.getZ() + Math.cos(yaw) * 0.65D);
        var probe = state.terrainProbeScratch();
        probe.set(x, y, z);
        if (!level.isLoaded(probe)) {
            return false;
        }
        var obstacle = level.getBlockState(probe);
        if (!obstacle.getFluidState().isEmpty() || obstacle.getCollisionShape(level, probe).isEmpty()) {
            return false;
        }
        for (int offset = 1; offset <= 2; offset++) {
            probe.set(x, y + offset, z);
            if (!level.isLoaded(probe)) {
                return false;
            }
            var block = level.getBlockState(probe);
            if (!block.getFluidState().isEmpty() || !block.getCollisionShape(level, probe).isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Detect only a single empty block with a full, dry landing and clear headroom.
     * MovementHelper still performs its own hazard check and may veto the jump.
     */
    private static boolean shouldJumpGap(SwarmState state, LocalPlayer player) {
        if (!player.onGround() || !(player.level() instanceof ClientLevel level)) {
            return false;
        }
        var yaw = Math.toRadians(player.getYRot());
        var dx = -Math.sin(yaw);
        var dz = Math.cos(yaw);
        var gapX = (int) Math.floor(player.getX() + dx * 0.7D);
        var gapZ = (int) Math.floor(player.getZ() + dz * 0.7D);
        var landX = (int) Math.floor(player.getX() + dx * 1.7D);
        var landZ = (int) Math.floor(player.getZ() + dz * 1.7D);
        var currentX = (int) Math.floor(player.getX());
        var currentZ = (int) Math.floor(player.getZ());
        if ((gapX == currentX && gapZ == currentZ) || (gapX == landX && gapZ == landZ)) {
            return false;
        }
        var y = (int) Math.floor(player.getY());
        var probe = state.terrainProbeScratch();
        probe.set(gapX, y - 1, gapZ);
        if (!level.isLoaded(probe) || !level.getBlockState(probe).isAir()) {
            return false;
        }
        probe.set(landX, y - 1, landZ);
        if (!level.isLoaded(probe)) {
            return false;
        }
        var floor = level.getBlockState(probe);
        if (!floor.getFluidState().isEmpty() || !Block.isShapeFullBlock(floor.getCollisionShape(level, probe))) {
            return false;
        }
        for (int offset = 0; offset <= 2; offset++) {
            probe.set(gapX, y + offset, gapZ);
            if (!isClearTerrain(level, probe)) {
                return false;
            }
            probe.set(landX, y + offset, landZ);
            if (!isClearTerrain(level, probe)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isClearTerrain(ClientLevel level, BlockPos.MutableBlockPos probe) {
        if (!level.isLoaded(probe)) {
            return false;
        }
        var block = level.getBlockState(probe);
        return block.getFluidState().isEmpty() && block.getCollisionShape(level, probe).isEmpty();
    }

    private static void holdPosition(BotContext context, BehaviorState state) {
        MovementHelper.setInput(context, state, false, false, false, false, false, false, false,
            ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
    }

    /** Acquires the shared source-door session and gates later two-soldier waves on prior arrivals. */
    private static boolean portalEntryAllowed(
        SwarmState swarmState,
        BehaviorState behaviorState,
        SwarmTreeCompiler.CompiledTree tree,
        String currentWorldKey,
        long nowNanos
    ) {
        if (swarmState.role() != SwarmRole.SOLDIER
            || behaviorState.portalPhase() != BehaviorState.PortalPhase.APPROACHING
            || swarmState.slotIndex() < 0) {
            return true;
        }
        var portal = behaviorState.targetPortalPos();
        var parentKey = swarmState.normalizedParentName();
        if (portal == null || parentKey == null) {
            return true;
        }
        var sourceWorldKey = behaviorState.lastKnownDimensionString();
        if (sourceWorldKey == null) {
            sourceWorldKey = currentWorldKey;
        }
        var session = swarmState.portalTransitSession();
        if (session == null || session.isCompleted()
            || !session.matches(parentKey, sourceWorldKey)) {
            session = PortalTransitQueue.acquire(
                parentKey, sourceWorldKey, portal.asLong(), Math.max(1, swarmState.squadSize()), nowNanos);
            swarmState.setPortalTransitSession(session);
        }
        if (session == null) {
            // A malformed roster must not permanently deadlock a Bot at a portal queue.
            return true;
        }
        if (portal.asLong() != session.portalPosition()) {
            behaviorState.setTargetPortalPosition(BlockPos.of(session.portalPosition()));
        }

        var waveStart = PortalTransitQueue.firstSoldierIndexInWave(swarmState.slotIndex());
        if (waveStart == 0) {
            return true;
        }
        var priorMemberCount = 0;
        var members = tree.members();
        for (var memberIndex = 0; memberIndex < members.size(); memberIndex++) {
            var member = members.get(memberIndex);
            if (!member.normalizedParentName().equals(parentKey) || member.siblingIndex() >= waveStart) {
                continue;
            }
            priorMemberCount++;
            if (!hasTransitedPortalSession(member, session, nowNanos)) {
                return false;
            }
        }
        return PortalTransitQueue.mayEnter(
            swarmState.slotIndex(), priorMemberCount == waveStart);
    }

    private static void acquirePortalTransitSession(
        SwarmState swarmState,
        BehaviorState behaviorState,
        String currentWorldKey,
        long nowNanos
    ) {
        var portal = behaviorState.targetPortalPos();
        var parentKey = swarmState.normalizedParentName();
        if (portal == null || parentKey == null || swarmState.role() != SwarmRole.SOLDIER) {
            return;
        }
        var sourceWorldKey = behaviorState.lastKnownDimensionString();
        if (sourceWorldKey == null) {
            sourceWorldKey = currentWorldKey;
        }
        var session = PortalTransitQueue.acquire(
            parentKey, sourceWorldKey, portal.asLong(), Math.max(1, swarmState.squadSize()), nowNanos);
        swarmState.setPortalTransitSession(session);
    }

    /** Makes a failed source-world attempt reusable instead of pinning the squad to a stale door. */
    private static void discardAbortedPortalSession(
        SwarmState swarmState,
        BehaviorState behaviorState
    ) {
        var session = swarmState.portalTransitSession();
        var currentDimension = behaviorState.lastKnownDimensionString();
        if (session != null && behaviorState.portalPhase() == BehaviorState.PortalPhase.NONE
            && currentDimension != null && currentDimension.equals(session.sourceDimensionKey())) {
            session.markCompleted();
            swarmState.clearPortalTransitSession();
        }
    }

    private static void updatePortalTransitCompletion(
        SwarmState swarmState,
        SwarmTreeCompiler.CompiledTree tree,
        long nowNanos
    ) {
        var session = swarmState.portalTransitSession();
        var parentKey = swarmState.normalizedParentName();
        if (session == null || session.isCompleted() || parentKey == null) {
            return;
        }
        var observedMembers = 0;
        var members = tree.members();
        for (var memberIndex = 0; memberIndex < members.size(); memberIndex++) {
            var member = members.get(memberIndex);
            if (!member.normalizedParentName().equals(parentKey)) {
                continue;
            }
            observedMembers++;
            if (!hasTransitedPortalSession(member, session, nowNanos)) {
                return;
            }
        }
        if (observedMembers > 0) {
            session.markCompleted();
        }
    }

    private static boolean hasTransitedPortalSession(
        SwarmTreeCompiler.CompiledMember member,
        PortalTransitQueue.Session session,
        long nowNanos
    ) {
        var snapshot = GLOBAL.latestPositionForNormalizedKey(member.normalizedName(), nowNanos);
        if (snapshot != null && snapshot.updatedAtNanos() >= session.startedAtNanos()
            && !snapshot.worldKey().equals(session.sourceDimensionKey())) {
            return true;
        }
        return !CoreAPI.botContextManager().isBotNameOnline(member.botName());
    }

    /** Releases any formation-owned movement/rotation lease, even if movement was preempted. */
    public static void releaseFormation(BotContext context, SwarmState state) {
        if (context == null || context.isClosed()) {
            return;
        }
        if (state != null) {
            state.takeMovementActive();
        }
        var behaviorState = context.getAttachmentOrNull(BehaviorState.class);
        MovementHelper.clearInputIfOwned(
            context, behaviorState, ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
    }

    /** Stops only a combat behavior that this swarm explicitly launched for the Bot. */
    public static void stopSwarmCommand(BotContext context, SwarmState state) {
        if (state == null) {
            return;
        }
        var targetName = state.swarmChargeTarget();
        if (!state.takeSwarmCharge() || context == null || context.isClosed()) {
            return;
        }
        var behaviorState = context.getAttachmentOrNull(BehaviorState.class);
        if (behaviorState != null && behaviorState.mode() == BehaviorMode.ATTACK
            && targetName != null && targetName.equalsIgnoreCase(behaviorState.targetName())) {
            behaviorState.stopBehavior();
        }
    }

    /** Releases swarm portal ownership during shutdown and lets behavior resume any follow journey. */
    public static void releasePortalControl(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        releasePortalControlToBehavior(context, context.getAttachmentOrNull(BehaviorState.class));
    }

    /** Hands a live follow journey back to behavior; otherwise cancels a swarm-only portal lease. */
    private static void releasePortalControlToBehavior(BotContext context, BehaviorState behaviorState) {
        if (behaviorState == null) {
            return;
        }
        behaviorState.setPortalMovementManagedBySwarm(false);
        if (behaviorState.mode() == BehaviorMode.FOLLOW
            || (behaviorState.portalPhase() == BehaviorState.PortalPhase.NONE
                && behaviorState.portalAbortExitTicks() <= 0)) {
            return;
        }
        MovementHelper.stopMovement(context, behaviorState);
        behaviorState.resetPortalTravelContext(false);
        MovementHelper.releasePortalMovement(context);
    }

    private static void stopInactiveState(BotContext context, SwarmState state) {
        if (state == null) {
            return;
        }
        if (context != null && !context.isClosed()) {
            releasePortalControlToBehavior(context, context.getAttachmentOrNull(BehaviorState.class));
        }
        stopSwarmCommand(context, state);
        releaseFormation(context, state);
        state.clearAssignment(Long.MIN_VALUE);
        state.clearAnchor();
        state.clearTarget();
    }

    /** Keeps swarm-charging Bots on a checked ring; blocked slots are remapped onto a clear approach arc. */
    private static void tickChargeFormation(BotContext context, SwarmState state, LocalPlayer player) {
        var targetName = state.swarmChargeTarget();
        Entity target = state.isSurroundOnly()
            ? findSurroundTarget(state, player, context.resourceLock().currentTick())
            : targetName == null ? null : EntityFinder.findOnlinePlayerOrNull(player, targetName);
        if (target == null || target == player || target.level() != player.level()
            || target.isRemoved() || !target.isAlive()) {
            state.clearTarget();
            if (state.isSurroundOnly()) {
                holdPosition(context, context.getAttachmentOrNull(BehaviorState.class));
            } else {
                releaseFormation(context, state);
                if (state.incrementTargetLostTicks() >= MAX_CHARGE_TARGET_LOST_TICKS) {
                    stopSwarmCommand(context, state);
                }
            }
            return;
        }
        if (!(player.level() instanceof ClientLevel level)) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        var memberCount = Math.max(1, state.chargeSlotCount());
        var slotIndex = Math.max(0, Math.min(memberCount - 1, state.chargeSlotIndex()));
        var position = state.positionScratch();
        try {
            FormationSlotCalculator.calculateEncirclementPosition(
                target.getX(), target.getY(), target.getZ(), slotIndex, memberCount,
                ENCIRCLEMENT_RADIUS, position);
        } catch (IllegalArgumentException invalidTargetPosition) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        if (!isStandableFormationSlot(level, state, position.x(), position.y(), position.z())
            && !findOpenArcFormationSlot(level, state, player, target, slotIndex, memberCount, position)) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        state.setTarget(position.x(), position.y(), position.z());
        var distanceSquared = player.distanceToSqr(position.x(), position.y(), position.z());
        if (!Double.isFinite(distanceSquared) || distanceSquared <= ARRIVAL_DISTANCE_SQUARED) {
            if (state.isSurroundOnly()) {
                holdPosition(context, context.getAttachmentOrNull(BehaviorState.class));
            } else {
                releaseFormation(context, state);
            }
            return;
        }

        BehaviorState behaviorState;
        try {
            behaviorState = BehaviorAPI.getState(context);
        } catch (IllegalStateException closedDuringTick) {
            releaseFormation(context, state);
            return;
        }
        var accepted = MovementHelper.moveToward(
            context,
            behaviorState,
            player,
            position.x(),
            position.y(),
            position.z(),
            distanceSquared > 144.0D,
            behaviorState.rotationScratch(),
            GLOBAL.formationTurnRateDegreesPerTick(),
            ActionPriority.SWARM_FORMATION,
            FORMATION_OWNER_ID);
        if (accepted) {
            state.markMovementActive();
        } else {
            state.takeMovementActive();
            MovementHelper.clearInputIfOwned(
                context, behaviorState, ActionPriority.SWARM_FORMATION, FORMATION_OWNER_ID);
        }
    }

    /** Resolve a unique visible target; duplicate names are ambiguous and therefore fail closed. */
    private static Entity findSurroundTarget(SwarmState state, LocalPlayer self, long currentTick) {
        var cached = state.surroundEntity();
        if (cached != null && cached != self && cached.level() == self.level()
            && !cached.isRemoved() && cached.isAlive()) {
            return cached;
        }
        state.setSurroundEntity(null);
        if (!(self.level() instanceof ClientLevel level) || !state.shouldLookupSurroundTarget(currentTick)) {
            return null;
        }
        var requestedName = state.swarmChargeTarget();
        if (requestedName == null) {
            return null;
        }
        Entity found = null;
        for (Entity candidate : level.entitiesForRendering()) {
            if (candidate == self || candidate.isRemoved() || !candidate.isAlive()
                || candidate.level() != level || !candidate.getName().getString().equalsIgnoreCase(requestedName)) {
                continue;
            }
            if (found != null) {
                return null;
            }
            found = candidate;
        }
        state.setSurroundEntity(found);
        return found;
    }

    private static boolean findOpenArcFormationSlot(
        ClientLevel level,
        SwarmState state,
        LocalPlayer player,
        Entity target,
        int slotIndex,
        int memberCount,
        FormationSlotCalculator.MutablePosition output
    ) {
        var towardX = player.getX() - target.getX();
        var towardZ = player.getZ() - target.getZ();
        if (towardX * towardX + towardZ * towardZ <= 1.0E-12D) {
            var targetYaw = Math.toRadians(target.getYRot());
            towardX = -Math.sin(targetYaw);
            towardZ = Math.cos(targetYaw);
        }
        if (!Double.isFinite(towardX) || !Double.isFinite(towardZ)) {
            return false;
        }

        var probeCount = Math.min(OPEN_ARC_PROBE_COUNT, Math.max(8, memberCount));
        var preferredProbe = Math.min(probeCount - 1,
            (int) (((slotIndex + 0.5D) * probeCount) / memberCount));
        for (var radiusStep = 0; radiusStep <= 3; radiusStep++) {
            var radius = ENCIRCLEMENT_RADIUS + radiusStep;
            if (radius > MAX_ENCIRCLEMENT_RADIUS) {
                break;
            }
            for (var probe = 0; probe < probeCount; probe++) {
                final int candidateIndex;
                if (probe == 0) {
                    candidateIndex = preferredProbe;
                } else {
                    var distance = (probe + 1) / 2;
                    var signedOffset = (probe & 1) == 1 ? -distance : distance;
                    candidateIndex = Math.floorMod(preferredProbe + signedOffset, probeCount);
                }
                FormationSlotCalculator.calculateOpenHemispherePosition(
                    target.getX(), target.getY(), target.getZ(), towardX, towardZ,
                    candidateIndex, probeCount, radius, output);
                if (isStandableFormationSlot(level, state, output.x(), output.y(), output.z())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Checks chunk availability before reading feet, head, or support terrain for a ring slot. */
    private static boolean isStandableFormationSlot(
        ClientLevel level,
        SwarmState state,
        double x,
        double y,
        double z
    ) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
            || Math.abs(x) > MAX_HORIZONTAL_COORDINATE || Math.abs(z) > MAX_HORIZONTAL_COORDINATE
            || y < -2_048.0D || y > 30_000.0D) {
            return false;
        }
        var blockX = (int) Math.floor(x);
        var blockY = (int) Math.floor(y);
        var blockZ = (int) Math.floor(z);
        BlockPos.MutableBlockPos probe = state.terrainProbeScratch();

        probe.set(blockX, blockY, blockZ);
        if (!level.isLoaded(probe)) {
            return false;
        }
        var feet = level.getBlockState(probe);
        if (!feet.getFluidState().isEmpty() || !feet.getCollisionShape(level, probe).isEmpty()) {
            return false;
        }

        probe.set(blockX, blockY + 1, blockZ);
        if (!level.isLoaded(probe)) {
            return false;
        }
        var head = level.getBlockState(probe);
        if (!head.getFluidState().isEmpty() || !head.getCollisionShape(level, probe).isEmpty()) {
            return false;
        }

        probe.set(blockX, blockY - 1, blockZ);
        if (!level.isLoaded(probe)) {
            return false;
        }
        var support = level.getBlockState(probe);
        return support.getFluidState().isEmpty() && !support.getCollisionShape(level, probe).isEmpty();
    }

    private static boolean resolveParentAnchor(
        SwarmState state,
        LocalPlayer player,
        String worldKey,
        SwarmTreeCompiler.CompiledTree tree,
        long currentTick,
        long nowNanos
    ) {
        var snapshot = GLOBAL.positionForNormalizedKey(state.normalizedParentName(), worldKey, nowNanos);
        if (snapshot != null && snapshot.playerUuid() != null) {
            state.setParentPlayerUuid(snapshot.playerUuid());
        }
        var parent = findVisibleParent(state, player, currentTick);
        if (parent != null) {
            final float smoothedYaw;
            if (state.normalizedParentName().equals(tree.commanderKey())) {
                var velocity = parent.getDeltaMovement();
                smoothedYaw = GLOBAL.updateCommanderFormationYaw(
                    state.normalizedParentName(), parent.getYRot(), velocity.x, velocity.z,
                    parent.isSprinting(), nowNanos);
                GLOBAL.observeCommanderFormationPositionNormalized(
                    state.parentName(), state.normalizedParentName(),
                    parent.getX(), parent.getY(), parent.getZ(), smoothedYaw,
                    worldKey, parent.getUUID(), nowNanos);
            } else {
                smoothedYaw = GLOBAL.smoothedYawForNormalizedKey(
                    state.normalizedParentName(), parent.getYRot(), nowNanos);
            }
            state.setAnchor(parent.getX(), parent.getY(), parent.getZ(), smoothedYaw);
            return state.hasAnchor();
        }

        if (snapshot == null) {
            state.clearAnchor();
            return false;
        }
        state.setAnchor(snapshot.x(), snapshot.y(), snapshot.z(), snapshot.yaw());
        return state.hasAnchor();
    }

    private static Player findVisibleParent(SwarmState state, LocalPlayer self, long currentTick) {
        var cachedUuid = state.parentPlayerUuid();
        if (cachedUuid != null && self.level() instanceof ClientLevel clientLevel) {
            var cached = clientLevel.getPlayerByUUID(cachedUuid);
            if (isValidParent(cached, self)) {
                return cached;
            }
            state.clearParentPlayerUuid();
        }
        if (!state.shouldLookupParentByName(currentTick)) {
            return null;
        }
        var visible = EntityFinder.findOnlinePlayerOrNull(self, state.parentName());
        if (!isValidParent(visible, self)) {
            return null;
        }
        state.setParentPlayerUuid(visible.getUUID());
        return visible;
    }

    private static boolean isValidParent(Player target, LocalPlayer self) {
        return target != null && target != self && target.level() == self.level()
            && !target.isRemoved() && target.isAlive() && target.getHealth() > 0.0F && !target.isSpectator();
    }
}
