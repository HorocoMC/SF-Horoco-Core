package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.context.BotContext;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Protects a named player, engaging nearby hostiles before returning to guard-follow behavior. */
public final class GuardController {
    private static final int MAX_TARGET_LOST_TICKS = 200;
    private static final double FOLLOW_STOP_DISTANCE = 2.5D;

    private GuardController() {
    }

    public static void tick(BotContext context, BehaviorState state, LocalPlayer player) {
        var targetName = state.targetName();
        Player protectedPlayer = BehaviorTargetFinder.find(context, state, player, targetName);
        if (protectedPlayer == null || protectedPlayer == player
            || protectedPlayer.level() != player.level()) {
            state.setGuardThreatEntityId(-1);
            MovementHelper.clearInput(context, state);
            if (state.incrementTargetLostTicks() >= MAX_TARGET_LOST_TICKS) {
                state.stopBehavior();
            }
            return;
        }
        state.resetTargetLostTicks();

        if (!(player.level() instanceof ClientLevel level)) {
            MovementHelper.clearInput(context, state);
            return;
        }

        var radius = state.guardRadius();
        var radiusSquared = radius * radius;
        LivingEntity nearestThreat = findCachedThreat(
            level, state.guardThreatEntityId(), player, protectedPlayer, radiusSquared);
        var shouldRescan = state.shouldScanGuardThreats(
            context.tickScheduler().isStaggeredTick(3));
        if (shouldRescan) {
            nearestThreat = null;
            var nearestDistanceSquared = Double.POSITIVE_INFINITY;
            for (Entity entity : level.entitiesForRendering()) {
                if (!(entity instanceof LivingEntity candidate)
                    || candidate == player
                    || candidate == protectedPlayer
                    || candidate.isRemoved()
                    || !candidate.isAlive()
                    || candidate.level() != player.level()
                    || !isThreat(player, protectedPlayer, candidate)) {
                    continue;
                }

                var protectedDistanceSquared = candidate.distanceToSqr(protectedPlayer);
                if (protectedDistanceSquared > radiusSquared) {
                    continue;
                }
                if (protectedDistanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = protectedDistanceSquared;
                    nearestThreat = candidate;
                }
            }
            state.setGuardThreatEntityId(nearestThreat == null ? -1 : nearestThreat.getId());
        } else if (nearestThreat == null && state.guardThreatEntityId() >= 0) {
            state.setGuardThreatEntityId(-1);
        }

        if (nearestThreat != null) {
            CombatController.engageThreat(context, state, player, nearestThreat);
            return;
        }

        var followDistanceSquared = player.distanceToSqr(protectedPlayer);
        MovementHelper.faceTowardEntity(context, state, player, protectedPlayer, state.rotationScratch());
        if (followDistanceSquared <= FOLLOW_STOP_DISTANCE * FOLLOW_STOP_DISTANCE) {
            MovementHelper.clearInput(context, state);
            return;
        }

        var sprintDistance = FOLLOW_STOP_DISTANCE + 8.0D;
        MovementHelper.moveForward(
            context, state, player,
            followDistanceSquared > sprintDistance * sprintDistance,
            player.horizontalCollision);
    }

    private static LivingEntity findCachedThreat(
        ClientLevel level,
        int entityId,
        LocalPlayer self,
        Player protectedPlayer,
        double radiusSquared
    ) {
        if (entityId < 0) {
            return null;
        }
        var resolved = level.getEntity(entityId);
        if (!(resolved instanceof LivingEntity entity)) {
            return null;
        }
        if (entity == self || entity == protectedPlayer || entity.isRemoved() || !entity.isAlive()
            || entity.level() != self.level() || !isThreat(self, protectedPlayer, entity)
            || entity.distanceToSqr(protectedPlayer) > radiusSquared) {
            return null;
        }
        return entity;
    }

    private static boolean isThreat(LocalPlayer self, Player protectedPlayer, LivingEntity candidate) {
        if (candidate instanceof Player other) {
            // A player not registered as one of our own SoulFire Bots is a guardable threat.
            return other != self
                && other != protectedPlayer
                && !CombatController.isFriendlyBot(self, other);
        }
        if (candidate instanceof Enemy) {
            return true;
        }
        return candidate instanceof Mob mob && mob.isAggressive();
    }
}
