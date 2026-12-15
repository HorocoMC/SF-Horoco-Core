package com.soulfiremc.plugin.elytra.state;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.world.item.ItemStack;

/** Mutable flight, equipment-restore, rocket, and rescue state isolated to one BotContext. */
public final class ElytraState implements DisposableAttachment {
    private volatile FlightMode mode = FlightMode.STOPPED;
    private volatile double targetX;
    private volatile double targetY;
    private volatile double targetZ;
    private volatile String targetName;
    private volatile double stopDistance = 8.0D;
    private volatile int targetLostTicks;
    private volatile boolean autoRockets = true;
    private volatile int rocketCooldownTicks = 20;
    private volatile int rocketCooldownRemaining;
    private volatile int minimumElytraDurability = 80;
    private volatile double rescueAltitude = 128.0D;
    private volatile float rescueFallDistance = 8.0F;
    private volatile int takeoffRetryTicks;
    private volatile boolean rescueActive;
    private volatile boolean noElytraWarningShown;
    private volatile boolean rocketRestorePending;
    private volatile int rocketPreviousHotbarSlot = -1;
    private volatile int rocketUsedHotbarSlot = -1;
    private volatile int rocketSourceMenuSlot = -1;
    private volatile boolean rocketWasSwapped;
    private volatile boolean elytraRestorePending;
    private volatile int elytraSourceMenuSlot = -1;
    private volatile ItemStack originalChestStack = ItemStack.EMPTY;
    private volatile boolean needsInputReset;
    private volatile boolean disposed;

    private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();

    public FlightMode mode() {
        return mode;
    }

    public double targetX() {
        return targetX;
    }

    public double targetY() {
        return targetY;
    }

    public double targetZ() {
        return targetZ;
    }

    public String targetName() {
        return targetName;
    }

    public double stopDistance() {
        return stopDistance;
    }

    public int targetLostTicks() {
        return targetLostTicks;
    }

    public boolean autoRockets() {
        return autoRockets;
    }

    public int rocketCooldownTicks() {
        return rocketCooldownTicks;
    }

    public int rocketCooldownRemaining() {
        return rocketCooldownRemaining;
    }

    public int minimumElytraDurability() {
        return minimumElytraDurability;
    }

    public double rescueAltitude() {
        return rescueAltitude;
    }

    public float rescueFallDistance() {
        return rescueFallDistance;
    }

    public int takeoffRetryTicks() {
        return takeoffRetryTicks;
    }

    public boolean rescueActive() {
        return rescueActive;
    }

    public boolean rocketRestorePending() {
        return rocketRestorePending;
    }

    public int rocketPreviousHotbarSlot() {
        return rocketPreviousHotbarSlot;
    }

    public int rocketUsedHotbarSlot() {
        return rocketUsedHotbarSlot;
    }

    public int rocketSourceMenuSlot() {
        return rocketSourceMenuSlot;
    }

    public boolean rocketWasSwapped() {
        return rocketWasSwapped;
    }

    public boolean elytraRestorePending() {
        return elytraRestorePending;
    }

    public int elytraSourceMenuSlot() {
        return elytraSourceMenuSlot;
    }

    public boolean needsInputReset() {
        return needsInputReset;
    }

    public boolean isDisposed() {
        return disposed;
    }

    /** Scratch buffer is owned by this Bot's serialized tick and must not be shared. */
    public RotationAngles.Mutable rotationScratch() {
        return rotationScratch;
    }

    public synchronized void startFlyTo(double x, double y, double z) {
        ensureActive();
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
            || Math.abs(x) > 30_000_000.0D || Math.abs(z) > 30_000_000.0D
            || y < -2_048.0D || y > 30_000.0D) {
            throw new IllegalArgumentException("flight coordinates are outside supported world bounds");
        }
        targetName = null;
        targetX = x;
        targetY = y;
        targetZ = z;
        targetLostTicks = 0;
        mode = FlightMode.TO;
        needsInputReset = true;
    }

    public synchronized void startFlyFollow(String playerName, double distance) {
        ensureActive();
        if (playerName == null || playerName.isBlank()) {
            throw new IllegalArgumentException("playerName must not be blank");
        }
        if (!Double.isFinite(distance) || distance < 2.0D || distance > 64.0D) {
            throw new IllegalArgumentException("flight stop distance must be between 2 and 64 blocks");
        }
        targetName = playerName.strip();
        stopDistance = distance;
        targetLostTicks = 0;
        mode = FlightMode.FOLLOW;
        needsInputReset = true;
    }

    /** Stops navigation but preserves pending chest restoration until it is safe to swap on ground. */
    public synchronized void requestStop() {
        if (disposed) {
            return;
        }
        mode = FlightMode.STOPPED;
        targetName = null;
        targetLostTicks = 0;
        needsInputReset = true;
    }

    public synchronized void setAutoRockets(boolean enabled) {
        ensureActive();
        autoRockets = enabled;
    }

    public synchronized void setRocketCooldownTicks(int ticks) {
        ensureActive();
        if (ticks < 5 || ticks > 200) {
            throw new IllegalArgumentException("rocket cooldown must be between 5 and 200 ticks");
        }
        rocketCooldownTicks = ticks;
    }

    public synchronized void setMinimumElytraDurability(int remaining) {
        ensureActive();
        if (remaining < 1 || remaining > 432) {
            throw new IllegalArgumentException("minimum Elytra durability must be between 1 and 432");
        }
        minimumElytraDurability = remaining;
    }

    public synchronized void setRescueSettings(double altitude, float fallDistance) {
        ensureActive();
        if (!Double.isFinite(altitude) || altitude < 64.0D || altitude > 30_000.0D
            || !Float.isFinite(fallDistance) || fallDistance < 4.0F || fallDistance > 100.0F) {
            throw new IllegalArgumentException("rescue altitude must be 64..30000 and fall distance 4..100");
        }
        rescueAltitude = altitude;
        rescueFallDistance = fallDistance;
    }

    public synchronized void setStopDistance(double distance) {
        ensureActive();
        if (!Double.isFinite(distance) || distance < 2.0D || distance > 64.0D) {
            throw new IllegalArgumentException("flight stop distance must be between 2 and 64 blocks");
        }
        stopDistance = distance;
    }

    public synchronized void tickCooldowns() {
        if (rocketCooldownRemaining > 0) {
            rocketCooldownRemaining--;
        }
        if (takeoffRetryTicks > 0) {
            takeoffRetryTicks--;
        }
    }

    public synchronized void setRocketCooldownRemaining(int ticks) {
        rocketCooldownRemaining = Math.max(0, ticks);
    }

    public synchronized void beginRocketRestore(
        int previousHotbarSlot,
        int usedHotbarSlot,
        int sourceMenuSlot,
        boolean wasSwapped
    ) {
        rocketPreviousHotbarSlot = previousHotbarSlot;
        rocketUsedHotbarSlot = usedHotbarSlot;
        rocketSourceMenuSlot = sourceMenuSlot;
        rocketWasSwapped = wasSwapped;
        rocketRestorePending = true;
    }

    public synchronized void finishRocketRestore() {
        rocketRestorePending = false;
        rocketPreviousHotbarSlot = -1;
        rocketUsedHotbarSlot = -1;
        rocketSourceMenuSlot = -1;
        rocketWasSwapped = false;
    }

    public synchronized void markElytraEquipped(int sourceMenuSlot, ItemStack displacedChestStack) {
        elytraSourceMenuSlot = sourceMenuSlot;
        originalChestStack = displacedChestStack == null ? ItemStack.EMPTY : displacedChestStack.copy();
        elytraRestorePending = true;
    }

    public ItemStack originalChestStackCopy() {
        var stack = originalChestStack;
        return stack.isEmpty() ? ItemStack.EMPTY : stack.copy();
    }

    public synchronized void finishElytraRestore() {
        elytraRestorePending = false;
        elytraSourceMenuSlot = -1;
        originalChestStack = ItemStack.EMPTY;
    }

    public synchronized int incrementTargetLostTicks() {
        if (targetLostTicks < Integer.MAX_VALUE) {
            targetLostTicks++;
        }
        return targetLostTicks;
    }

    public synchronized void resetTargetLostTicks() {
        targetLostTicks = 0;
    }

    public synchronized boolean consumeInputResetRequest() {
        if (!needsInputReset) {
            return false;
        }
        needsInputReset = false;
        return true;
    }

    public synchronized void setTakeoffRetryTicks(int ticks) {
        takeoffRetryTicks = Math.max(0, ticks);
    }

    public synchronized void setRescueActive(boolean active) {
        rescueActive = active;
    }

    public synchronized boolean markNoElytraWarningShown() {
        if (noElytraWarningShown) {
            return false;
        }
        noElytraWarningShown = true;
        return true;
    }

    public synchronized void clearNoElytraWarning() {
        noElytraWarningShown = false;
    }

    @Override
    public synchronized void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        mode = FlightMode.STOPPED;
        targetName = null;
        targetLostTicks = 0;
        rocketCooldownRemaining = 0;
        takeoffRetryTicks = 0;
        rescueActive = false;
        noElytraWarningShown = false;
        rocketRestorePending = false;
        rocketPreviousHotbarSlot = -1;
        rocketUsedHotbarSlot = -1;
        rocketSourceMenuSlot = -1;
        rocketWasSwapped = false;
        elytraRestorePending = false;
        elytraSourceMenuSlot = -1;
        originalChestStack = ItemStack.EMPTY;
        needsInputReset = false;
    }

    private void ensureActive() {
        if (disposed) {
            throw new IllegalStateException("ElytraState has been disposed");
        }
    }

    public enum FlightMode {
        STOPPED,
        TO,
        FOLLOW
    }
}
