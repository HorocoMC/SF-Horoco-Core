package com.soulfiremc.plugin.extension.state;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.math.RotationAngles;

/**
 * Mutable per-Bot PvE assist configuration and transient controller state.
 *
 * <p>One instance is attached to exactly one {@code BotContext}. Commands mutate it on the Bot
 * tick thread (sf-core drains its task queue before dispatching tick listeners) and the tick
 * controllers read it on the same thread. Fields that cross threads are volatile and compound
 * transitions are synchronized. The attachment is disposed automatically when the Bot
 * disconnects, which releases every reference this state holds.</p>
 */
public final class ExtensionState implements DisposableAttachment {
    public static final double MIN_AURA_RANGE = 2.0D;
    public static final double MAX_AURA_RANGE = 6.0D;
    public static final double DEFAULT_AURA_RANGE = 4.5D;

    private volatile boolean auraEnabled;
    private volatile boolean approachEnabled = true;
    private volatile boolean autoArmorEnabled;
    private volatile boolean autoWeaponEnabled;
    private volatile boolean pvpEnabled;
    private volatile double auraRange = DEFAULT_AURA_RANGE;

    private volatile int targetEntityId = -1;
    private volatile int targetLostTicks;
    private volatile int weaponCooldownTicks;
    private volatile int armorCooldownTicks;
    private volatile boolean armorSwapPending;
    private volatile boolean movementOwned;
    private volatile boolean disposed;

    /** Scratch buffer owned by this Bot's serialized tick; never shared across Bots. */
    private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();

    public boolean auraEnabled() {
        return !disposed && auraEnabled;
    }

    public synchronized void setAuraEnabled(boolean enabled) {
        ensureActive();
        auraEnabled = enabled;
        if (!enabled) {
            targetEntityId = -1;
            targetLostTicks = 0;
        }
    }

    public boolean approachEnabled() {
        return !disposed && approachEnabled;
    }

    public synchronized void setApproachEnabled(boolean enabled) {
        ensureActive();
        approachEnabled = enabled;
    }

    public boolean autoArmorEnabled() {
        return !disposed && autoArmorEnabled;
    }

    public synchronized void setAutoArmorEnabled(boolean enabled) {
        ensureActive();
        autoArmorEnabled = enabled;
    }

    public boolean autoWeaponEnabled() {
        return !disposed && autoWeaponEnabled;
    }

    public synchronized void setAutoWeaponEnabled(boolean enabled) {
        ensureActive();
        autoWeaponEnabled = enabled;
    }

    /** Opt-in player targeting. SoulFire-managed Bots stay whitelisted even when this is on. */
    public boolean pvpEnabled() {
        return !disposed && pvpEnabled;
    }

    public synchronized void setPvpEnabled(boolean enabled) {
        ensureActive();
        pvpEnabled = enabled;
    }

    public double auraRange() {
        return auraRange;
    }

    public double auraRangeSquared() {
        var range = auraRange;
        return range * range;
    }

    public synchronized void setAuraRange(double range) {
        ensureActive();
        if (!Double.isFinite(range) || range < MIN_AURA_RANGE || range > MAX_AURA_RANGE) {
            throw new IllegalArgumentException("aura range must be between "
                + MIN_AURA_RANGE + " and " + MAX_AURA_RANGE + " blocks");
        }
        auraRange = range;
    }

    public int targetEntityId() {
        return targetEntityId;
    }

    public synchronized void setTargetEntityId(int entityId) {
        if (disposed) {
            return;
        }
        targetEntityId = entityId;
        targetLostTicks = 0;
    }

    public synchronized void clearTarget() {
        targetEntityId = -1;
        targetLostTicks = 0;
    }

    public int targetLostTicks() {
        return targetLostTicks;
    }

    public synchronized int incrementTargetLostTicks() {
        if (!disposed && targetLostTicks < Integer.MAX_VALUE) {
            targetLostTicks++;
        }
        return targetLostTicks;
    }

    public synchronized void resetTargetLostTicks() {
        targetLostTicks = 0;
    }

    /** Decrements the per-controller cooldowns once per Bot tick. */
    public synchronized void tickCooldowns() {
        if (weaponCooldownTicks > 0) {
            weaponCooldownTicks--;
        }
        if (armorCooldownTicks > 0) {
            armorCooldownTicks--;
        }
    }

    public int weaponCooldownTicks() {
        return weaponCooldownTicks;
    }

    public synchronized void setWeaponCooldownTicks(int ticks) {
        weaponCooldownTicks = Math.max(0, ticks);
    }

    public int armorCooldownTicks() {
        return armorCooldownTicks;
    }

    public synchronized void setArmorCooldownTicks(int ticks) {
        armorCooldownTicks = Math.max(0, ticks);
    }

    public boolean armorSwapPending() {
        return armorSwapPending;
    }

    public synchronized boolean markArmorSwapPending() {
        if (disposed || armorSwapPending) {
            return false;
        }
        armorSwapPending = true;
        return true;
    }

    public synchronized void setArmorSwapPending(boolean pending) {
        armorSwapPending = !disposed && pending;
    }

    public boolean movementOwned() {
        return movementOwned;
    }

    public synchronized void setMovementOwned(boolean owned) {
        movementOwned = !disposed && owned;
    }

    /** Scratch buffer owned by this Bot's serialized tick and reused to avoid per-tick allocations. */
    public RotationAngles.Mutable rotationScratch() {
        return rotationScratch;
    }

    public boolean isDisposed() {
        return disposed;
    }

    @Override
    public synchronized void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        auraEnabled = false;
        approachEnabled = false;
        autoArmorEnabled = false;
        autoWeaponEnabled = false;
        pvpEnabled = false;
        targetEntityId = -1;
        targetLostTicks = 0;
        weaponCooldownTicks = 0;
        armorCooldownTicks = 0;
        armorSwapPending = false;
        movementOwned = false;
    }

    private void ensureActive() {
        if (disposed) {
            throw new IllegalStateException("ExtensionState has been disposed");
        }
    }
}