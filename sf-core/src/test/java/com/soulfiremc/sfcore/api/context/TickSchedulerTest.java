package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TickSchedulerTest {
    @Test
    void phasesFollowTickCounterPlusStableBotIdHash() {
        var alpha = new TickScheduler("a");
        var bravo = new TickScheduler("b");
        var charlie = new TickScheduler("c");

        assertEquals(1, alpha.phase(3));
        assertEquals(2, bravo.phase(3));
        assertEquals(0, charlie.phase(3));
        assertFalse(alpha.isStaggeredTick(3));
        assertFalse(bravo.isStaggeredTick(3));
        assertTrue(charlie.isStaggeredTick(3));

        alpha.advanceTick();
        assertEquals(2, alpha.phase(3));
        alpha.advanceTick();
        assertEquals(0, alpha.phase(3));
        assertTrue(alpha.isStaggeredTick(3));
    }

    @Test
    void supportsNegativeHashesAndRejectsNonPositiveIntervals() {
        var scheduler = new TickScheduler("zzzzzzzz");
        var phase = scheduler.phase(7);
        assertTrue(phase >= 0 && phase < 7);
        assertThrows(IllegalArgumentException.class, () -> scheduler.phase(0));
        assertThrows(IllegalArgumentException.class, () -> scheduler.isStaggeredTick(-1));
    }

    @Test
    void advancesTheBotClockOncePerDispatch() {
        var scheduler = new TickScheduler("bot");
        assertEquals(1L, scheduler.advanceTick());
        assertEquals(1L, scheduler.tickCounter());
        assertEquals(2L, scheduler.advanceTick());
        assertEquals(2L, scheduler.tickCounter());
    }
}
