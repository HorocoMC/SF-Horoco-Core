package com.soulfiremc.plugin.aiagent.config;

import java.util.concurrent.ThreadLocalRandom;

/** Per-Bot bounded exponential backoff for transient AI provider/network failures. */
public final class AiRetryBackoff {
    public static final long BASE_DELAY_NANOS = 1_000_000_000L;
    public static final long MAX_DELAY_NANOS = 30_000_000_000L;

    private int consecutiveFailures;
    private long nextAttemptAtNanos;

    /** True before the first failure and once the monotonic retry deadline has passed. */
    public synchronized boolean canAttempt(long nowNanos) {
        return consecutiveFailures == 0 || nowNanos - nextAttemptAtNanos >= 0L;
    }

    /** Remaining delay is zero when ready; otherwise it is safe to convert to a rounded-up second. */
    public synchronized long remainingDelayNanos(long nowNanos) {
        if (consecutiveFailures == 0) {
            return 0L;
        }
        var remaining = nextAttemptAtNanos - nowNanos;
        return remaining > 0L ? remaining : 0L;
    }

    /** Records one transient failure and returns its bounded, jittered retry delay in nanoseconds. */
    public synchronized long recordFailure(long nowNanos) {
        if (consecutiveFailures < 30) {
            consecutiveFailures++;
        }
        var exponent = Math.min(20, consecutiveFailures - 1);
        var base = Math.min(MAX_DELAY_NANOS, BASE_DELAY_NANOS << exponent);
        var jitterBound = Math.max(1L, base / 5L);
        var jitter = ThreadLocalRandom.current().nextLong(-jitterBound, jitterBound + 1L);
        var delay = Math.max(BASE_DELAY_NANOS, Math.min(MAX_DELAY_NANOS, base + jitter));
        // NanoTime deadlines deliberately use wrapping arithmetic; all delays are below 2^63 ns.
        nextAttemptAtNanos = nowNanos + delay;
        return delay;
    }

    /** Clears the failure history after a successful provider response. */
    public synchronized void recordSuccess() {
        consecutiveFailures = 0;
        nextAttemptAtNanos = 0L;
    }

    public synchronized int consecutiveFailures() {
        return consecutiveFailures;
    }

    public synchronized long nextAttemptAtNanos() {
        return nextAttemptAtNanos;
    }
}
