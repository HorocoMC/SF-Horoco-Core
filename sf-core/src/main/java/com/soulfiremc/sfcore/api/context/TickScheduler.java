package com.soulfiremc.sfcore.api.context;

import java.util.Objects;

/**
 * Allocation-free per-Bot tick clock for distributing expensive periodic work across a swarm.
 *
 * <p>The account name is the stable Bot identifier available to the plugin API. A period is spread
 * over Bot ticks using {@code (tickCounter + botId.hashCode()) mod period}, so neighboring Bots do
 * not all perform world/entity scans on the same server tick.</p>
 *
 * <p>The clock is advanced only by sf-core's serialized Bot tick dispatcher. Reads are safe from
 * other threads; callers should still run Minecraft world/entity work on the owning Bot tick.</p>
 */
public final class TickScheduler {
    private final int botIdHash;
    private volatile long tickCounter;

    public TickScheduler(String botId) {
        this.botIdHash = Objects.requireNonNullElse(botId, "").hashCode();
    }

    /** Returns the number of ready Bot ticks dispatched so far. */
    public long tickCounter() {
        return tickCounter;
    }

    /** Advances this Bot's clock once, saturating instead of wrapping after an impractical lifetime. */
    public long advanceTick() {
        var current = tickCounter;
        if (current < Long.MAX_VALUE) {
            current++;
            tickCounter = current;
        }
        return current;
    }

    /**
     * Returns this Bot's stable phase in a positive tick interval.
     *
     * <p>Modulo operands are reduced before addition so even a saturated tick counter cannot
     * overflow and change the scheduling phase.</p>
     */
    public int phase(int interval) {
        if (interval < 1) {
            throw new IllegalArgumentException("interval must be at least one");
        }
        var tickPhase = Math.floorMod(tickCounter, interval);
        var botPhase = Math.floorMod(botIdHash, interval);
        return (int) Math.floorMod((long) tickPhase + botPhase, interval);
    }

    /** Returns true for this Bot's assigned tick within the requested interval. */
    public boolean isStaggeredTick(int interval) {
        return phase(interval) == 0;
    }
}
