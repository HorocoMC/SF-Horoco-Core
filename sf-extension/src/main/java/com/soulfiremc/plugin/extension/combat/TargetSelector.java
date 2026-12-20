package com.soulfiremc.plugin.extension.combat;

import com.soulfiremc.sfcore.api.CoreAPI;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/**
 * Allocation-light target selection over one Bot's ClientLevel.
 *
 * <p>Hostile mobs are always eligible. Players are eligible only when PvP is explicitly enabled,
 * and every player managed by sf-core (the automatic Bot whitelist) is rejected regardless of
 * that setting, so a swarm never attacks its own members.</p>
 */
public final class TargetSelector {
    private TargetSelector() {
    }

    /**
     * Returns the preferred valid target within range: the closest player when
     * {@code includePlayers} is set and one is in range, otherwise the closest hostile mob.
     */
    public static LivingEntity findNearestTarget(LocalPlayer player, double rangeSquared, boolean includePlayers) {
        if (player == null || !Double.isFinite(rangeSquared) || rangeSquared <= 0.0D
            || !(player.level() instanceof ClientLevel level)) {
            return null;
        }
        LivingEntity bestMob = null;
        var bestMobDistanceSquared = rangeSquared;
        LivingEntity bestPlayer = null;
        var bestPlayerDistanceSquared = rangeSquared;
        for (Entity entity : level.entitiesForRendering()) {
            if (isHostileMob(entity, player)) {
                var distanceSquared = entity.distanceToSqr(player);
                if (distanceSquared <= bestMobDistanceSquared) {
                    bestMobDistanceSquared = distanceSquared;
                    bestMob = (LivingEntity) entity;
                }
            } else if (includePlayers && isPlayerTarget(entity, player)) {
                var distanceSquared = entity.distanceToSqr(player);
                if (distanceSquared <= bestPlayerDistanceSquared) {
                    bestPlayerDistanceSquared = distanceSquared;
                    bestPlayer = (LivingEntity) entity;
                }
            }
        }
        return bestPlayer != null ? bestPlayer : bestMob;
    }

    /** Returns the retained target if it is still valid under the current PvP and whitelist rules. */
    public static LivingEntity findTargetById(LocalPlayer player, int entityId, boolean includePlayers) {
        if (player == null || entityId < 0 || !(player.level() instanceof ClientLevel level)) {
            return null;
        }
        for (Entity entity : level.entitiesForRendering()) {
            if (entity.getId() != entityId) {
                continue;
            }
            if (isHostileMob(entity, player) || (includePlayers && isPlayerTarget(entity, player))) {
                return (LivingEntity) entity;
            }
            return null;
        }
        return null;
    }

    /** True when the player is another Bot managed by sf-core and therefore auto-whitelisted. */
    public static boolean isManagedBot(Player candidate) {
        if (candidate == null) {
            return false;
        }
        var name = candidate.getGameProfile().name();
        return name != null && CoreAPI.isEnabled()
            && CoreAPI.botContextManager().isBotNameOnline(name);
    }

    /** Squared eye-to-collision-box distance, matching the practical melee reach check. */
    public static double distanceToBoxSquared(LocalPlayer player, Entity target) {
        if (player == null || target == null) {
            return Double.POSITIVE_INFINITY;
        }
        AABB box = target.getBoundingBox();
        var dx = player.getX() - clamp(player.getX(), box.minX, box.maxX);
        var dy = player.getEyeY() - clamp(player.getEyeY(), box.minY, box.maxY);
        var dz = player.getZ() - clamp(player.getZ(), box.minZ, box.maxZ);
        return dx * dx + dy * dy + dz * dz;
    }

    /**
     * Hostile mobs only: this Bot, dead or removed entities, entities from another level, and
     * already-ignited creepers are rejected.
     */
    private static boolean isHostileMob(Entity entity, LocalPlayer player) {
        if (!(entity instanceof LivingEntity living) || entity == player
            || !(living instanceof Enemy)
            || living.isRemoved() || !living.isAlive()
            || living.level() != player.level()) {
            return false;
        }
        return !(living instanceof Creeper creeper && creeper.isIgnited());
    }

    /** Another living player, excluding this Bot and every sf-core-managed Bot. */
    private static boolean isPlayerTarget(Entity entity, LocalPlayer player) {
        if (!(entity instanceof Player candidate) || candidate == player
            || candidate.isRemoved() || !candidate.isAlive() || candidate.isSpectator()
            || candidate.level() != player.level()) {
            return false;
        }
        return !isManagedBot(candidate);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}