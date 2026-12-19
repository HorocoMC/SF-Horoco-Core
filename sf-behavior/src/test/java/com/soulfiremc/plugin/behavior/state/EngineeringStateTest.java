package com.soulfiremc.plugin.behavior.state;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineeringStateTest {
    @Test
    void cameraAndEngineeringTogglesAreIsolatedPerBehaviorAttachment() {
        var first = new BehaviorState();
        var second = new BehaviorState();

        first.setSmoothCameraEnabled(true);
        first.setBridgeEnabled(true);
        first.setScaffoldEnabled(true);

        assertTrue(first.smoothCameraEnabled());
        assertTrue(first.bridgeEnabled());
        assertTrue(first.scaffoldEnabled());
        assertFalse(second.smoothCameraEnabled());
        assertFalse(second.bridgeEnabled());
        assertFalse(second.scaffoldEnabled());
    }

    @Test
    void clearOperationIsBoundedAndCanBeStoppedByChangingBehavior() {
        var state = new BehaviorState();

        state.startClear(4);
        assertTrue(state.isClearActive());
        assertEquals(4, state.engineeringState().clearDistance());
        assertThrows(IllegalArgumentException.class, () -> state.startClear(0));
        assertThrows(IllegalArgumentException.class, () -> state.startClear(5));

        state.startFollow("Alex", 2.5D);
        assertFalse(state.isClearActive());
        assertEquals(BehaviorMode.FOLLOW, state.mode());
    }

    @Test
    void bridgePlacementRequiresConfirmationAndRetainsTheHotbarRestoreSlot() {
        var engineering = new EngineeringState();
        assertEquals(EngineeringState.BridgePhase.IDLE, engineering.bridgePhase());
        assertTrue(engineering.beginBridgePlacement(10, 63, -4, 2, 5, 18L));
        assertEquals(EngineeringState.BridgePhase.CONFIRMING, engineering.bridgePhase());
        assertTrue(engineering.bridgePlacementPending());
        assertEquals(10, engineering.bridgeTargetX());
        assertEquals(63, engineering.bridgeTargetY());
        assertEquals(-4, engineering.bridgeTargetZ());
        assertEquals(2, engineering.bridgePreviousHotbarSlot());
        assertEquals(5, engineering.bridgeUsedHotbarSlot());
        assertEquals(18L, engineering.bridgeConfirmationDeadlineTick());

        engineering.requestBridgeCancel();
        assertTrue(engineering.consumeBridgeCancelRequest());
        assertFalse(engineering.consumeBridgeCancelRequest());
        engineering.clearBridgePlacement();
        assertFalse(engineering.bridgePlacementPending());
        assertEquals(-1, engineering.bridgePreviousHotbarSlot());
    }

    @Test
    void miningActionHasOneStartThenDiggingAndDestroyedPhases() {
        var engineering = new EngineeringState();
        var mutable = new BlockPos.MutableBlockPos().set(4, 65, -3);
        engineering.setMiningTarget(mutable, Direction.EAST, 2, 5, 14);
        mutable.set(100, 100, 100);

        assertEquals(EngineeringState.MiningPhase.STARTING, engineering.miningPhase());
        assertEquals(14, engineering.expectedMiningTicks());
        assertEquals(new BlockPos(4, 65, -3), engineering.miningPosition());
        engineering.advanceMiningTick();
        assertEquals(EngineeringState.MiningPhase.DIGGING, engineering.miningPhase());
        assertEquals(1, engineering.miningTicksElapsed());
        assertTrue(engineering.markMiningDestroyed());
        assertEquals(EngineeringState.MiningPhase.DESTROYED, engineering.miningPhase());
        assertFalse(engineering.markMiningDestroyed());
        engineering.clearMiningTarget();
        assertEquals(EngineeringState.MiningPhase.IDLE, engineering.miningPhase());
        assertFalse(engineering.miningActive());
    }

    @Test
    void miningBlacklistIsDimensionScopedAndExpiresAfterSixtySeconds() {
        var engineering = new EngineeringState();
        var position = new BlockPos(14, 64, -8);
        var startNanos = 2_000_000_000L;

        engineering.blacklistMiningTarget(position, Level.OVERWORLD, startNanos);

        assertTrue(engineering.isMiningTargetBlacklisted(position, Level.OVERWORLD, startNanos));
        assertFalse(engineering.isMiningTargetBlacklisted(position, Level.NETHER, startNanos));
        assertTrue(engineering.isMiningTargetBlacklisted(position, Level.OVERWORLD,
            startNanos + EngineeringState.MINING_BLACKLIST_DURATION_NANOS - 1L));
        assertFalse(engineering.isMiningTargetBlacklisted(position, Level.OVERWORLD,
            startNanos + EngineeringState.MINING_BLACKLIST_DURATION_NANOS));
    }

    @Test
    void clearStopAndDisposeResetTransientEngineeringState() {
        var state = new BehaviorState();
        state.startClear(2);
        assertTrue(state.stopClear());
        assertFalse(state.isClearActive());
        assertFalse(state.stopClear());

        state.setBridgeEnabled(true);
        state.setScaffoldEnabled(true);
        state.setSmoothCameraEnabled(true);
        state.dispose();

        assertFalse(state.bridgeEnabled());
        assertFalse(state.scaffoldEnabled());
        assertFalse(state.smoothCameraEnabled());
        assertFalse(state.isClearActive());
    }
}
