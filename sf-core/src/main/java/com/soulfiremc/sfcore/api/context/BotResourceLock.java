package com.soulfiremc.sfcore.api.context;

import java.util.Objects;

/**
 * Per-Bot, allocation-free action arbitration with leases measured in Bot ticks.
 *
 * <p>Each resource has at most one owner. A higher-priority action may preempt a lower-priority
 * owner; the previous owner must reacquire on its next tick. Owners should renew their lease by
 * calling {@link #tryAcquire(ResourceType, String, int)} while they continue to use the resource.
 * If an owner stops ticking, its lease expires automatically.</p>
 *
 * <p>This lock is intended for small, synchronous decisions on the Bot tick thread. Synchronization
 * also makes command-side or lifecycle cleanup calls safe. It does not block while waiting.</p>
 */
public final class BotResourceLock {
    public static final int DEFAULT_LEASE_TICKS = 2;

    private final String[] owners = new String[ResourceType.values().length];
    private final int[] priorities = new int[owners.length];
    private final long[] expiresAtTicks = new long[owners.length];
    private final boolean[] occupied = new boolean[owners.length];
    private final int leaseTicks;
    private long currentTick;

    public BotResourceLock() {
        this(DEFAULT_LEASE_TICKS);
    }

    public BotResourceLock(int leaseTicks) {
        if (leaseTicks < 1) {
            throw new IllegalArgumentException("leaseTicks must be at least one");
        }
        this.leaseTicks = leaseTicks;
    }

    /**
     * Attempts to acquire or renew a resource lease.
     *
     * @param resource resource to claim
     * @param ownerId stable, non-blank identifier for the action owner
     * @param priority numeric priority; a strictly higher priority may preempt
     * @return true when this owner now holds or renewed the lease
     */
    public synchronized boolean tryAcquire(ResourceType resource, String ownerId, int priority) {
        return tryAcquire(resource, ownerId, priority, leaseTicks);
    }

    /**
     * Acquires a lease for this Bot tick only; the next {@link #advanceTick()} expires it before
     * any plugin listener can issue another movement action. Useful for one-tick safety holds.
     */
    public synchronized boolean tryAcquireForCurrentTick(ResourceType resource, String ownerId, int priority) {
        return tryAcquire(resource, ownerId, priority, 1);
    }

    private boolean tryAcquire(ResourceType resource, String ownerId, int priority, int requestedLeaseTicks) {
        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        if (ownerId.isBlank()) {
            throw new IllegalArgumentException("ownerId must not be blank");
        }
        if (priority < 0) {
            throw new IllegalArgumentException("priority must not be negative");
        }

        var index = resource.ordinal();
        expireIfDue(index);
        if (occupied[index] && !owners[index].equals(ownerId) && priority <= priorities[index]) {
            return false;
        }

        var effectivePriority = occupied[index] && owners[index].equals(ownerId)
            ? Math.max(priorities[index], priority)
            : priority;
        owners[index] = ownerId;
        priorities[index] = effectivePriority;
        expiresAtTicks[index] = expirationTick(currentTick, requestedLeaseTicks);
        occupied[index] = true;
        return true;
    }

    /** Enum-based convenience overload for a one-tick lease. */
    public boolean tryAcquireForCurrentTick(ResourceType resource, String ownerId, ActionPriority priority) {
        Objects.requireNonNull(priority, "priority must not be null");
        return tryAcquireForCurrentTick(resource, ownerId, priority.value());
    }

    /** Enum-based convenience overload. */
    public boolean tryAcquire(ResourceType resource, String ownerId, ActionPriority priority) {
        Objects.requireNonNull(priority, "priority must not be null");
        return tryAcquire(resource, ownerId, priority.value());
    }

    /** Releases the lease only when {@code ownerId} is its current owner. */
    public synchronized boolean release(ResourceType resource, String ownerId) {
        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        var index = resource.ordinal();
        expireIfDue(index);
        if (!occupied[index] || !owners[index].equals(ownerId)) {
            return false;
        }
        clear(index);
        return true;
    }

    /** Returns whether {@code ownerId} currently holds an unexpired lease. */
    public synchronized boolean isOwnedBy(ResourceType resource, String ownerId) {
        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        var index = resource.ordinal();
        expireIfDue(index);
        return occupied[index] && owners[index].equals(ownerId);
    }

    /** Returns the active owner's priority, or {@code -1} when the resource is free. */
    public synchronized int priorityOf(ResourceType resource) {
        Objects.requireNonNull(resource, "resource must not be null");
        var index = resource.ordinal();
        expireIfDue(index);
        return occupied[index] ? priorities[index] : -1;
    }

    /** Advances the per-Bot clock once at the start of every core Bot tick. */
    public synchronized void advanceTick() {
        if (currentTick < Long.MAX_VALUE) {
            currentTick++;
        }
        for (var index = 0; index < occupied.length; index++) {
            expireIfDue(index);
        }
    }

    public synchronized long currentTick() {
        return currentTick;
    }

    /** Clears all leases during BotContext shutdown. */
    public synchronized void clear() {
        for (var index = 0; index < occupied.length; index++) {
            clear(index);
        }
    }

    private void expireIfDue(int index) {
        if (occupied[index] && currentTick >= expiresAtTicks[index]) {
            clear(index);
        }
    }

    private void clear(int index) {
        owners[index] = null;
        priorities[index] = 0;
        expiresAtTicks[index] = 0L;
        occupied[index] = false;
    }

    private static long expirationTick(long currentTick, int leaseTicks) {
        if (Long.MAX_VALUE - currentTick < leaseTicks) {
            return Long.MAX_VALUE;
        }
        return currentTick + leaseTicks;
    }

    /** Resources whose control must be arbitrated independently per Bot. */
    public enum ResourceType {
        MOVEMENT,
        ROTATION,
        MAIN_HAND_ACTION,
        OFFHAND_SLOT,
        CHEST_SLOT
    }
}
