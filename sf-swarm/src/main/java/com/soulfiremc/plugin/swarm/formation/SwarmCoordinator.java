package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.behavior.api.BehaviorAPI;
import com.soulfiremc.plugin.behavior.controller.MovementHelper;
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
import net.minecraft.world.entity.player.Player;

/** O(1) Bot-local tick controller backed by the slow-path compiled N-tier tree. */
public final class SwarmCoordinator {
    public static final String FORMATION_OWNER_ID = "sf-swarm:formation";
    private static final long POSITION_PUBLISH_INTERVAL_NANOS = 100_000_000L;
    private static final double ARRIVAL_DISTANCE_SQUARED = 2.25D;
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
        if (state.treeGeneration() != tree.generation()) {
            var member = tree.membersByNormalizedName().get(botKey);
            if (member == null) {
                stopSwarmCommand(context, state);
                releaseFormation(context, state);
            }
            state.applyCompiledMember(member, tree.generation());
        }
        if (state.role() == SwarmRole.NONE) {
            stopSwarmCommand(context, state);
            releaseFormation(context, state);
            state.clearAnchor();
            state.clearTarget();
            return;
        }
        if (state.isCharging()) {
            releaseFormation(context, state);
            state.clearAnchor();
            return;
        }

        var parentName = state.parentName();
        var parentKey = state.normalizedParentName();
        if (parentName == null || parentKey == null
            || !resolveParentAnchor(state, player, worldKey, tree,
                context.resourceLock().currentTick(), nowNanos)) {
            state.clearAnchor();
            state.clearTarget();
            state.incrementTargetLostTicks();
            releaseFormation(context, state);
            return;
        }

        var target = state.positionScratch();
        try {
            FormationSlotCalculator.toWorldPosition(
                state.offsetScratch().set(state.offsetRight(), state.offsetBack()),
                state.anchorX(),
                state.anchorY(),
                state.anchorZ(),
                state.anchorYaw(),
                target);
        } catch (IllegalArgumentException invalidGeometry) {
            state.clearTarget();
            releaseFormation(context, state);
            return;
        }

        var tickScheduler = context.tickScheduler();
        if (!state.hasCollisionAvoidanceSample() || tickScheduler.isStaggeredTick(3)) {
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
        BehaviorState behaviorState;
        try {
            behaviorState = BehaviorAPI.getState(context);
        } catch (IllegalStateException closedDuringTick) {
            releaseFormation(context, state);
            return;
        }
        if (distanceSquared <= ARRIVAL_DISTANCE_SQUARED) {
            releaseFormation(context, state);
            return;
        }

        var accepted = MovementHelper.moveToward(
            context,
            behaviorState,
            player,
            target.x(),
            target.y(),
            target.z(),
            distanceSquared > 144.0D,
            behaviorState.rotationScratch(),
            GLOBAL.formationTurnRateDegreesPerTick(),
            ActionPriority.SWARM_FORMATION,
            FORMATION_OWNER_ID);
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

    private static void stopInactiveState(BotContext context, SwarmState state) {
        if (state == null) {
            return;
        }
        stopSwarmCommand(context, state);
        releaseFormation(context, state);
        state.clearAssignment(Long.MIN_VALUE);
        state.clearAnchor();
        state.clearTarget();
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
