package com.soulfiremc.plugin.behavior.survival;

import com.soulfiremc.plugin.behavior.controller.MovementHelper;
import com.soulfiremc.plugin.behavior.state.BehaviorMode;
import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.ActionPriority;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotResourceLock;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;

/** Threat-aware offhand shield use with projectile prediction and a single-tick attack weave. */
public final class AutoShieldController {
    private static final String OWNER_ID = "sf-behavior:auto-shield";
    private static final double ENTITY_THREAT_RADIUS_SQUARED = 5.0D * 5.0D;
    private static final double PROJECTILE_THREAT_RADIUS_SQUARED = 30.0D * 30.0D;
    private static final double PROJECTILE_COLLISION_RADIUS = 1.35D;
    private static final double PROJECTILE_COLLISION_RADIUS_SQUARED = PROJECTILE_COLLISION_RADIUS * PROJECTILE_COLLISION_RADIUS;
    private static final double MIN_PROJECTILE_SPEED_SQUARED = 1.0E-4D;
    private static final int MAX_PROJECTILE_TICKS_TO_IMPACT = 24;
    private static final int SEGMENT_DISTANCE_ITERATIONS = 8;
    private static final double MIN_FACING_DOT_COSINE_SQUARED = 0.25D;
    private static final double AXE_FACING_DOT_COSINE_SQUARED = 0.04D;

    private AutoShieldController() {
    }

    /**
     * Updates defensive use state. A true result means shield use currently holds the main-hand
     * action; CombatController may explicitly preempt it for a charged attack.
     */
    public static boolean tick(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || context.isClosed() || state == null || state.isDisposed() || player == null) {
            return false;
        }

        var releaseWindow = state.consumeShieldReleaseTick();
        var combatMode = state.mode() == BehaviorMode.ATTACK || state.mode() == BehaviorMode.GUARD;
        state.setShieldAttackWindowOpen(releaseWindow && combatMode);
        if (releaseWindow) {
            stopBlocking(context, state, player);
            return false;
        }

        if (state.isEatingNow() || state.isEatingSwapPending() || state.isEatingRestorePending()
            || state.isOffhandSwapPending()
            || !player.getOffhandItem().is(Items.SHIELD)
            || !EquipmentDurability.meetsMinimum(
                player.getOffhandItem(), EquipmentDurability.MIN_SHIELD_REMAINING_DURABILITY)
            || player.getCooldowns().isOnCooldown(player.getOffhandItem())) {
            stopBlocking(context, state, player);
            return false;
        }

        if (!state.shouldScanShieldThreats(context.tickScheduler())) {
            if (state.isShieldBlocking() && player.isUsingItem()
                && player.getUsedItemHand() == InteractionHand.OFF_HAND) {
                return startOrRenewBlocking(context, state, player);
            }
            if (state.isShieldBlocking()) {
                stopBlocking(context, state, player);
            }
            return false;
        }

        var threat = findThreat(player);
        if (threat == null) {
            stopBlocking(context, state, player);
            return false;
        }

        MovementHelper.faceTowardEntity(
            context,
            state,
            player,
            threat,
            state.rotationScratch(),
            ActionPriority.SHIELD_BLOCK,
            OWNER_ID);
        return startOrRenewBlocking(context, state, player);
    }

    /** Releases an active offhand shield without disturbing a main-hand item use. */
    public static void stopBlocking(BotContext context, BehaviorState state, LocalPlayer player) {
        if (context == null || state == null) {
            return;
        }
        var lock = context.resourceLock();
        var bot = context.isClosed() ? null : context.connection();
        var minecraft = bot == null ? null : bot.minecraft();
        var gameMode = minecraft == null ? null : minecraft.gameMode;
        var usingOffhandShield = player != null
            && player.isUsingItem()
            && player.getUsedItemHand() == InteractionHand.OFF_HAND
            && player.getOffhandItem().is(Items.SHIELD);

        if (state.isShieldBlocking() || usingOffhandShield) {
            if (player != null && gameMode != null && usingOffhandShield) {
                gameMode.releaseUsingItem(player);
            }
            if (minecraft != null && minecraft.options != null && minecraft.options.keyUse != null
                && state.isShieldBlocking()) {
                minecraft.options.keyUse.setDown(state.previousShieldUseKeyDown());
            }
        }
        state.setShieldBlocking(false, false);
        lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
        lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
        lock.release(BotResourceLock.ResourceType.ROTATION, OWNER_ID);
    }

    /** Returns true when an incoming fireball intersects the Bot's predicted collision box. */
    public static boolean hasIncomingFireball(LocalPlayer player) {
        if (player == null || !(player.level() instanceof ClientLevel level)) {
            return false;
        }
        for (Entity entity : level.entitiesForRendering()) {
            if (isFireball(entity) && entity.distanceToSqr(player) <= PROJECTILE_THREAT_RADIUS_SQUARED
                && projectileTrajectoryIntersects(entity, player.getBoundingBox())) {
                return true;
            }
        }
        return false;
    }

    private static boolean startOrRenewBlocking(BotContext context, BehaviorState state, LocalPlayer player) {
        var lock = context.resourceLock();
        if (!acquireShieldResources(lock)) {
            stopBlocking(context, state, player);
            return false;
        }

        var bot = context.connection();
        var minecraft = bot.minecraft();
        var gameMode = minecraft == null ? null : minecraft.gameMode;
        var options = minecraft == null ? null : minecraft.options;
        if (gameMode == null || options == null || options.keyUse == null) {
            stopBlocking(context, state, player);
            return false;
        }

        if (state.isShieldBlocking()) {
            var usingShield = player.isUsingItem()
                && player.getUsedItemHand() == InteractionHand.OFF_HAND;
            if (usingShield) {
                options.keyUse.setDown(true);
                return true;
            }
            options.keyUse.setDown(state.previousShieldUseKeyDown());
            state.setShieldBlocking(false, false);
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
            if (!acquireShieldResources(lock)) {
                return false;
            }
        }

        if (player.isUsingItem() && player.getUsedItemHand() != InteractionHand.OFF_HAND) {
            gameMode.releaseUsingItem(player);
        }
        var previousUseKeyDown = options.keyUse.isDown();
        gameMode.useItem(player, InteractionHand.OFF_HAND);
        if (!player.isUsingItem() || player.getUsedItemHand() != InteractionHand.OFF_HAND) {
            lock.release(BotResourceLock.ResourceType.MAIN_HAND_ACTION, OWNER_ID);
            lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
            return false;
        }

        state.setShieldBlocking(true, previousUseKeyDown);
        options.keyUse.setDown(true);
        return true;
    }

    private static boolean acquireShieldResources(BotResourceLock lock) {
        if (!lock.tryAcquire(
            BotResourceLock.ResourceType.OFFHAND_SLOT,
            OWNER_ID,
            ActionPriority.SHIELD_BLOCK)) {
            return false;
        }
        if (!lock.tryAcquire(
            BotResourceLock.ResourceType.MAIN_HAND_ACTION,
            OWNER_ID,
            ActionPriority.SHIELD_BLOCK)) {
            lock.release(BotResourceLock.ResourceType.OFFHAND_SLOT, OWNER_ID);
            return false;
        }
        return true;
    }

    private static Entity findThreat(LocalPlayer player) {
        if (!(player.level() instanceof ClientLevel level)) {
            return null;
        }
        Entity closestThreat = null;
        var bestScore = Double.POSITIVE_INFINITY;
        for (Entity entity : level.entitiesForRendering()) {
            if (entity == null || entity == player || entity.isRemoved()) {
                continue;
            }
            var distanceSquared = entity.distanceToSqr(player);
            if (distanceSquared <= ENTITY_THREAT_RADIUS_SQUARED
                && entity instanceof LivingEntity living
                && isHostileFacingPlayer(living, player)) {
                if (distanceSquared < bestScore) {
                    bestScore = distanceSquared;
                    closestThreat = entity;
                }
                continue;
            }
            if ((entity instanceof AbstractArrow || isFireball(entity))
                && distanceSquared <= PROJECTILE_THREAT_RADIUS_SQUARED
                && projectileTrajectoryIntersects(entity, player.getBoundingBox())) {
                var score = distanceSquared * 0.25D;
                if (score < bestScore) {
                    bestScore = score;
                    closestThreat = entity;
                }
            }
        }
        return closestThreat;
    }

    private static boolean isFireball(Entity entity) {
        var type = entity.getType();
        return type == EntityTypes.FIREBALL
            || type == EntityTypes.SMALL_FIREBALL
            || type == EntityTypes.DRAGON_FIREBALL;
    }

    private static boolean isHostileFacingPlayer(LivingEntity threat, LocalPlayer player) {
        if (threat instanceof Creeper creeper && (creeper.isIgnited() || creeper.getSwellDir() > 0)) {
            return true;
        }
        if (threat instanceof Player other) {
            if (other == player || isFriendlyBot(other)) {
                return false;
            }
        } else if (!(threat instanceof Enemy) && !(threat instanceof Mob mob && mob.isAggressive())) {
            return false;
        }

        if (threat instanceof Mob mob && mob.getTarget() == player) {
            return true;
        }
        var look = threat.getLookAngle();
        var dx = player.getX() - threat.getX();
        var dy = player.getEyeY() - threat.getEyeY();
        var dz = player.getZ() - threat.getZ();
        var distanceSquared = dx * dx + dy * dy + dz * dz;
        var lookLengthSquared = look.x * look.x + look.y * look.y + look.z * look.z;
        var dot = look.x * dx + look.y * dy + look.z * dz;
        var facingThreshold = isHoldingAxe(threat)
            ? AXE_FACING_DOT_COSINE_SQUARED
            : MIN_FACING_DOT_COSINE_SQUARED;
        return dot > 0.0D
            && dot * dot >= facingThreshold * distanceSquared * lookLengthSquared;
    }

    /** Axe attacks can disable shields, so track an axe wielder earlier in their approach. */
    private static boolean isHoldingAxe(LivingEntity entity) {
        var heldItem = entity.getMainHandItem();
        return heldItem.is(Items.WOODEN_AXE)
            || heldItem.is(Items.STONE_AXE)
            || heldItem.is(Items.IRON_AXE)
            || heldItem.is(Items.GOLDEN_AXE)
            || heldItem.is(Items.DIAMOND_AXE)
            || heldItem.is(Items.NETHERITE_AXE);
    }

    private static boolean isFriendlyBot(Player player) {
        var name = player.getGameProfile().name();
        return name != null && CoreAPI.isEnabled()
            && CoreAPI.botContextManager().isBotNameOnline(name);
    }

    /** Predicts a short, gravity-adjusted projectile path without allocating per-step vectors. */
    private static boolean projectileTrajectoryIntersects(Entity projectile, AABB targetBounds) {
        var vx = projectile.getDeltaMovement().x;
        var vy = projectile.getDeltaMovement().y;
        var vz = projectile.getDeltaMovement().z;
        if (vx * vx + vy * vy + vz * vz < MIN_PROJECTILE_SPEED_SQUARED) {
            return false;
        }

        var x = projectile.getX();
        var y = projectile.getY();
        var z = projectile.getZ();
        var gravity = projectile instanceof AbstractArrow ? 0.05D : 0.0D;
        for (var tick = 0; tick < MAX_PROJECTILE_TICKS_TO_IMPACT; tick++) {
            var nextX = x + vx;
            var nextY = y + vy;
            var nextZ = z + vz;
            if (segmentNearBox(x, y, z, nextX, nextY, nextZ, targetBounds)) {
                return true;
            }
            x = nextX;
            y = nextY;
            z = nextZ;
            vx *= 0.99D;
            vy = (vy - gravity) * 0.99D;
            vz *= 0.99D;
        }
        return false;
    }

    /** Finds the closest point on one projectile segment to an AABB using bounded ternary search. */
    private static boolean segmentNearBox(
        double startX,
        double startY,
        double startZ,
        double endX,
        double endY,
        double endZ,
        AABB bounds
    ) {
        var distanceAtStart = distanceSquaredToBox(startX, startY, startZ, bounds);
        if (distanceAtStart <= PROJECTILE_COLLISION_RADIUS_SQUARED) {
            return true;
        }
        var deltaX = endX - startX;
        var deltaY = endY - startY;
        var deltaZ = endZ - startZ;
        var low = 0.0D;
        var high = 1.0D;
        for (var iteration = 0; iteration < SEGMENT_DISTANCE_ITERATIONS; iteration++) {
            var first = (2.0D * low + high) / 3.0D;
            var second = (low + 2.0D * high) / 3.0D;
            var firstDistance = distanceSquaredToBox(
                startX + deltaX * first,
                startY + deltaY * first,
                startZ + deltaZ * first,
                bounds);
            var secondDistance = distanceSquaredToBox(
                startX + deltaX * second,
                startY + deltaY * second,
                startZ + deltaZ * second,
                bounds);
            if (firstDistance <= secondDistance) {
                high = second;
            } else {
                low = first;
            }
        }
        var closest = (low + high) * 0.5D;
        return distanceSquaredToBox(
            startX + deltaX * closest,
            startY + deltaY * closest,
            startZ + deltaZ * closest,
            bounds) <= PROJECTILE_COLLISION_RADIUS_SQUARED;
    }

    private static double distanceSquaredToBox(double x, double y, double z, AABB bounds) {
        var dx = x - clamp(x, bounds.minX, bounds.maxX);
        var dy = y - clamp(y, bounds.minY, bounds.maxY);
        var dz = z - clamp(z, bounds.minZ, bounds.maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
