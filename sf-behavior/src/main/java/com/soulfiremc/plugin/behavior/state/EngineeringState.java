package com.soulfiremc.plugin.behavior.state;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/** Per-Bot settings and reusable scratch storage for explicitly enabled engineering actions. */
public final class EngineeringState {
    public static final int DEFAULT_CLEAR_DISTANCE = 3;
    public static final int MAX_CLEAR_DISTANCE = 4;
    public static final int MAX_SCAFFOLD_STEPS = 3;
    public static final long MINING_BLACKLIST_DURATION_NANOS = 60_000_000_000L;
    private static final int MINING_BLACKLIST_CAPACITY = 64;

    private volatile boolean bridgeEnabled;
    private volatile boolean scaffoldEnabled;
    private volatile boolean clearActive;
    private volatile int clearDistance = DEFAULT_CLEAR_DISTANCE;

    private volatile long nextBridgeAttemptTick;
    private volatile boolean bridgeMaterialWarningSent;
    private volatile boolean bridgeSafetyWarningSent;
    private volatile BridgePhase bridgePhase = BridgePhase.IDLE;
    private volatile int bridgeTargetX;
    private volatile int bridgeTargetY;
    private volatile int bridgeTargetZ;
    private volatile int bridgePreviousHotbarSlot = -1;
    private volatile int bridgeUsedHotbarSlot = -1;
    private volatile long bridgeConfirmationDeadlineTick;
    private volatile boolean bridgeCancelRequested;

    private volatile boolean scaffoldPlacedThisJump;
    private volatile boolean scaffoldWarningSent;
    private volatile int scaffoldCooldownTicks;
    private volatile int scaffoldSteps;

    private volatile MiningPhase miningPhase = MiningPhase.IDLE;
    private volatile int expectedMiningTicks;
    private volatile int miningTicksElapsed;
    private volatile int miningX;
    private volatile int miningY;
    private volatile int miningZ;
    private volatile BlockPos miningPosition;
    private volatile Direction miningFace = Direction.NORTH;
    private volatile int previousHotbarSlot = -1;
    private volatile int toolHotbarSlot = -1;

    private final long[] miningBlacklistPositions = new long[MINING_BLACKLIST_CAPACITY];
    private final long[] miningBlacklistExpiresAtNanos = new long[MINING_BLACKLIST_CAPACITY];
    private final ResourceKey<?>[] miningBlacklistWorldKeys = new ResourceKey<?>[MINING_BLACKLIST_CAPACITY];
    private final boolean[] miningBlacklistOccupied = new boolean[MINING_BLACKLIST_CAPACITY];
    private int miningBlacklistCursor;
    private int miningBlacklistCount;

    private final BlockPos.MutableBlockPos positionScratch = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos supportScratch = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos probeScratch = new BlockPos.MutableBlockPos();

    public boolean bridgeEnabled() {
        return bridgeEnabled;
    }

    public void setBridgeEnabled(boolean enabled) {
        bridgeEnabled = enabled;
        if (!enabled) {
            nextBridgeAttemptTick = 0L;
            bridgeMaterialWarningSent = false;
            bridgeSafetyWarningSent = false;
        }
    }

    public boolean scaffoldEnabled() {
        return scaffoldEnabled;
    }

    public void setScaffoldEnabled(boolean enabled) {
        scaffoldEnabled = enabled;
        if (!enabled) {
            resetScaffoldProgress();
        }
    }

    public boolean clearActive() {
        return clearActive;
    }

    public int clearDistance() {
        return clearDistance;
    }

    /** Starts a bounded, explicit one-shot path clear. */
    public synchronized void startClear(int distance) {
        if (distance < 1 || distance > MAX_CLEAR_DISTANCE) {
            throw new IllegalArgumentException("clear distance must be between 1 and " + MAX_CLEAR_DISTANCE);
        }
        clearDistance = distance;
        clearActive = true;
    }

    public synchronized boolean stopClear() {
        var wasActive = clearActive || miningPhase != MiningPhase.IDLE;
        clearActive = false;
        return wasActive;
    }

    public long nextBridgeAttemptTick() {
        return nextBridgeAttemptTick;
    }

    public BridgePhase bridgePhase() {
        return bridgePhase;
    }

    public boolean bridgePlacementPending() {
        return bridgePhase != BridgePhase.IDLE;
    }

    public int bridgeTargetX() {
        return bridgeTargetX;
    }

    public int bridgeTargetY() {
        return bridgeTargetY;
    }

    public int bridgeTargetZ() {
        return bridgeTargetZ;
    }

    public int bridgePreviousHotbarSlot() {
        return bridgePreviousHotbarSlot;
    }

    public int bridgeUsedHotbarSlot() {
        return bridgeUsedHotbarSlot;
    }

    public long bridgeConfirmationDeadlineTick() {
        return bridgeConfirmationDeadlineTick;
    }

    /** Starts one confirmation-gated placement and records enough state to restore its hotbar slot. */
    public synchronized boolean beginBridgePlacement(
        int x,
        int y,
        int z,
        int previousHotbarSlot,
        int usedHotbarSlot,
        long confirmationDeadlineTick
    ) {
        if (bridgePhase != BridgePhase.IDLE
            || previousHotbarSlot < 0 || previousHotbarSlot > 8
            || usedHotbarSlot < 0 || usedHotbarSlot > 8) {
            return false;
        }
        bridgeTargetX = x;
        bridgeTargetY = y;
        bridgeTargetZ = z;
        bridgePreviousHotbarSlot = previousHotbarSlot;
        bridgeUsedHotbarSlot = usedHotbarSlot;
        bridgeConfirmationDeadlineTick = Math.max(0L, confirmationDeadlineTick);
        bridgePhase = BridgePhase.CONFIRMING;
        bridgeCancelRequested = false;
        return true;
    }

    /** Marks a pending placement for restoration on the next serialized Bot tick. */
    public synchronized void requestBridgeCancel() {
        if (bridgePhase != BridgePhase.IDLE) {
            bridgeCancelRequested = true;
        }
    }

    public synchronized boolean consumeBridgeCancelRequest() {
        if (!bridgeCancelRequested) {
            return false;
        }
        bridgeCancelRequested = false;
        return true;
    }

    /** Clears confirmation state after success, timeout, or interruption. */
    public synchronized void clearBridgePlacement() {
        bridgePhase = BridgePhase.IDLE;
        bridgeTargetX = 0;
        bridgeTargetY = 0;
        bridgeTargetZ = 0;
        bridgePreviousHotbarSlot = -1;
        bridgeUsedHotbarSlot = -1;
        bridgeConfirmationDeadlineTick = 0L;
        bridgeCancelRequested = false;
    }

    public void setNextBridgeAttemptTick(long tick) {
        nextBridgeAttemptTick = Math.max(0L, tick);
    }

    /** Edge-triggered warning flag; reset when the path becomes safe or the feature is disabled. */
    public boolean markBridgeMaterialWarning() {
        if (bridgeMaterialWarningSent) {
            return false;
        }
        bridgeMaterialWarningSent = true;
        return true;
    }

    public boolean markBridgeSafetyWarning() {
        if (bridgeSafetyWarningSent) {
            return false;
        }
        bridgeSafetyWarningSent = true;
        return true;
    }

    public void resetBridgeWarnings() {
        bridgeMaterialWarningSent = false;
        bridgeSafetyWarningSent = false;
    }

    public boolean scaffoldPlacedThisJump() {
        return scaffoldPlacedThisJump;
    }

    public void setScaffoldPlacedThisJump(boolean placed) {
        scaffoldPlacedThisJump = placed;
    }

    public boolean markScaffoldWarning() {
        if (scaffoldWarningSent) {
            return false;
        }
        scaffoldWarningSent = true;
        return true;
    }

    public void resetScaffoldWarning() {
        scaffoldWarningSent = false;
    }

    public int scaffoldCooldownTicks() {
        return scaffoldCooldownTicks;
    }

    public void setScaffoldCooldownTicks(int ticks) {
        scaffoldCooldownTicks = Math.max(0, ticks);
    }

    public void tickScaffoldCooldown() {
        if (scaffoldCooldownTicks > 0) {
            scaffoldCooldownTicks--;
        }
    }

    public int scaffoldSteps() {
        return scaffoldSteps;
    }

    public void incrementScaffoldSteps() {
        if (scaffoldSteps < Integer.MAX_VALUE) {
            scaffoldSteps++;
        }
    }

    public void resetScaffoldProgress() {
        scaffoldPlacedThisJump = false;
        scaffoldWarningSent = false;
        scaffoldCooldownTicks = 0;
        scaffoldSteps = 0;
    }

    public boolean miningActive() {
        return miningPhase != MiningPhase.IDLE;
    }

    public MiningPhase miningPhase() {
        return miningPhase;
    }

    public int expectedMiningTicks() {
        return expectedMiningTicks;
    }

    public int miningTicksElapsed() {
        return miningTicksElapsed;
    }

    public int miningX() {
        return miningX;
    }

    public int miningY() {
        return miningY;
    }

    public int miningZ() {
        return miningZ;
    }

    public BlockPos miningPosition() {
        return miningPosition;
    }

    public Direction miningFace() {
        return miningFace;
    }

    public int previousHotbarSlot() {
        return previousHotbarSlot;
    }

    public int toolHotbarSlot() {
        return toolHotbarSlot;
    }

    /** Stores an immutable target and starts the one-shot STARTING phase. */
    public synchronized void setMiningTarget(
        BlockPos position,
        Direction face,
        int previousSlot,
        int toolSlot,
        int expectedTicks
    ) {
        if (position == null) {
            clearMiningTarget();
            return;
        }
        miningX = position.getX();
        miningY = position.getY();
        miningZ = position.getZ();
        miningPosition = new BlockPos(position.getX(), position.getY(), position.getZ());
        miningFace = face == null ? Direction.NORTH : face;
        previousHotbarSlot = previousSlot;
        toolHotbarSlot = toolSlot;
        expectedMiningTicks = Math.max(1, expectedTicks);
        miningTicksElapsed = 0;
        miningPhase = MiningPhase.STARTING;
    }

    /** Compatibility overload for integrations that do not track a hardness estimate. */
    public void setMiningTarget(BlockPos position, Direction face, int previousSlot, int toolSlot) {
        setMiningTarget(position, face, previousSlot, toolSlot, 1);
    }

    /** Advances STARTING to DIGGING exactly once and saturates the elapsed tick counter. */
    public synchronized void advanceMiningTick() {
        if (miningPhase == MiningPhase.STARTING) {
            miningPhase = MiningPhase.DIGGING;
        }
        if ((miningPhase == MiningPhase.STARTING || miningPhase == MiningPhase.DIGGING)
            && miningTicksElapsed < Integer.MAX_VALUE) {
            miningTicksElapsed++;
        }
    }

    /** Marks server/client-confirmed removal without sending another START action. */
    public synchronized boolean markMiningDestroyed() {
        if (miningPhase == MiningPhase.IDLE || miningPhase == MiningPhase.DESTROYED) {
            return false;
        }
        miningPhase = MiningPhase.DESTROYED;
        return true;
    }

    public synchronized void clearMiningTarget() {
        miningPhase = MiningPhase.IDLE;
        expectedMiningTicks = 0;
        miningTicksElapsed = 0;
        miningX = 0;
        miningY = 0;
        miningZ = 0;
        miningPosition = null;
        miningFace = Direction.NORTH;
        previousHotbarSlot = -1;
        toolHotbarSlot = -1;
    }

    /** Returns whether a coordinate is temporarily excluded from mining and direct movement. */
    public synchronized boolean isMiningTargetBlacklisted(
        BlockPos position,
        ResourceKey<Level> worldKey,
        long nowNanos
    ) {
        if (position == null || worldKey == null || miningBlacklistCount == 0) {
            return false;
        }
        var packedPosition = position.asLong();
        for (var index = 0; index < MINING_BLACKLIST_CAPACITY; index++) {
            if (!miningBlacklistOccupied[index]) {
                continue;
            }
            if (isBlacklistExpired(nowNanos, miningBlacklistExpiresAtNanos[index])) {
                clearMiningBlacklistEntry(index);
                continue;
            }
            if (miningBlacklistPositions[index] == packedPosition
                && worldKey.equals(miningBlacklistWorldKeys[index])) {
                return true;
            }
        }
        return false;
    }

    /**
     * Blacklists an unbreakable coordinate for sixty seconds in one dimension. The bounded ring
     * evicts the oldest slot only when all entries are still live, avoiding tick-time collections.
     */
    public synchronized void blacklistMiningTarget(
        BlockPos position,
        ResourceKey<Level> worldKey,
        long nowNanos
    ) {
        if (position == null || worldKey == null) {
            return;
        }
        var packedPosition = position.asLong();
        var reusableIndex = -1;
        var matchingIndex = -1;
        for (var index = 0; index < MINING_BLACKLIST_CAPACITY; index++) {
            if (!miningBlacklistOccupied[index]) {
                if (reusableIndex < 0) {
                    reusableIndex = index;
                }
                continue;
            }
            if (isBlacklistExpired(nowNanos, miningBlacklistExpiresAtNanos[index])) {
                clearMiningBlacklistEntry(index);
                if (reusableIndex < 0) {
                    reusableIndex = index;
                }
                continue;
            }
            if (miningBlacklistPositions[index] == packedPosition
                && worldKey.equals(miningBlacklistWorldKeys[index])) {
                matchingIndex = index;
                break;
            }
        }

        var index = matchingIndex >= 0 ? matchingIndex : reusableIndex;
        if (index < 0) {
            index = miningBlacklistCursor;
            miningBlacklistCursor = (miningBlacklistCursor + 1) % MINING_BLACKLIST_CAPACITY;
        }
        var wasOccupied = miningBlacklistOccupied[index];
        miningBlacklistPositions[index] = packedPosition;
        miningBlacklistExpiresAtNanos[index] = saturatingAdd(nowNanos, MINING_BLACKLIST_DURATION_NANOS);
        miningBlacklistWorldKeys[index] = worldKey;
        miningBlacklistOccupied[index] = true;
        if (!wasOccupied) {
            miningBlacklistCount++;
        }
    }

    private static boolean isBlacklistExpired(long nowNanos, long expiresAtNanos) {
        return nowNanos - expiresAtNanos >= 0L;
    }

    private static long saturatingAdd(long value, long increment) {
        return value > Long.MAX_VALUE - increment ? Long.MAX_VALUE : value + increment;
    }

    private void clearMiningBlacklistEntry(int index) {
        if (miningBlacklistOccupied[index]) {
            miningBlacklistCount--;
        }
        miningBlacklistPositions[index] = 0L;
        miningBlacklistExpiresAtNanos[index] = 0L;
        miningBlacklistWorldKeys[index] = null;
        miningBlacklistOccupied[index] = false;
    }

    private void clearMiningBlacklist() {
        for (var index = 0; index < MINING_BLACKLIST_CAPACITY; index++) {
            clearMiningBlacklistEntry(index);
        }
        miningBlacklistCursor = 0;
        miningBlacklistCount = 0;
    }

    /** Reusable position scratch values; only access on this Bot's serialized tick thread. */
    public BlockPos.MutableBlockPos positionScratch() {
        return positionScratch;
    }

    public BlockPos.MutableBlockPos supportScratch() {
        return supportScratch;
    }

    public BlockPos.MutableBlockPos probeScratch() {
        return probeScratch;
    }

    /** Clears transient state on BotContext disposal without allocating replacement buffers. */
    public synchronized void dispose() {
        bridgeEnabled = false;
        scaffoldEnabled = false;
        clearActive = false;
        clearDistance = DEFAULT_CLEAR_DISTANCE;
        nextBridgeAttemptTick = 0L;
        bridgeMaterialWarningSent = false;
        bridgeSafetyWarningSent = false;
        clearBridgePlacement();
        resetScaffoldProgress();
        clearMiningTarget();
        clearMiningBlacklist();
        positionScratch.set(0, 0, 0);
        supportScratch.set(0, 0, 0);
        probeScratch.set(0, 0, 0);
    }

    public enum BridgePhase {
        IDLE,
        CONFIRMING
    }

    public enum MiningPhase {
        IDLE,
        STARTING,
        DIGGING,
        DESTROYED
    }
}
