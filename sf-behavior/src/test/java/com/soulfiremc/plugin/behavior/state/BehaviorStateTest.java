package com.soulfiremc.plugin.behavior.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BehaviorStateTest {
    @Test
    void defaultsArePerBotSafeAndSurvivalFeaturesAreEnabled() {
        var state = new BehaviorState();

        assertEquals(BehaviorMode.IDLE, state.mode());
        assertTrue(state.portalTravelEnabled());
        assertEquals(BehaviorState.PortalPhase.NONE, state.portalPhase());
        assertEquals(0, state.portalTicks());
        assertFalse(state.autoCriticals());
        assertTrue(state.autoTotem());
        assertTrue(state.autoEat());
        assertEquals(10.0F, state.lowHpTotemThreshold());
        assertEquals(14.0F, state.shieldReturnHealthThreshold());
        assertFalse(state.isEatingNow());
        assertFalse(state.isShieldBlocking());
        assertEquals(-1, state.previousHotbarSlot());
        assertEquals(0, state.offhandSwapCooldown());
    }

    @Test
    void totemSwapCooldownTicksDownAndCanBeReset() {
        var state = new BehaviorState();
        state.setOffhandSwapCooldown(4);

        state.tickOffhandSwapCooldown();
        assertEquals(3, state.offhandSwapCooldown());
        state.tickOffhandSwapCooldown();
        assertEquals(2, state.offhandSwapCooldown());
        state.setOffhandSwapCooldown(1);
        state.tickOffhandSwapCooldown();
        assertEquals(0, state.offhandSwapCooldown());
    }

    @Test
    void shieldHealthThresholdsValidateRecoveryHysteresis() {
        var state = new BehaviorState();

        state.setLowHpTotemThreshold(8.0F);
        state.setShieldReturnHealthThreshold(16.0F);
        assertEquals(8.0F, state.lowHpTotemThreshold());
        assertEquals(16.0F, state.shieldReturnHealthThreshold());

        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, () -> state.setShieldReturnHealthThreshold(8.0F));
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, () -> state.setLowHpTotemThreshold(17.0F));
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, () -> state.setTotemHealthThresholds(8.0F, 11.99F));

        state.setTotemHealthThresholds(8.0F, 12.0F);
        assertEquals(4.0F, state.shieldReturnHealthThreshold() - state.lowHpTotemThreshold());
    }

    @Test
    void offhandAndShieldThreatScansRunAtTwoTickIntervalsIndependently() {
        var state = new BehaviorState();

        assertTrue(state.shouldScanOffhandThreats(1L));
        assertFalse(state.shouldScanOffhandThreats(2L));
        assertTrue(state.shouldScanOffhandThreats(3L));
        assertTrue(state.shouldScanShieldThreats(3L));
        assertFalse(state.shouldScanShieldThreats(4L));
        assertTrue(state.shouldScanShieldThreats(5L));
    }

    @Test
    void fullEntityScansAreStaggeredWhileCachedTargetsRemainAvailable() {
        var state = new BehaviorState();
        assertTrue(state.shouldLookupTargetByName(false));
        assertFalse(state.shouldLookupTargetByName(false));
        assertTrue(state.shouldLookupTargetByName(true));
        assertTrue(state.shouldScanGuardThreats(false));
        assertFalse(state.shouldScanGuardThreats(false));
        assertTrue(state.shouldScanGuardThreats(true));
    }

    @Test
    void offhandThreatSnapshotCanBeReusedBetweenBoundedEntityScans() {
        var state = new BehaviorState();
        assertTrue(state.shouldScanOffhandThreats(1L));
        state.setOffhandEntityThreatDetected(true);

        assertFalse(state.shouldScanOffhandThreats(2L));
        assertTrue(state.offhandEntityThreatDetected());
        assertTrue(state.shouldScanOffhandThreats(3L));
        state.setOffhandEntityThreatDetected(false);
        assertFalse(state.offhandEntityThreatDetected());

        state.setOffhandEntityThreatDetected(true);
        state.dispose();
        assertFalse(state.offhandEntityThreatDetected());
    }

    @Test
    void eatingShieldAndOffhandSwapStatesAreMutuallyExclusive() {
        var state = new BehaviorState();
        state.setShieldBlocking(true, false);
        assertFalse(state.beginEating(0, 1));
        assertFalse(state.markOffhandSwapPending());

        state.setShieldBlocking(false, false);
        assertTrue(state.beginEating(0, 1));
        assertFalse(state.markOffhandSwapPending());
        assertFalse(state.beginEating(0, 2));
        state.finishEating();

        assertTrue(state.markOffhandSwapPending());
        assertFalse(state.beginEating(0, 2));
        state.setOffhandSwapPending(false);
        assertFalse(state.beginEating(-1, 2));
        assertFalse(state.beginEating(0, 9));
        assertTrue(state.beginEating(0, 2));
    }

    @Test
    void shieldReleaseWindowOpensOnlyForOneCombatTick() {
        var state = new BehaviorState();
        state.setShieldReleaseTicks(1);

        assertTrue(state.consumeShieldReleaseTick());
        state.setShieldAttackWindowOpen(true);
        assertTrue(state.consumeShieldAttackWindow());
        assertFalse(state.consumeShieldAttackWindow());
        assertFalse(state.consumeShieldReleaseTick());
    }

    @Test
    void stuckRecoveryAlternatesSidestepAndHazardWarningsAreEdgeTriggered() {
        var state = new BehaviorState();
        assertEquals(0, state.updateMovementProgress(0.0D, 0.0D, true));
        for (var tick = 0; tick < 19; tick++) {
            assertEquals(0, state.updateMovementProgress(0.0D, 0.0D, true));
        }
        assertEquals(-1, state.updateMovementProgress(0.0D, 0.0D, true));
        assertTrue(state.markMovementHazard(true));
        assertFalse(state.markMovementHazard(true));
        assertFalse(state.markMovementHazard(false));
        assertTrue(state.markMovementHazard(true));
    }

    @Test
    void movementHazardProbeIsReusedOnlyForRecentNearbySimilarHeadings() {
        var state = new BehaviorState();
        state.recordMovementHazardProbe(10L, 5.0D, 8.0D, 0.0D, 1.0D, true);

        assertTrue(state.hasReusableMovementHazardProbe(12L, 5.5D, 8.0D, 0.0D, 1.0D));
        assertTrue(state.movementHazardProbeResult());
        assertFalse(state.hasReusableMovementHazardProbe(13L, 5.5D, 8.0D, 0.0D, 1.0D));
        assertFalse(state.hasReusableMovementHazardProbe(11L, 5.5D, 8.0D, 1.0D, 0.0D));
        state.clearMovementHazardProbe();
        assertFalse(state.hasReusableMovementHazardProbe(11L, 5.0D, 8.0D, 0.0D, 1.0D));
    }

    @Test
    void repeatedStallsAlternateSidestepsAndRequestAJumpAfterTwoFailedRecoveries() {
        var state = new BehaviorState();
        assertEquals(0, state.updateMovementProgress(0.0D, 0.0D, true));
        for (var tick = 0; tick < 19; tick++) {
            assertEquals(0, state.updateMovementProgress(0.0D, 0.0D, true));
        }
        assertEquals(-1, state.updateMovementProgress(0.0D, 0.0D, true));
        assertEquals(1, state.stuckRecoveryAttempts());
        assertFalse(state.consumeStuckJumpRequest());

        for (var tick = 0; tick < 19; tick++) {
            assertEquals(-1, state.updateMovementProgress(0.0D, 0.0D, true));
        }
        for (var tick = 0; tick < 19; tick++) {
            assertEquals(0, state.updateMovementProgress(0.0D, 0.0D, true));
        }
        assertEquals(1, state.updateMovementProgress(0.0D, 0.0D, true));
        assertEquals(2, state.stuckRecoveryAttempts());
        assertTrue(state.consumeStuckJumpRequest());
        assertFalse(state.consumeStuckJumpRequest());
    }

    @Test
    void targetVelocityPredictionIsSmoothedAndClamped() {
        var state = new BehaviorState();
        state.updateSmoothedTargetVelocity(7, 0.4D, 0.2D, 0.0D);
        assertEquals(0.4D, state.smoothedTargetVelocityX(), 1.0E-9D);
        state.updateSmoothedTargetVelocity(7, 0.0D, 0.0D, 0.0D);
        assertEquals(0.26D, state.smoothedTargetVelocityX(), 1.0E-9D);
        assertEquals(0.13D, state.smoothedTargetVelocityY(), 1.0E-9D);

        state.updateSmoothedTargetVelocity(8, 100.0D, 100.0D, -100.0D);
        var horizontalSpeed = Math.hypot(state.smoothedTargetVelocityX(), state.smoothedTargetVelocityZ());
        assertEquals(0.8D, horizontalSpeed, 1.0E-9D);
        assertEquals(0.6D, state.smoothedTargetVelocityY(), 1.0E-9D);
    }

    @Test
    void modeChangesAndStopUseExactlyOneInputResetRequest() {
        var state = new BehaviorState();
        state.startFollow("Alex", 3.0D);

        assertEquals(BehaviorMode.FOLLOW, state.mode());
        assertEquals("Alex", state.targetName());
        assertEquals(3.0D, state.followStopDistance());
        assertTrue(state.consumeInputResetRequest());
        assertFalse(state.consumeInputResetRequest());

        state.stopBehavior();
        assertEquals(BehaviorMode.IDLE, state.mode());
        assertTrue(state.consumeInputResetRequest());
        assertFalse(state.consumeInputResetRequest());
    }

    @Test
    void eatingSessionRestoresThePreviousSlotAndDisposeIsIdempotent() {
        var state = new BehaviorState();
        assertTrue(state.beginEating(2, 5, 12, true, false));
        assertTrue(state.isEatingNow());
        assertEquals(2, state.previousHotbarSlot());
        assertEquals(5, state.eatingFoodSlot());
        assertTrue(state.eatingFoodWasSwapped());

        assertEquals(2, state.finishEating());
        assertFalse(state.isEatingNow());
        assertEquals(-1, state.previousHotbarSlot());

        state.dispose();
        state.dispose();
        assertTrue(state.isDisposed());
        assertEquals(BehaviorMode.IDLE, state.mode());
    }

    @Test
    void portalContextSnapshotsCoordinatesAndCountsEachSerializedTickOnce() {
        var state = new BehaviorState();
        state.updateLastKnownDimension(net.minecraft.world.level.Level.OVERWORLD);
        state.recordLastKnownLeaderPosition(
            10.25D, 64.0D, -3.5D, net.minecraft.world.level.Level.OVERWORLD, 8L);

        assertEquals(net.minecraft.world.level.Level.OVERWORLD, state.lastKnownDimension());
        assertTrue(state.hasLastKnownLeaderPosition());
        assertEquals(10.25D, state.lastKnownLeaderX());
        assertEquals(64.0D, state.lastKnownLeaderY());
        assertEquals(-3.5D, state.lastKnownLeaderZ());
        assertEquals(8L, state.lastKnownLeaderTick());

        var mutablePortal = new net.minecraft.core.BlockPos.MutableBlockPos().set(4, 65, 9);
        assertTrue(state.beginPortalApproach(
            mutablePortal, net.minecraft.world.level.Level.OVERWORLD, 20L));
        mutablePortal.set(90, 80, 90);
        assertEquals(new net.minecraft.core.BlockPos(4, 65, 9), state.targetPortalPos());
        assertEquals(BehaviorState.PortalPhase.APPROACHING, state.portalPhase());
        var canonicalPortal = new net.minecraft.core.BlockPos.MutableBlockPos().set(5, 65, 9);
        state.setTargetPortalPosition(canonicalPortal);
        canonicalPortal.set(91, 80, 91);
        assertEquals(new net.minecraft.core.BlockPos(5, 65, 9), state.targetPortalPos());

        assertEquals(0, state.advancePortalTicks(20L));
        assertEquals(1, state.advancePortalTicks(21L));
        assertEquals(1, state.advancePortalTicks(21L));
        state.setPortalPhase(BehaviorState.PortalPhase.STANDING_IN_PORTAL, 22L);
        assertEquals(0, state.advancePortalTicks(22L));
        assertEquals(1, state.advancePortalTicks(23L));

        state.finishPortalJourney(net.minecraft.world.level.Level.NETHER);
        assertEquals(BehaviorState.PortalPhase.NONE, state.portalPhase());
        assertEquals(0, state.portalTicks());
        assertEquals(net.minecraft.world.level.Level.NETHER, state.lastKnownDimension());
        assertNull(state.targetPortalPos());
    }

    @Test
    void portalSearchThrottleAllowsOneSameTickUpgradeForKnownDimensionMismatch() {
        var state = new BehaviorState();

        assertTrue(state.shouldSearchForPortal(10L, 20, false, false));
        assertTrue(state.shouldSearchForPortal(10L, 20, true, true));
        assertFalse(state.shouldSearchForPortal(10L, 20, true, true));
        assertFalse(state.shouldSearchForPortal(11L, 20, true, true));
        assertTrue(state.shouldSearchForPortal(30L, 20, false, true));
    }

    @Test
    void aDimensionChangeWinsAgainstAnInProgressPortalTimeoutExit() {
        var state = new BehaviorState();
        state.updateLastKnownDimension(net.minecraft.world.level.Level.OVERWORLD);
        state.beginPortalTimeoutExit(
            net.minecraft.world.level.Level.OVERWORLD, 40L, 12, 120);
        assertEquals(12, state.portalAbortExitTicks());

        state.setPortalPhase(BehaviorState.PortalPhase.STEPPING_OUT, 41L);

        assertEquals(BehaviorState.PortalPhase.STEPPING_OUT, state.portalPhase());
        assertEquals(0, state.portalAbortExitTicks());
        assertEquals(0, state.advancePortalTicks(41L));
    }

    @Test
    void disablingPortalTravelIsPerBotAndRequestsInputCleanup() {
        var state = new BehaviorState();
        assertTrue(state.portalTravelEnabled());
        state.setPortalTravelEnabled(false);
        assertFalse(state.portalTravelEnabled());
        assertTrue(state.consumeInputResetRequest());
        assertFalse(state.consumeInputResetRequest());

        state.setPortalTravelEnabled(true);
        assertTrue(state.portalTravelEnabled());
        assertTrue(state.consumeInputResetRequest());
    }
}
