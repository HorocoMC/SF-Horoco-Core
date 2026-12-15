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
        assertFalse(state.isEatingNow());
        assertEquals(-1, state.previousHotbarSlot());
        assertEquals(0, state.totemSwapCooldown());
    }

    @Test
    void totemSwapCooldownTicksDownAndCanBeReset() {
        var state = new BehaviorState();
        state.setTotemSwapCooldown(4);

        state.tickTotemSwapCooldown();
        assertEquals(3, state.totemSwapCooldown());
        state.tickTotemSwapCooldown();
        assertEquals(2, state.totemSwapCooldown());
        state.setTotemSwapCooldown(1);
        state.tickTotemSwapCooldown();
        assertEquals(0, state.totemSwapCooldown());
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
