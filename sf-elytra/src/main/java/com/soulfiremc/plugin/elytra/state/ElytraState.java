package com.soulfiremc.plugin.elytra.state;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.world.item.ItemStack;

import java.util.UUID;

/** Mutable flight, equipment-restore, rocket, and rescue state isolated to one BotContext. */
public final class ElytraState implements DisposableAttachment {
    private volatile FlightMode mode = FlightMode.STOPPED;
    private volatile double targetX;
    private volatile double targetY;
    private volatile double targetZ;
    private volatile String targetName;
    private volatile UUID targetPlayerUuid;
    private volatile boolean targetNameLookupAttempted;
    private volatile double stopDistance = 8.0D;
    private volatile int targetLostTicks;
    private volatile boolean autoRockets = true;
    private volatile int rocketCooldownTicks = 20;
    private volatile int rocketCooldownRemaining;
    private volatile boolean rocketBoostRequestPending;
    private volatile int minimumElytraDurability = 80;
    private volatile double rescueAltitude = 128.0D;
    private volatile float rescueFallDistance = 8.0F;
    private volatile int takeoffRetryTicks;
    private volatile boolean rescueActive;
    private volatile boolean landingFlareActive;
    private volatile int obstacleAvoidanceTicks;
    private volatile int obstacleScanCooldownTicks;
    private volatile boolean obstacleAvoidanceLeft;
    private volatile boolean noElytraWarningShown;
    private volatile boolean rocketRestorePending;
    private volatile boolean rocketInventoryOperationPending;
    private volatile boolean rocketRestoreOperationPending;
    private volatile int rocketPreviousHotbarSlot = -1;
    private volatile int rocketUsedHotbarSlot = -1;
    private volatile int rocketSourceMenuSlot = -1;
    private volatile boolean rocketWasSwapped;
    private volatile boolean elytraRestorePending;
    private volatile boolean elytraInventoryOperationPending;
    private volatile boolean elytraRestoreOperationPending;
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

    public UUID targetPlayerUuid() {
        return targetPlayerUuid;
    }

    /** Uses cached UUIDs every tick and staggers full name scans across the Bot roster. */
    public synchronized boolean shouldLookupTargetByName(boolean staggeredTick) {
        if (disposed) {
            return false;
        }
        if (!targetNameLookupAttempted || staggeredTick) {
            targetNameLookupAttempted = true;
            return true;
        }
        return false;
    }

    public synchronized void setTargetPlayerUuid(UUID playerUuid) {
        if (!disposed) {
            targetPlayerUuid = playerUuid;
        }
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

    public boolean rocketBoostRequestPending() {
        return rocketBoostRequestPending;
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

    public boolean landingFlareActive() {
        return landingFlareActive;
    }

    public int obstacleAvoidanceTicks() {
        return obstacleAvoidanceTicks;
    }

    public int obstacleAvoidanceSide() {
        return obstacleAvoidanceLeft ? -1 : 1;
    }

    public boolean rocketRestorePending() {
        return rocketRestorePending;
    }

    public boolean rocketInventoryOperationPending() {
        return rocketInventoryOperationPending;
    }

    public boolean rocketRestoreOperationPending() {
        return rocketRestoreOperationPending;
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

    public boolean elytraInventoryOperationPending() {
        return elytraInventoryOperationPending;
    }

    public boolean elytraRestoreOperationPending() {
        return elytraRestoreOperationPending;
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
        resetTargetPlayerLookup();
        targetX = x;
        targetY = y;
        targetZ = z;
        targetLostTicks = 0;
        landingFlareActive = false;
        rocketBoostRequestPending = false;
        obstacleAvoidanceTicks = 0;
        obstacleScanCooldownTicks = 0;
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
        resetTargetPlayerLookup();
        stopDistance = distance;
        targetLostTicks = 0;
        landingFlareActive = false;
        rocketBoostRequestPending = false;
        obstacleAvoidanceTicks = 0;
        obstacleScanCooldownTicks = 0;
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
        resetTargetPlayerLookup();
        targetLostTicks = 0;
        landingFlareActive = false;
        rocketBoostRequestPending = false;
        obstacleAvoidanceTicks = 0;
        needsInputReset = true;
    }

    public synchronized void setAutoRockets(boolean enabled) {
        ensureActive();
        autoRockets = enabled;
        if (!enabled) {
            rocketBoostRequestPending = false;
        }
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
        if (obstacleAvoidanceTicks > 0) {
            obstacleAvoidanceTicks--;
        }
        if (obstacleScanCooldownTicks > 0) {
            obstacleScanCooldownTicks--;
        }
    }

    /** Limits the allocation-bearing forward raycast to every second Bot tick. */
    public synchronized boolean shouldScanForwardObstacle() {
        if (disposed || obstacleScanCooldownTicks > 0) {
            return false;
        }
        obstacleScanCooldownTicks = 2;
        return true;
    }

    public synchronized boolean beginLandingFlare() {
        if (landingFlareActive) {
            return false;
        }
        landingFlareActive = true;
        rocketBoostRequestPending = false;
        return true;
    }

    /** Starts one stable lateral bypass; consecutive rays keep the same side until it expires. */
    public synchronized void startObstacleAvoidance() {
        if (obstacleAvoidanceTicks > 0) {
            return;
        }
        obstacleAvoidanceLeft = !obstacleAvoidanceLeft;
        obstacleAvoidanceTicks = 16;
    }

    public synchronized void setRocketCooldownRemaining(int ticks) {
        rocketCooldownRemaining = Math.max(0, ticks);
    }

    /** Marks a boost request for the next tick so newly started food use can preempt propulsion. */
    public synchronized void requestRocketBoost() {
        if (!disposed) {
            rocketBoostRequestPending = true;
        }
    }

    /** Consumes one deferred boost request before the controller attempts to use a firework. */
    public synchronized boolean consumeRocketBoostRequest() {
        if (!rocketBoostRequestPending) {
            return false;
        }
        rocketBoostRequestPending = false;
        return true;
    }

    public synchronized void clearRocketBoostRequest() {
        rocketBoostRequestPending = false;
    }

    public synchronized boolean markRocketInventoryOperationPending() {
        if (disposed || rocketInventoryOperationPending || rocketRestorePending) {
            return false;
        }
        rocketInventoryOperationPending = true;
        return true;
    }

    public synchronized void setRocketInventoryOperationPending(boolean pending) {
        rocketInventoryOperationPending = !disposed && pending;
    }

    public synchronized void setRocketRestoreOperationPending(boolean pending) {
        rocketRestoreOperationPending = !disposed && pending;
    }

    public synchronized void beginRocketRestore(
        int previousHotbarSlot,
        int usedHotbarSlot,
        int sourceMenuSlot,
        boolean wasSwapped
    ) {
        rocketInventoryOperationPending = false;
        rocketRestoreOperationPending = false;
        rocketPreviousHotbarSlot = previousHotbarSlot;
        rocketUsedHotbarSlot = usedHotbarSlot;
        rocketSourceMenuSlot = sourceMenuSlot;
        rocketWasSwapped = wasSwapped;
        rocketRestorePending = true;
    }

    public synchronized void finishRocketRestore() {
        rocketRestorePending = false;
        rocketInventoryOperationPending = false;
        rocketRestoreOperationPending = false;
        rocketPreviousHotbarSlot = -1;
        rocketUsedHotbarSlot = -1;
        rocketSourceMenuSlot = -1;
        rocketWasSwapped = false;
    }

    public synchronized boolean markElytraInventoryOperationPending() {
        if (disposed || elytraInventoryOperationPending || elytraRestorePending) {
            return false;
        }
        elytraInventoryOperationPending = true;
        return true;
    }

    public synchronized void setElytraInventoryOperationPending(boolean pending) {
        elytraInventoryOperationPending = !disposed && pending;
    }

    public synchronized void setElytraRestoreOperationPending(boolean pending) {
        elytraRestoreOperationPending = !disposed && pending;
    }

    public synchronized void markElytraEquipped(int sourceMenuSlot, ItemStack displacedChestStack) {
        elytraInventoryOperationPending = false;
        elytraRestoreOperationPending = false;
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
        elytraInventoryOperationPending = false;
        elytraRestoreOperationPending = false;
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
        if (!active) {
            rocketBoostRequestPending = false;
        }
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
        resetTargetPlayerLookup();
        targetLostTicks = 0;
        rocketCooldownRemaining = 0;
        rocketBoostRequestPending = false;
        takeoffRetryTicks = 0;
        rescueActive = false;
        landingFlareActive = false;
        obstacleAvoidanceTicks = 0;
        obstacleScanCooldownTicks = 0;
        obstacleAvoidanceLeft = false;
        noElytraWarningShown = false;
        rocketRestorePending = false;
        rocketInventoryOperationPending = false;
        rocketRestoreOperationPending = false;
        rocketPreviousHotbarSlot = -1;
        rocketUsedHotbarSlot = -1;
        rocketSourceMenuSlot = -1;
        rocketWasSwapped = false;
        elytraRestorePending = false;
        elytraInventoryOperationPending = false;
        elytraRestoreOperationPending = false;
        elytraSourceMenuSlot = -1;
        originalChestStack = ItemStack.EMPTY;
        needsInputReset = false;
    }

    private void resetTargetPlayerLookup() {
        targetPlayerUuid = null;
        targetNameLookupAttempted = false;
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
