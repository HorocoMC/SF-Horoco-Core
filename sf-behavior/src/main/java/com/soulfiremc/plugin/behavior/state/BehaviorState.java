package com.soulfiremc.plugin.behavior.state;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.core.BlockPos;

import java.util.Objects;

/**
 * Mutable, isolated behavior state attached to one {@code BotContext}.
 *
 * <p>Command-side changes are synchronized and the hot-path values are volatile so a Bot tick can
 * observe a command even when SoulFire delivers it from a different thread. The reusable rotation
 * scratch value belongs to this state and must only be used by this Bot's serialized tick.</p>
 */
public final class BehaviorState implements DisposableAttachment {
    private volatile BehaviorMode mode = BehaviorMode.IDLE;
    private volatile String targetName;
    private volatile double followStopDistance = 2.5D;
    private volatile double guardRadius = 6.0D;
    private volatile double gotoX;
    private volatile double gotoY;
    private volatile double gotoZ;
    private volatile int targetLostTicks;
    private volatile int guardThreatEntityId = -1;

    private volatile boolean autoCriticals;
    private volatile boolean autoTotem = true;
    private volatile boolean autoEat = true;
    private volatile float lowHpTotemThreshold = 10.0F;
    private volatile float shieldReturnHealthThreshold = 14.0F;
    private volatile boolean isEatingNow;
    private volatile boolean shieldBlocking;
    private volatile boolean previousShieldUseKeyDown;
    private volatile int shieldReleaseTicks;
    private volatile boolean shieldAttackWindowOpen;
    private volatile int combatStrafeTick;
    private volatile int movementAttemptTicks;
    private volatile int sidestepTicks;
    private volatile double movementSnapshotX;
    private volatile double movementSnapshotZ;
    private volatile boolean hasMovementSnapshot;
    private volatile boolean sidestepLeft;
    private volatile boolean hazardWarningActive;
    private volatile int previousHotbarSlot = -1;
    private volatile int eatingFoodSlot = -1;
    private volatile int eatingSourceMenuSlot = -1;
    private volatile boolean eatingFoodWasSwapped;
    private volatile boolean previousUseKeyDown;
    private volatile int offhandSwapCooldown;
    private volatile boolean needsInputReset;
    private volatile boolean disposed;

    private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();
    private final BlockPos.MutableBlockPos blockPositionScratch = new BlockPos.MutableBlockPos();

    public BehaviorMode mode() {
        return mode;
    }

    public String targetName() {
        return targetName;
    }

    public double followStopDistance() {
        return followStopDistance;
    }

    public double guardRadius() {
        return guardRadius;
    }

    public double gotoX() {
        return gotoX;
    }

    public double gotoY() {
        return gotoY;
    }

    public double gotoZ() {
        return gotoZ;
    }

    public int targetLostTicks() {
        return targetLostTicks;
    }

    public int guardThreatEntityId() {
        return guardThreatEntityId;
    }

    public boolean autoCriticals() {
        return autoCriticals;
    }

    public boolean autoTotem() {
        return autoTotem;
    }

    public boolean autoEat() {
        return autoEat;
    }

    public float lowHpTotemThreshold() {
        return lowHpTotemThreshold;
    }

    public float shieldReturnHealthThreshold() {
        return shieldReturnHealthThreshold;
    }

    public boolean isEatingNow() {
        return isEatingNow;
    }

    public boolean isShieldBlocking() {
        return shieldBlocking;
    }

    public boolean previousShieldUseKeyDown() {
        return previousShieldUseKeyDown;
    }

    public int shieldReleaseTicks() {
        return shieldReleaseTicks;
    }

    public boolean isShieldAttackWindowOpen() {
        return shieldAttackWindowOpen;
    }

    public int combatStrafeTick() {
        return combatStrafeTick;
    }

    public int sidestepTicks() {
        return sidestepTicks;
    }

    public boolean sidestepLeft() {
        return sidestepLeft;
    }

    public int previousHotbarSlot() {
        return previousHotbarSlot;
    }

    public int eatingFoodSlot() {
        return eatingFoodSlot;
    }

    public int eatingSourceMenuSlot() {
        return eatingSourceMenuSlot;
    }

    public boolean eatingFoodWasSwapped() {
        return eatingFoodWasSwapped;
    }

    public boolean previousUseKeyDown() {
        return previousUseKeyDown;
    }

    public int offhandSwapCooldown() {
        return offhandSwapCooldown;
    }

    /** @deprecated Use {@link #offhandSwapCooldown()}. */
    @Deprecated(forRemoval = false)
    public int totemSwapCooldown() {
        return offhandSwapCooldown();
    }

    public boolean needsInputReset() {
        return needsInputReset;
    }

    public boolean isDisposed() {
        return disposed;
    }

    /** Returns the state-owned scratch buffer; do not share it across Bots or threads. */
    public RotationAngles.Mutable rotationScratch() {
        return rotationScratch;
    }

    /** Reusable Bot-local probe position for hazard checks; only use on this Bot's tick thread. */
    public BlockPos.MutableBlockPos blockPositionScratch() {
        return blockPositionScratch;
    }

    public synchronized void startFollow(String playerName, double stopDistance) {
        ensureActive();
        targetName = requireName(playerName);
        followStopDistance = stopDistance;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        mode = BehaviorMode.FOLLOW;
        needsInputReset = true;
    }

    public synchronized void startGoto(double x, double y, double z) {
        ensureActive();
        targetName = null;
        gotoX = x;
        gotoY = y;
        gotoZ = z;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        mode = BehaviorMode.GOTO;
        needsInputReset = true;
    }

    public synchronized void startAttack(String playerName) {
        ensureActive();
        targetName = requireName(playerName);
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        mode = BehaviorMode.ATTACK;
        needsInputReset = true;
    }

    public synchronized void startGuard(String playerName, double radius) {
        ensureActive();
        targetName = requireName(playerName);
        guardRadius = radius;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        mode = BehaviorMode.GUARD;
        needsInputReset = true;
    }

    /** Stops the active controller and requests exactly one neutral movement input on the next tick. */
    public synchronized void stopBehavior() {
        if (disposed) {
            return;
        }
        mode = BehaviorMode.IDLE;
        targetName = null;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        needsInputReset = true;
    }

    public synchronized int incrementTargetLostTicks() {
        if (targetLostTicks < Integer.MAX_VALUE) {
            targetLostTicks++;
        }
        return targetLostTicks;
    }

    public void resetTargetLostTicks() {
        targetLostTicks = 0;
    }

    public void setGuardThreatEntityId(int entityId) {
        guardThreatEntityId = entityId;
    }

    public void setAutoCriticals(boolean enabled) {
        autoCriticals = enabled;
    }

    public void setAutoTotem(boolean enabled) {
        autoTotem = enabled;
    }

    public synchronized void setAutoEat(boolean enabled) {
        autoEat = enabled;
    }

    /** Configures the crisis-to-totem and hysteretic return-to-shield health thresholds. */
    public synchronized void setTotemHealthThresholds(float lowHealth, float shieldReturnHealth) {
        if (!Float.isFinite(lowHealth) || !Float.isFinite(shieldReturnHealth)
            || lowHealth < 1.0F || lowHealth > 40.0F
            || shieldReturnHealth <= lowHealth || shieldReturnHealth > 100.0F) {
            throw new IllegalArgumentException("health thresholds must satisfy 1 <= low < return <= 100");
        }
        lowHpTotemThreshold = lowHealth;
        shieldReturnHealthThreshold = shieldReturnHealth;
    }

    /** Configures the shield-return health while preserving the low-health totem threshold. */
    public synchronized void setShieldReturnHealthThreshold(float health) {
        if (!Float.isFinite(health) || health <= lowHpTotemThreshold || health > 100.0F) {
            throw new IllegalArgumentException("shield return health must be above the totem threshold and at most 100");
        }
        shieldReturnHealthThreshold = health;
    }

    public synchronized void setLowHpTotemThreshold(float health) {
        if (!Float.isFinite(health) || health < 1.0F || health > 40.0F
            || health >= shieldReturnHealthThreshold) {
            throw new IllegalArgumentException("totem threshold must be at least 1 and below shield return health");
        }
        lowHpTotemThreshold = health;
    }

    public synchronized void setShieldBlocking(boolean blocking, boolean previousUseKeyDown) {
        shieldBlocking = blocking;
        if (blocking) {
            previousShieldUseKeyDown = previousUseKeyDown;
        }
    }

    public synchronized void setShieldReleaseTicks(int ticks) {
        shieldReleaseTicks = Math.max(0, ticks);
    }

    /** Consumes one scheduled shield-release tick; true means attacks may proceed this tick. */
    public synchronized boolean consumeShieldReleaseTick() {
        if (shieldReleaseTicks <= 0) {
            return false;
        }
        shieldReleaseTicks--;
        return true;
    }

    public synchronized void setShieldAttackWindowOpen(boolean open) {
        shieldAttackWindowOpen = open;
    }

    /** Consumes the one-tick attack opportunity after an active shield was released. */
    public synchronized boolean consumeShieldAttackWindow() {
        if (!shieldAttackWindowOpen) {
            return false;
        }
        shieldAttackWindowOpen = false;
        return true;
    }

    /**
     * Returns a periodic lateral input direction (-1 left, 1 right, 0 neutral) for melee spacing.
     */
    public synchronized int nextCombatStrafeDirection() {
        combatStrafeTick = (combatStrafeTick + 1) & 15;
        if (combatStrafeTick < 6) {
            return -1;
        }
        if (combatStrafeTick >= 8 && combatStrafeTick < 14) {
            return 1;
        }
        return 0;
    }

    /**
     * Tracks a twenty-tick window of attempted movement. Returns -1/1 for a sidestep when stuck,
     * and zero for ordinary movement. The first window that moves less than 0.15 blocks starts a
     * twenty-tick alternating sidestep recovery.
     */
    public synchronized int updateMovementProgress(double x, double z, boolean attemptingMovement) {
        if (!attemptingMovement || disposed) {
            movementAttemptTicks = 0;
            sidestepTicks = 0;
            hasMovementSnapshot = false;
            return 0;
        }
        if (sidestepTicks > 0) {
            sidestepTicks--;
            return sidestepLeft ? -1 : 1;
        }
        if (!hasMovementSnapshot) {
            movementSnapshotX = x;
            movementSnapshotZ = z;
            movementAttemptTicks = 0;
            hasMovementSnapshot = true;
            return 0;
        }

        var dx = x - movementSnapshotX;
        var dz = z - movementSnapshotZ;
        if (dx * dx + dz * dz >= 0.15D * 0.15D) {
            movementSnapshotX = x;
            movementSnapshotZ = z;
            movementAttemptTicks = 0;
            return 0;
        }

        movementAttemptTicks++;
        if (movementAttemptTicks < 20) {
            return 0;
        }

        movementAttemptTicks = 0;
        movementSnapshotX = x;
        movementSnapshotZ = z;
        sidestepLeft = !sidestepLeft;
        sidestepTicks = 19;
        return sidestepLeft ? -1 : 1;
    }

    /** Returns true only the first tick a hazard is observed; clears when safe again. */
    public synchronized boolean markMovementHazard(boolean hazardous) {
        if (!hazardous) {
            hazardWarningActive = false;
            return false;
        }
        if (hazardWarningActive) {
            return false;
        }
        hazardWarningActive = true;
        return true;
    }

    /** Starts one food-use session and remembers the previously selected hotbar slot. */
    public synchronized boolean beginEating(int previousSlot, int foodSlot) {
        return beginEating(previousSlot, foodSlot, -1, false, false);
    }

    /** Starts a food session, including inventory swap and use-key restoration details. */
    public synchronized boolean beginEating(
        int previousSlot,
        int foodSlot,
        int sourceMenuSlot,
        boolean foodWasSwapped,
        boolean wasUseKeyDown
    ) {
        if (disposed || isEatingNow || previousSlot < 0 || previousSlot > 8 || foodSlot < 0 || foodSlot > 8) {
            return false;
        }
        previousHotbarSlot = previousSlot;
        eatingFoodSlot = foodSlot;
        eatingSourceMenuSlot = sourceMenuSlot;
        eatingFoodWasSwapped = foodWasSwapped;
        previousUseKeyDown = wasUseKeyDown;
        isEatingNow = true;
        return true;
    }

    /** Ends food use and returns the slot to restore, or -1 when no session was active. */
    public synchronized int finishEating() {
        if (!isEatingNow) {
            clearEatingSession();
            return -1;
        }
        var restoreSlot = previousHotbarSlot;
        clearEatingSession();
        return restoreSlot;
    }

    public void setOffhandSwapCooldown(int ticks) {
        offhandSwapCooldown = Math.max(0, ticks);
    }

    /** @deprecated Use {@link #setOffhandSwapCooldown(int)}. */
    @Deprecated(forRemoval = false)
    public void setTotemSwapCooldown(int ticks) {
        setOffhandSwapCooldown(ticks);
    }

    /** Decrements the offhand swap timer once per Bot tick. */
    public void tickOffhandSwapCooldown() {
        var current = offhandSwapCooldown;
        if (current > 0) {
            offhandSwapCooldown = current - 1;
        }
    }

    /** @deprecated Use {@link #tickOffhandSwapCooldown()}. */
    @Deprecated(forRemoval = false)
    public void tickTotemSwapCooldown() {
        tickOffhandSwapCooldown();
    }

    /** Atomically consumes the one-shot input reset request without allocating a wrapper. */
    public synchronized boolean consumeInputResetRequest() {
        if (!needsInputReset) {
            return false;
        }
        needsInputReset = false;
        return true;
    }

    @Override
    public synchronized void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        mode = BehaviorMode.IDLE;
        targetName = null;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        clearEatingSession();
        shieldBlocking = false;
        shieldReleaseTicks = 0;
        shieldAttackWindowOpen = false;
        offhandSwapCooldown = 0;
        movementAttemptTicks = 0;
        sidestepTicks = 0;
        hasMovementSnapshot = false;
        hazardWarningActive = false;
        needsInputReset = false;
    }

    private void clearEatingSession() {
        isEatingNow = false;
        previousHotbarSlot = -1;
        eatingFoodSlot = -1;
        eatingSourceMenuSlot = -1;
        eatingFoodWasSwapped = false;
        previousUseKeyDown = false;
    }

    private void ensureActive() {
        if (disposed) {
            throw new IllegalStateException("BehaviorState has been disposed");
        }
    }

    private static String requireName(String name) {
        Objects.requireNonNull(name, "playerName must not be null");
        var normalized = name.strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("playerName must not be blank");
        }
        return normalized;
    }
}
