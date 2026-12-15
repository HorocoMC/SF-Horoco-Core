package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalInventoryLimiterTest {
    @Test
    void successfulReservationEnforcesFourBotTicksBetweenClicks() {
        var limiter = new GlobalInventoryLimiter();

        assertTrue(limiter.canPerformInventoryClick());
        assertEquals(GlobalInventoryLimiter.CLICK_INTERVAL_TICKS, limiter.cooldownTicksRemaining());
        for (var tick = 0; tick < GlobalInventoryLimiter.CLICK_INTERVAL_TICKS - 1; tick++) {
            limiter.advanceTick();
            assertFalse(limiter.canPerformInventoryClick());
        }

        limiter.advanceTick();
        assertEquals(0, limiter.cooldownTicksRemaining());
        assertTrue(limiter.canPerformInventoryClick());
    }

    @Test
    void deniedReservationsDoNotExtendCooldownAndClosePreventsFurtherClicks() {
        var limiter = new GlobalInventoryLimiter();
        assertTrue(limiter.canPerformInventoryClick());
        assertFalse(limiter.canPerformInventoryClick());
        assertEquals(GlobalInventoryLimiter.CLICK_INTERVAL_TICKS, limiter.cooldownTicksRemaining());

        limiter.close();
        assertFalse(limiter.canPerformInventoryClick());
        assertFalse(limiter.enqueue(context -> true));
    }
}
