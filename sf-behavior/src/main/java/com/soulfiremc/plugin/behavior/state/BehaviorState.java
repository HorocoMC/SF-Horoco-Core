package com.soulfiremc.plugin.behavior.state;

import com.soulfiremc.plugin.behavior.controller.SmoothCameraHelper;
import com.soulfiremc.sfcore.api.context.DisposableAttachment;
import com.soulfiremc.sfcore.api.context.TickScheduler;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.Objects;
import java.util.UUID;

/**
 * Mutable, isolated behavior state attached to one {@code BotContext}.
 *
 * <p>Command-side changes are synchronized and the hot-path values are volatile so a Bot tick can
 * observe a command even when SoulFire delivers it from a different thread. The reusable rotation
 * scratch value belongs to this state and must only be used by this Bot's serialized tick.</p>
 */
public final class BehaviorState implements DisposableAttachment {
    public static final int MIN_HEALTH_HYSTERESIS = 4;
    public static final int SURVIVAL_SCAN_INTERVAL_TICKS = 2;

    /** Per-Bot states for a safe leader-follow portal transit. */
    public enum PortalPhase {
        NONE,
        APPROACHING,
        STANDING_IN_PORTAL,
        STEPPING_OUT,
        RECOVERING
    }

    private volatile BehaviorMode mode = BehaviorMode.IDLE;
    private volatile boolean portalTravelEnabled = true;
    private volatile boolean portalMovementManagedBySwarm;
    private volatile PortalPhase portalPhase = PortalPhase.NONE;
    private volatile BlockPos targetPortalPos;
    private volatile int portalTicks;
    private volatile ResourceKey<Level> lastKnownDimension;
    private volatile String lastKnownDimensionString;
    private volatile long lastPortalCounterTick = Long.MIN_VALUE;
    private volatile long lastPortalSearchTick = Long.MIN_VALUE;
    private volatile long lastPortalFullSearchTick = Long.MIN_VALUE;
    private volatile long nextPortalSearchTick = Long.MIN_VALUE;
    private volatile int portalAbortExitTicks;
    private volatile long lastPortalAbortTick = Long.MIN_VALUE;
    private volatile boolean hasLastKnownLeaderPosition;
    private volatile double lastKnownLeaderX;
    private volatile double lastKnownLeaderY;
    private volatile double lastKnownLeaderZ;
    private volatile ResourceKey<Level> lastKnownLeaderDimension;
    private volatile long lastKnownLeaderTick = Long.MIN_VALUE;
    private volatile String targetName;
    private volatile double followStopDistance = 2.5D;
    private volatile double guardRadius = 6.0D;
    private volatile double gotoX;
    private volatile double gotoY;
    private volatile double gotoZ;
    private volatile int targetLostTicks;
    private volatile int guardThreatEntityId = -1;
    private volatile UUID targetPlayerUuid;
    private volatile boolean targetNameLookupAttempted;
    private volatile boolean guardThreatScanInitialized;

    private volatile boolean movementHazardProbeValid;
    private volatile boolean movementHazardProbeResult;
    private volatile long movementHazardProbeTick;
    private volatile double movementHazardProbeX;
    private volatile double movementHazardProbeZ;
    private volatile double movementHazardProbeDirectionX;
    private volatile double movementHazardProbeDirectionZ;

    private volatile boolean autoCriticals;
    private volatile boolean autoTotem = true;
    private volatile boolean autoEat = true;
    private volatile float lowHpTotemThreshold = 10.0F;
    private volatile float shieldReturnHealthThreshold = 14.0F;
    private volatile boolean isEatingNow;
    private volatile boolean eatingSwapPending;
    private volatile boolean eatingRestorePending;
    private volatile boolean offhandSwapPending;
    private volatile boolean shieldBlocking;
    private volatile boolean previousShieldUseKeyDown;
    private volatile int shieldReleaseTicks;
    private volatile boolean shieldAttackWindowOpen;
    private volatile int combatStrafeTick;
    private volatile int movementAttemptTicks;
    private volatile int sidestepTicks;
    private volatile int stuckRecoveryAttempts;
    private volatile boolean stuckJumpRequested;
    private volatile int targetVelocityEntityId = Integer.MIN_VALUE;
    private volatile boolean hasSmoothedTargetVelocity;
    private volatile double smoothedTargetVelocityX;
    private volatile double smoothedTargetVelocityY;
    private volatile double smoothedTargetVelocityZ;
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
    private volatile long nextOffhandThreatScanTick;
    private volatile long nextShieldThreatScanTick;
    private volatile boolean offhandThreatScanInitialized;
    private volatile boolean shieldThreatScanInitialized;
    private volatile boolean offhandEntityThreatDetected;
    private volatile boolean needsInputReset;
    private volatile boolean disposed;

    private final RotationAngles.Mutable rotationScratch = new RotationAngles.Mutable();
    private final BlockPos.MutableBlockPos blockPositionScratch = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos portalSearchScratch = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos portalProbeScratch = new BlockPos.MutableBlockPos();
    private final SmoothCameraHelper smoothCameraHelper = new SmoothCameraHelper();
    private final EngineeringState engineeringState = new EngineeringState();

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

    public UUID targetPlayerUuid() {
        return targetPlayerUuid;
    }

    public boolean portalTravelEnabled() {
        return portalTravelEnabled;
    }

    public boolean portalMovementManagedBySwarm() {
        return portalMovementManagedBySwarm;
    }

    public synchronized void setPortalMovementManagedBySwarm(boolean managed) {
        if (!disposed) {
            portalMovementManagedBySwarm = managed;
        }
    }

    public PortalPhase portalPhase() {
        return portalPhase;
    }

    public BlockPos targetPortalPos() {
        return targetPortalPos;
    }

    public int portalTicks() {
        return portalTicks;
    }

    public ResourceKey<Level> lastKnownDimension() {
        return lastKnownDimension;
    }

    /** Cached namespaced dimension identity used by swarm snapshots without per-tick formatting. */
    public String lastKnownDimensionString() {
        return lastKnownDimensionString;
    }

    public boolean hasLastKnownLeaderPosition() {
        return hasLastKnownLeaderPosition;
    }

    public double lastKnownLeaderX() {
        return lastKnownLeaderX;
    }

    public double lastKnownLeaderY() {
        return lastKnownLeaderY;
    }

    public double lastKnownLeaderZ() {
        return lastKnownLeaderZ;
    }

    public ResourceKey<Level> lastKnownLeaderDimension() {
        return lastKnownLeaderDimension;
    }

    public long lastKnownLeaderTick() {
        return lastKnownLeaderTick;
    }

    public int portalAbortExitTicks() {
        return portalAbortExitTicks;
    }

    /** Enables or disables automatic cross-dimensional portal following for this Bot. */
    public synchronized void setPortalTravelEnabled(boolean enabled) {
        if (!disposed && portalTravelEnabled != enabled) {
            portalTravelEnabled = enabled;
            needsInputReset = true;
        }
    }

    /** Initializes the Bot's current dimension without treating an ordinary join as a portal transit. */
    public synchronized void initializePortalDimension(ResourceKey<Level> dimension) {
        if (!disposed && lastKnownDimension == null && dimension != null) {
            lastKnownDimension = dimension;
            lastKnownDimensionString = dimension.toString();
        }
    }

    /** Records the current dimension after a completed transit or an unrelated external dimension change. */
    public synchronized void updateLastKnownDimension(ResourceKey<Level> dimension) {
        if (!disposed && dimension != null
            && (lastKnownDimension == null || !lastKnownDimension.equals(dimension))) {
            lastKnownDimension = dimension;
            lastKnownDimensionString = dimension.toString();
        }
    }

    /** Stores the leader's last visible/synchronized position without allocating a position wrapper. */
    public synchronized void recordLastKnownLeaderPosition(
        double x,
        double y,
        double z,
        ResourceKey<Level> dimension,
        long tick
    ) {
        if (disposed || dimension == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return;
        }
        lastKnownLeaderX = x;
        lastKnownLeaderY = y;
        lastKnownLeaderZ = z;
        lastKnownLeaderDimension = dimension;
        lastKnownLeaderTick = tick;
        hasLastKnownLeaderPosition = true;
    }

    /** Starts a portal approach and takes an immutable snapshot of the selected block coordinate. */
    public synchronized boolean beginPortalApproach(
        BlockPos portalPosition,
        ResourceKey<Level> dimension,
        long tick
    ) {
        if (disposed || portalPosition == null || dimension == null || portalPhase != PortalPhase.NONE) {
            return false;
        }
        targetPortalPos = new BlockPos(portalPosition.getX(), portalPosition.getY(), portalPosition.getZ());
        if (lastKnownDimension == null) {
            lastKnownDimension = dimension;
            lastKnownDimensionString = dimension.toString();
        }
        portalPhase = PortalPhase.APPROACHING;
        portalTicks = 0;
        lastPortalCounterTick = tick;
        portalAbortExitTicks = 0;
        lastPortalAbortTick = Long.MIN_VALUE;
        return true;
    }

    /** Reconciles a swarm Bot to the session's canonical source portal coordinate. */
    public synchronized void setTargetPortalPosition(BlockPos portalPosition) {
        if (!disposed && portalPhase == PortalPhase.APPROACHING && portalPosition != null
            && (targetPortalPos == null || !targetPortalPos.equals(portalPosition))) {
            targetPortalPos = new BlockPos(
                portalPosition.getX(), portalPosition.getY(), portalPosition.getZ());
        }
    }

    /** Changes phase and resets its bounded per-phase timer exactly once for the supplied Bot tick. */
    public synchronized void setPortalPhase(PortalPhase phase, long tick) {
        if (disposed || phase == null || portalPhase == phase) {
            return;
        }
        portalPhase = phase;
        portalTicks = 0;
        lastPortalCounterTick = tick;
        if (phase == PortalPhase.STEPPING_OUT) {
            // A real dimension change wins a timeout/disable exit race and must never walk back
            // toward the destination portal.
            portalAbortExitTicks = 0;
            lastPortalAbortTick = Long.MIN_VALUE;
        }
        if (phase == PortalPhase.NONE) {
            targetPortalPos = null;
        }
    }

    /** Advances the active phase timer at most once even if behavior and swarm listeners both call it. */
    public synchronized int advancePortalTicks(long tick) {
        if (disposed || lastPortalCounterTick == tick) {
            return portalTicks;
        }
        lastPortalCounterTick = tick;
        if (portalTicks < Integer.MAX_VALUE) {
            portalTicks++;
        }
        return portalTicks;
    }

    /** Throttles expensive portal searches while allowing a same-tick upgrade to a known dimension mismatch. */
    public synchronized boolean shouldSearchForPortal(
        long tick,
        int intervalTicks,
        boolean allowSameTickUpgrade,
        boolean fullSearch
    ) {
        if (disposed || intervalTicks < 1) {
            return false;
        }
        if (lastPortalSearchTick == tick) {
            if (!allowSameTickUpgrade || (fullSearch && lastPortalFullSearchTick == tick)) {
                return false;
            }
            if (fullSearch) {
                lastPortalFullSearchTick = tick;
            }
            return true;
        }
        if (tick < nextPortalSearchTick) {
            return false;
        }
        lastPortalSearchTick = tick;
        if (fullSearch) {
            lastPortalFullSearchTick = tick;
        }
        nextPortalSearchTick = tick > Long.MAX_VALUE - intervalTicks ? Long.MAX_VALUE : tick + intervalTicks;
        return true;
    }

    /** Cancels a failed door attempt but keeps a short reverse-walk request to leave its portal blocks. */
    public synchronized void beginPortalTimeoutExit(ResourceKey<Level> dimension, long tick, int exitTicks,
                                                    int searchCooldownTicks) {
        if (disposed) {
            return;
        }
        portalPhase = PortalPhase.NONE;
        targetPortalPos = null;
        portalTicks = 0;
        lastPortalCounterTick = tick;
        if (dimension != null) {
            updateLastKnownDimension(dimension);
        }
        portalAbortExitTicks = Math.max(0, exitTicks);
        lastPortalAbortTick = Long.MIN_VALUE;
        nextPortalSearchTick = tick > Long.MAX_VALUE - Math.max(1, searchCooldownTicks)
            ? Long.MAX_VALUE : tick + Math.max(1, searchCooldownTicks);
    }

    /** Decrements the timeout-exit request once per Bot tick. */
    public synchronized int advancePortalAbortExitTicks(long tick) {
        if (disposed || portalAbortExitTicks <= 0 || lastPortalAbortTick == tick) {
            return portalAbortExitTicks;
        }
        lastPortalAbortTick = tick;
        portalAbortExitTicks--;
        return portalAbortExitTicks;
    }

    /** Clears one journey while preserving the operator's portal feature switch. */
    public synchronized void finishPortalJourney(ResourceKey<Level> dimension) {
        if (disposed) {
            return;
        }
        portalPhase = PortalPhase.NONE;
        targetPortalPos = null;
        portalTicks = 0;
        portalAbortExitTicks = 0;
        lastPortalCounterTick = Long.MIN_VALUE;
        lastPortalAbortTick = Long.MIN_VALUE;
        lastPortalSearchTick = Long.MIN_VALUE;
        lastPortalFullSearchTick = Long.MIN_VALUE;
        nextPortalSearchTick = Long.MIN_VALUE;
        if (dimension != null) {
            updateLastKnownDimension(dimension);
        }
    }

    /** Completes an aborted queue/portal exit while preserving its retry cooldown. */
    public synchronized void completePortalTimeoutExit(ResourceKey<Level> dimension) {
        if (disposed) {
            return;
        }
        portalPhase = PortalPhase.NONE;
        targetPortalPos = null;
        portalTicks = 0;
        portalAbortExitTicks = 0;
        lastPortalCounterTick = Long.MIN_VALUE;
        lastPortalAbortTick = Long.MIN_VALUE;
        if (dimension != null) {
            updateLastKnownDimension(dimension);
        }
    }

    /** Resets portal context when a different behavior target or navigation mode is selected. */
    public synchronized void resetPortalTravelContext(boolean clearLeaderPosition) {
        if (disposed) {
            return;
        }
        portalPhase = PortalPhase.NONE;
        targetPortalPos = null;
        portalTicks = 0;
        portalAbortExitTicks = 0;
        lastPortalCounterTick = Long.MIN_VALUE;
        lastPortalAbortTick = Long.MIN_VALUE;
        lastPortalSearchTick = Long.MIN_VALUE;
        lastPortalFullSearchTick = Long.MIN_VALUE;
        nextPortalSearchTick = Long.MIN_VALUE;
        if (clearLeaderPosition) {
            hasLastKnownLeaderPosition = false;
            lastKnownLeaderDimension = null;
            lastKnownLeaderTick = Long.MIN_VALUE;
            lastKnownLeaderX = 0.0D;
            lastKnownLeaderY = 0.0D;
            lastKnownLeaderZ = 0.0D;
        }
    }

    /** Reusable portal search output; call only from this Bot's serialized tick. */
    public BlockPos.MutableBlockPos portalSearchScratch() {
        return portalSearchScratch;
    }

    /** Reusable portal collision probe; call only from this Bot's serialized tick. */
    public BlockPos.MutableBlockPos portalProbeScratch() {
        return portalProbeScratch;
    }

    /** Records one full player-name scan and allows later rescans only on the Bot's stagger phase. */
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

    /** Runs the first guard entity scan immediately and subsequent scans on the assigned Bot phase. */
    public synchronized boolean shouldScanGuardThreats(boolean staggeredTick) {
        if (disposed) {
            return false;
        }
        if (!guardThreatScanInitialized || staggeredTick) {
            guardThreatScanInitialized = true;
            return true;
        }
        return false;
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

    public boolean isEatingSwapPending() {
        return eatingSwapPending;
    }

    public boolean isEatingRestorePending() {
        return eatingRestorePending;
    }

    public boolean isOffhandSwapPending() {
        return offhandSwapPending;
    }

    public synchronized boolean markEatingSwapPending() {
        if (disposed || isEatingNow || eatingSwapPending || eatingRestorePending
            || offhandSwapPending || shieldBlocking) {
            return false;
        }
        eatingSwapPending = true;
        return true;
    }

    public synchronized void setEatingSwapPending(boolean pending) {
        eatingSwapPending = !disposed && pending;
    }

    public synchronized boolean markEatingRestorePending() {
        if (disposed || !isEatingNow || eatingRestorePending) {
            return false;
        }
        eatingRestorePending = true;
        return true;
    }

    public synchronized void setEatingRestorePending(boolean pending) {
        eatingRestorePending = !disposed && pending;
    }

    public synchronized boolean markOffhandSwapPending() {
        if (disposed || offhandSwapPending || isEatingNow || eatingSwapPending || eatingRestorePending
            || shieldBlocking) {
            return false;
        }
        offhandSwapPending = true;
        return true;
    }

    public synchronized void setOffhandSwapPending(boolean pending) {
        offhandSwapPending = !disposed && pending
            && !isEatingNow && !eatingSwapPending && !eatingRestorePending && !shieldBlocking;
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

    public int stuckRecoveryAttempts() {
        return stuckRecoveryAttempts;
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

    /** Runs the first offhand threat scan immediately and staggers later scans across the Bot roster. */
    public synchronized boolean shouldScanOffhandThreats(TickScheduler scheduler) {
        if (disposed || scheduler == null) {
            return false;
        }
        if (!offhandThreatScanInitialized || scheduler.isStaggeredTick(3)) {
            offhandThreatScanInitialized = true;
            return true;
        }
        return false;
    }

    /** Runs the first shield threat scan immediately and staggers later scans across the Bot roster. */
    public synchronized boolean shouldScanShieldThreats(TickScheduler scheduler) {
        if (disposed || scheduler == null) {
            return false;
        }
        if (!shieldThreatScanInitialized || scheduler.isStaggeredTick(3)) {
            shieldThreatScanInitialized = true;
            return true;
        }
        return false;
    }

    /** Throttles expensive offhand/totem entity scans without delaying per-tick state maintenance. */
    public synchronized boolean shouldScanOffhandThreats(long currentTick) {
        return shouldScanAt(currentTick, nextOffhandThreatScanTick, true);
    }

    /** Result of the latest two-tick offhand entity scan, reused by paced transaction predicates. */
    public boolean offhandEntityThreatDetected() {
        return offhandEntityThreatDetected;
    }

    public synchronized void setOffhandEntityThreatDetected(boolean detected) {
        offhandEntityThreatDetected = !disposed && detected;
    }

    /** Throttles expensive shield/projectile scans while preserving immediate exclusion checks. */
    public synchronized boolean shouldScanShieldThreats(long currentTick) {
        return shouldScanAt(currentTick, nextShieldThreatScanTick, false);
    }

    private boolean shouldScanAt(long currentTick, long nextScanTick, boolean offhand) {
        if (disposed || currentTick < nextScanTick) {
            return false;
        }
        var interval = SURVIVAL_SCAN_INTERVAL_TICKS;
        var nextTick = currentTick > Long.MAX_VALUE - interval ? Long.MAX_VALUE : currentTick + interval;
        if (offhand) {
            nextOffhandThreatScanTick = nextTick;
        } else {
            nextShieldThreatScanTick = nextTick;
        }
        return true;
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

    /** Camera animation is isolated per Bot and owns its own reusable timing state. */
    public SmoothCameraHelper smoothCameraHelper() {
        return smoothCameraHelper;
    }

    /** Engineering switches, target coordinates, and position scratch are isolated per Bot. */
    public EngineeringState engineeringState() {
        return engineeringState;
    }

    public boolean smoothCameraEnabled() {
        return smoothCameraHelper.isEnabled();
    }

    public synchronized void setSmoothCameraEnabled(boolean enabled) {
        if (disposed) {
            return;
        }
        smoothCameraHelper.setEnabled(enabled);
    }

    public boolean bridgeEnabled() {
        return engineeringState.bridgeEnabled();
    }

    public synchronized void setBridgeEnabled(boolean enabled) {
        if (!disposed && engineeringState.bridgeEnabled() != enabled) {
            engineeringState.setBridgeEnabled(enabled);
            if (!enabled) {
                engineeringState.requestBridgeCancel();
            }
            needsInputReset = true;
        }
    }

    public boolean scaffoldEnabled() {
        return engineeringState.scaffoldEnabled();
    }

    public synchronized void setScaffoldEnabled(boolean enabled) {
        if (!disposed && engineeringState.scaffoldEnabled() != enabled) {
            engineeringState.setScaffoldEnabled(enabled);
            needsInputReset = true;
        }
    }

    public boolean isClearActive() {
        return engineeringState.clearActive();
    }

    public synchronized void startClear(int distance) {
        ensureActive();
        engineeringState.startClear(distance);
        engineeringState.requestBridgeCancel();
        needsInputReset = true;
    }

    public synchronized boolean stopClear() {
        var stopped = engineeringState.stopClear();
        if (stopped) {
            needsInputReset = true;
        }
        return stopped;
    }

    public synchronized void startFollow(String playerName, double stopDistance) {
        ensureActive();
        targetName = requireName(playerName);
        resetTargetVelocityPrediction();
        resetTargetPlayerLookup();
        resetPortalTravelContext(true);
        followStopDistance = stopDistance;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        guardThreatScanInitialized = false;
        engineeringState.stopClear();
        engineeringState.requestBridgeCancel();
        mode = BehaviorMode.FOLLOW;
        needsInputReset = true;
    }

    public synchronized void startGoto(double x, double y, double z) {
        ensureActive();
        targetName = null;
        resetTargetVelocityPrediction();
        resetTargetPlayerLookup();
        resetPortalTravelContext(true);
        gotoX = x;
        gotoY = y;
        gotoZ = z;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        guardThreatScanInitialized = false;
        engineeringState.stopClear();
        engineeringState.requestBridgeCancel();
        mode = BehaviorMode.GOTO;
        needsInputReset = true;
    }

    public synchronized void startAttack(String playerName) {
        ensureActive();
        targetName = requireName(playerName);
        resetTargetVelocityPrediction();
        resetTargetPlayerLookup();
        resetPortalTravelContext(true);
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        guardThreatScanInitialized = false;
        engineeringState.stopClear();
        engineeringState.requestBridgeCancel();
        mode = BehaviorMode.ATTACK;
        needsInputReset = true;
    }

    public synchronized void startGuard(String playerName, double radius) {
        ensureActive();
        targetName = requireName(playerName);
        resetTargetVelocityPrediction();
        resetTargetPlayerLookup();
        resetPortalTravelContext(true);
        guardRadius = radius;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        guardThreatScanInitialized = false;
        engineeringState.stopClear();
        engineeringState.requestBridgeCancel();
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
        resetTargetVelocityPrediction();
        resetTargetPlayerLookup();
        resetPortalTravelContext(true);
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        guardThreatScanInitialized = false;
        smoothCameraHelper.reset();
        engineeringState.stopClear();
        engineeringState.requestBridgeCancel();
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
            || shieldReturnHealth < lowHealth + MIN_HEALTH_HYSTERESIS || shieldReturnHealth > 100.0F) {
            throw new IllegalArgumentException("health thresholds must satisfy 1 <= low and low + "
                + MIN_HEALTH_HYSTERESIS + " <= return <= 100");
        }
        lowHpTotemThreshold = lowHealth;
        shieldReturnHealthThreshold = shieldReturnHealth;
    }

    /** Configures the shield-return health while preserving the low-health totem threshold. */
    public synchronized void setShieldReturnHealthThreshold(float health) {
        if (!Float.isFinite(health)
            || health < lowHpTotemThreshold + MIN_HEALTH_HYSTERESIS || health > 100.0F) {
            throw new IllegalArgumentException("shield return health must be at least " + MIN_HEALTH_HYSTERESIS
                + " points above the totem threshold and at most 100");
        }
        shieldReturnHealthThreshold = health;
    }

    public synchronized void setLowHpTotemThreshold(float health) {
        if (!Float.isFinite(health) || health < 1.0F || health > 40.0F
            || health + MIN_HEALTH_HYSTERESIS > shieldReturnHealthThreshold) {
            throw new IllegalArgumentException("totem threshold must be at least 1 and at least "
                + MIN_HEALTH_HYSTERESIS + " points below shield return health");
        }
        lowHpTotemThreshold = health;
    }

    public synchronized void setShieldBlocking(boolean blocking, boolean previousUseKeyDown) {
        if (blocking && (disposed || isEatingNow || eatingSwapPending || eatingRestorePending || offhandSwapPending)) {
            shieldBlocking = false;
            previousShieldUseKeyDown = false;
            return;
        }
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

    /** Smooths and bounds one target's velocity for short-horizon lead prediction. */
    public synchronized void updateSmoothedTargetVelocity(
        int entityId,
        double velocityX,
        double velocityY,
        double velocityZ
    ) {
        var boundedX = finiteOrZero(velocityX);
        var boundedY = Math.max(-0.6D, Math.min(0.6D, finiteOrZero(velocityY)));
        var boundedZ = finiteOrZero(velocityZ);
        var horizontalSpeedSquared = boundedX * boundedX + boundedZ * boundedZ;
        var maxHorizontalSpeed = 0.8D;
        if (horizontalSpeedSquared > maxHorizontalSpeed * maxHorizontalSpeed) {
            var scale = maxHorizontalSpeed / Math.sqrt(horizontalSpeedSquared);
            boundedX *= scale;
            boundedZ *= scale;
        }

        if (!hasSmoothedTargetVelocity || targetVelocityEntityId != entityId) {
            smoothedTargetVelocityX = boundedX;
            smoothedTargetVelocityY = boundedY;
            smoothedTargetVelocityZ = boundedZ;
            targetVelocityEntityId = entityId;
            hasSmoothedTargetVelocity = true;
            return;
        }

        var smoothing = 0.35D;
        smoothedTargetVelocityX += (boundedX - smoothedTargetVelocityX) * smoothing;
        smoothedTargetVelocityY += (boundedY - smoothedTargetVelocityY) * smoothing;
        smoothedTargetVelocityZ += (boundedZ - smoothedTargetVelocityZ) * smoothing;
    }

    public double smoothedTargetVelocityX() {
        return smoothedTargetVelocityX;
    }

    public double smoothedTargetVelocityY() {
        return smoothedTargetVelocityY;
    }

    public double smoothedTargetVelocityZ() {
        return smoothedTargetVelocityZ;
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
            stuckRecoveryAttempts = 0;
            stuckJumpRequested = false;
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
            stuckRecoveryAttempts = 0;
            stuckJumpRequested = false;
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
        if (stuckRecoveryAttempts < Integer.MAX_VALUE) {
            stuckRecoveryAttempts++;
        }
        if ((stuckRecoveryAttempts & 1) == 0) {
            stuckJumpRequested = true;
        }
        return sidestepLeft ? -1 : 1;
    }

    /** Consumes the jump request raised after repeated failed lateral recovery attempts. */
    public synchronized boolean consumeStuckJumpRequest() {
        if (!stuckJumpRequested) {
            return false;
        }
        stuckJumpRequested = false;
        return true;
    }

    /** Returns whether a recent probe is still useful for nearly the same heading and nearby position. */
    public synchronized boolean hasReusableMovementHazardProbe(
        long currentTick,
        double x,
        double z,
        double directionX,
        double directionZ
    ) {
        if (disposed || !movementHazardProbeValid || !Double.isFinite(x) || !Double.isFinite(z)
            || !Double.isFinite(directionX) || !Double.isFinite(directionZ)) {
            return false;
        }
        var age = currentTick - movementHazardProbeTick;
        if (age < 0L || age > 2L) {
            return false;
        }
        var dx = x - movementHazardProbeX;
        var dz = z - movementHazardProbeZ;
        var movementSquared = dx * dx + dz * dz;
        var headingDot = directionX * movementHazardProbeDirectionX
            + directionZ * movementHazardProbeDirectionZ;
        return Double.isFinite(movementSquared) && movementSquared <= 1.0D && headingDot >= 0.95D;
    }

    public boolean movementHazardProbeResult() {
        return movementHazardProbeResult;
    }

    public synchronized void recordMovementHazardProbe(
        long tick,
        double x,
        double z,
        double directionX,
        double directionZ,
        boolean hazardous
    ) {
        if (disposed || !Double.isFinite(x) || !Double.isFinite(z)
            || !Double.isFinite(directionX) || !Double.isFinite(directionZ)) {
            movementHazardProbeValid = false;
            return;
        }
        movementHazardProbeTick = tick;
        movementHazardProbeX = x;
        movementHazardProbeZ = z;
        movementHazardProbeDirectionX = directionX;
        movementHazardProbeDirectionZ = directionZ;
        movementHazardProbeResult = hazardous;
        movementHazardProbeValid = true;
    }

    public synchronized void clearMovementHazardProbe() {
        movementHazardProbeValid = false;
        movementHazardProbeResult = false;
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
        if (disposed || isEatingNow || eatingSwapPending || eatingRestorePending
            || offhandSwapPending || shieldBlocking
            || previousSlot < 0 || previousSlot > 8 || foodSlot < 0 || foodSlot > 8) {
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
        portalTravelEnabled = false;
        portalMovementManagedBySwarm = false;
        portalPhase = PortalPhase.NONE;
        targetPortalPos = null;
        portalTicks = 0;
        lastKnownDimension = null;
        lastKnownDimensionString = null;
        lastPortalCounterTick = Long.MIN_VALUE;
        lastPortalSearchTick = Long.MIN_VALUE;
        lastPortalFullSearchTick = Long.MIN_VALUE;
        nextPortalSearchTick = Long.MIN_VALUE;
        portalAbortExitTicks = 0;
        lastPortalAbortTick = Long.MIN_VALUE;
        hasLastKnownLeaderPosition = false;
        lastKnownLeaderX = 0.0D;
        lastKnownLeaderY = 0.0D;
        lastKnownLeaderZ = 0.0D;
        lastKnownLeaderDimension = null;
        lastKnownLeaderTick = Long.MIN_VALUE;
        targetLostTicks = 0;
        guardThreatEntityId = -1;
        resetTargetPlayerLookup();
        guardThreatScanInitialized = false;
        movementHazardProbeValid = false;
        movementHazardProbeResult = false;
        clearEatingSession();
        shieldBlocking = false;
        shieldReleaseTicks = 0;
        shieldAttackWindowOpen = false;
        offhandSwapCooldown = 0;
        offhandSwapPending = false;
        nextOffhandThreatScanTick = 0L;
        nextShieldThreatScanTick = 0L;
        offhandThreatScanInitialized = false;
        shieldThreatScanInitialized = false;
        offhandEntityThreatDetected = false;
        movementAttemptTicks = 0;
        sidestepTicks = 0;
        stuckRecoveryAttempts = 0;
        stuckJumpRequested = false;
        targetVelocityEntityId = Integer.MIN_VALUE;
        hasSmoothedTargetVelocity = false;
        smoothedTargetVelocityX = 0.0D;
        smoothedTargetVelocityY = 0.0D;
        smoothedTargetVelocityZ = 0.0D;
        hasMovementSnapshot = false;
        hazardWarningActive = false;
        smoothCameraHelper.setEnabled(false);
        engineeringState.dispose();
        needsInputReset = false;
    }

    private void clearEatingSession() {
        isEatingNow = false;
        eatingSwapPending = false;
        eatingRestorePending = false;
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

    private void resetTargetPlayerLookup() {
        targetPlayerUuid = null;
        targetNameLookupAttempted = false;
    }

    private void resetTargetVelocityPrediction() {
        targetVelocityEntityId = Integer.MIN_VALUE;
        hasSmoothedTargetVelocity = false;
        smoothedTargetVelocityX = 0.0D;
        smoothedTargetVelocityY = 0.0D;
        smoothedTargetVelocityZ = 0.0D;
    }

    private static double finiteOrZero(double value) {
        return Double.isFinite(value) ? value : 0.0D;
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
