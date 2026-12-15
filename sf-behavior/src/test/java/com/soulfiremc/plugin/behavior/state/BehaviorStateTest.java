package com.soulfiremc.plugin.behavior.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BehaviorStateTest {
    @Test
    void defaultsArePerBotSafeAndSurvivalFeaturesAreEnabled() {
        var state = new BehaviorState();

        assertEquals(BehaviorMode.IDLE, state.mode());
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
}
