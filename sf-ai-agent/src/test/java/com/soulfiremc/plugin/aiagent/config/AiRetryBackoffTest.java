package com.soulfiremc.plugin.aiagent.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiRetryBackoffTest {
    @Test
    void transientFailuresUseBoundedExponentialDelayAndRequireTheDeadline() {
        var backoff = new AiRetryBackoff();
        var firstNow = 1_000_000L;
        assertTrue(backoff.canAttempt(firstNow));
        assertEquals(0L, backoff.remainingDelayNanos(firstNow));

        var firstDelay = backoff.recordFailure(firstNow);
        assertTrue(firstDelay >= 800_000_000L && firstDelay <= 1_200_000_000L);
        assertEquals(1, backoff.consecutiveFailures());
        assertFalse(backoff.canAttempt(firstNow + firstDelay - 1L));
        assertEquals(1L, backoff.remainingDelayNanos(firstNow + firstDelay - 1L));
        assertTrue(backoff.canAttempt(firstNow + firstDelay));

        var secondNow = firstNow + firstDelay;
        var secondDelay = backoff.recordFailure(secondNow);
        assertTrue(secondDelay >= 1_600_000_000L && secondDelay <= 2_400_000_000L);
        assertEquals(2, backoff.consecutiveFailures());
    }

    @Test
    void delayCapsAndSuccessfulResponseResetsTheFailureHistory() {
        var backoff = new AiRetryBackoff();
        var now = 5L;
        long delay = 0L;
        for (var attempt = 0; attempt < 30; attempt++) {
            delay = backoff.recordFailure(now);
            assertTrue(delay >= AiRetryBackoff.BASE_DELAY_NANOS);
            assertTrue(delay <= AiRetryBackoff.MAX_DELAY_NANOS);
            now = backoff.nextAttemptAtNanos();
        }
        assertEquals(30, backoff.consecutiveFailures());

        backoff.recordSuccess();
        assertEquals(0, backoff.consecutiveFailures());
        assertEquals(0L, backoff.remainingDelayNanos(Long.MIN_VALUE));
        assertTrue(backoff.canAttempt(Long.MIN_VALUE));
    }
}
