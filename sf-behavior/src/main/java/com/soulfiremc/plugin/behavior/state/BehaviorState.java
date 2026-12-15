package com.soulfiremc.plugin.behavior.state;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.math.RotationAngles;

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
    private volatile boolean isEatingNow;
    private volatile int previousHotbarSlot = -1;
    private volatile int eatingFoodSlot = -1;
    private volatile int eatingSourceMenuSlot = -1;
    private volatile boolean eatingFoodWasSwapped;
    private volatile boolean previousUseKeyDown;
    private volatile int totemSwapCooldown;
    private volatile boolean needsInputReset;
    private volatile boolean disposed;

    private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();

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

    public boolean isEatingNow() {
        return isEatingNow;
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

    public int totemSwapCooldown() {
        return totemSwapCooldown;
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

    public void setTotemSwapCooldown(int ticks) {
        totemSwapCooldown = Math.max(0, ticks);
    }

    /** Decrements the totem swap timer once per Bot tick. */
    public void tickTotemSwapCooldown() {
        var current = totemSwapCooldown;
        if (current > 0) {
            totemSwapCooldown = current - 1;
        }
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
        totemSwapCooldown = 0;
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
