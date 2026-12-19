package com.soulfiremc.plugin.elytra.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElytraStateTest {
    @Test
    void defaultsAndNavigationCommandsAreIsolatedInTheFlightState() {
        var state = new ElytraState();

        assertEquals(ElytraState.FlightMode.STOPPED, state.mode());
        assertTrue(state.autoRockets());
        assertEquals(20, state.rocketCooldownTicks());
        assertEquals(80, state.minimumElytraDurability());
        assertEquals(128.0D, state.rescueAltitude());
        assertEquals(8.0F, state.rescueFallDistance());

        state.startFlyTo(12.0D, 100.0D, -4.0D);
        assertEquals(ElytraState.FlightMode.TO, state.mode());
        assertEquals(12.0D, state.targetX());
        assertEquals(100.0D, state.targetY());
        assertEquals(-4.0D, state.targetZ());
        assertTrue(state.consumeInputResetRequest());
        assertFalse(state.consumeInputResetRequest());

        state.startFlyFollow("Alex", 10.0D);
        assertEquals(ElytraState.FlightMode.FOLLOW, state.mode());
        assertEquals("Alex", state.targetName());
        assertEquals(10.0D, state.stopDistance());
        state.requestStop();
        assertEquals(ElytraState.FlightMode.STOPPED, state.mode());
    }

    @Test
    void deferredRocketBoostCanBeCancelledWhenFoodTakesTheMainHand() {
        var state = new ElytraState();
        state.requestRocketBoost();
        assertTrue(state.rocketBoostRequestPending());
        assertTrue(state.consumeRocketBoostRequest());
        assertFalse(state.consumeRocketBoostRequest());

        state.requestRocketBoost();
        state.setAutoRockets(false);
        assertFalse(state.rocketBoostRequestPending());
        state.setAutoRockets(true);
        state.requestRocketBoost();
        state.requestStop();
        assertFalse(state.rocketBoostRequestPending());
    }

    @Test
    void cooldownsAndRocketRestoreMetadataCanBeRetried() {
        var state = new ElytraState();
        state.setRocketCooldownRemaining(3);
        state.tickCooldowns();
        assertEquals(2, state.rocketCooldownRemaining());

        state.beginRocketRestore(2, 2, 12, true);
        assertTrue(state.rocketRestorePending());
        assertEquals(2, state.rocketPreviousHotbarSlot());
        assertEquals(12, state.rocketSourceMenuSlot());
        assertTrue(state.rocketWasSwapped());
        state.finishRocketRestore();
        assertFalse(state.rocketRestorePending());
        assertEquals(-1, state.rocketSourceMenuSlot());
    }

    @Test
    void landingFlareAndObstacleAvoidanceAreStableAcrossTicks() {
        var state = new ElytraState();
        assertTrue(state.beginLandingFlare());
        assertFalse(state.beginLandingFlare());
        assertTrue(state.landingFlareActive());

        state.startObstacleAvoidance();
        var firstSide = state.obstacleAvoidanceSide();
        assertEquals(-1, firstSide);
        state.startObstacleAvoidance();
        assertEquals(firstSide, state.obstacleAvoidanceSide());
        for (var tick = 0; tick < 16; tick++) {
            state.tickCooldowns();
        }
        assertEquals(0, state.obstacleAvoidanceTicks());
        state.startObstacleAvoidance();
        assertEquals(1, state.obstacleAvoidanceSide());

        state.requestStop();
        assertFalse(state.landingFlareActive());
        assertEquals(0, state.obstacleAvoidanceTicks());
    }

    @Test
    void forwardObstacleRaycastsAreRateLimitedToEveryOtherTick() {
        var state = new ElytraState();

        assertTrue(state.shouldScanForwardObstacle());
        state.tickCooldowns();
        assertFalse(state.shouldScanForwardObstacle());
        state.tickCooldowns();
        assertTrue(state.shouldScanForwardObstacle());
    }

    @Test
    void queuedInventoryOperationFlagsPreventDuplicateScheduling() {
        var state = new ElytraState();
        assertTrue(state.markElytraInventoryOperationPending());
        assertFalse(state.markElytraInventoryOperationPending());
        state.setElytraInventoryOperationPending(false);
        assertFalse(state.elytraInventoryOperationPending());

        assertTrue(state.markRocketInventoryOperationPending());
        assertFalse(state.markRocketInventoryOperationPending());
        state.setRocketInventoryOperationPending(false);
        assertFalse(state.rocketInventoryOperationPending());
    }

    @Test
    void flightConfigurationRejectsUnsafeValuesAndCanBeDisposedRepeatedly() {
        var state = new ElytraState();
        state.setAutoRockets(false);
        state.setRocketCooldownTicks(40);
        state.setMinimumElytraDurability(120);
        state.setRescueSettings(160.0D, 12.0F);
        state.setStopDistance(16.0D);

        assertFalse(state.autoRockets());
        assertEquals(40, state.rocketCooldownTicks());
        assertEquals(120, state.minimumElytraDurability());
        assertEquals(160.0D, state.rescueAltitude());
        assertEquals(12.0F, state.rescueFallDistance());
        assertEquals(16.0D, state.stopDistance());

        assertThrows(IllegalArgumentException.class, () -> state.setRocketCooldownTicks(4));
        assertThrows(IllegalArgumentException.class, () -> state.setMinimumElytraDurability(0));
        assertThrows(IllegalArgumentException.class, () -> state.setRescueSettings(30.0D, 12.0F));
        assertThrows(IllegalArgumentException.class, () -> state.setStopDistance(1.0D));

        state.dispose();
        state.dispose();
        assertTrue(state.isDisposed());
        assertThrows(IllegalStateException.class, () -> state.startFlyTo(0.0D, 80.0D, 0.0D));
    }
}
