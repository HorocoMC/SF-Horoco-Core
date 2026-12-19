package com.soulfiremc.plugin.swarm.formation;

/**
 * Bounded shared transit sessions for deterministic two-soldier portal waves. The expensive
 * membership/position check is performed by {@link SwarmCoordinator}; this class owns only the
 * allocation-free batch rule and a fixed-size session table shared by Bot tick threads.
 */
public final class PortalTransitQueue {
    public static final int SOLDIERS_PER_WAVE = 2;
    private static final int SESSION_CAPACITY = 64;
    private static final long SESSION_TTL_NANOS = 30L * 60L * 1_000_000_000L;
    private static final Session[] SESSIONS = new Session[SESSION_CAPACITY];
    private static int evictionCursor;

    private PortalTransitQueue() {
    }

    /** Returns the first soldier index in the wave that contains {@code soldierIndex}. */
    public static int firstSoldierIndexInWave(int soldierIndex) {
        if (soldierIndex < 0) {
            throw new IllegalArgumentException("soldierIndex must not be negative");
        }
        return soldierIndex / SOLDIERS_PER_WAVE * SOLDIERS_PER_WAVE;
    }

    /** The first two soldiers are admitted immediately; later waves require every earlier slot to pass. */
    public static boolean mayEnter(int soldierIndex, boolean allEarlierWavesTransited) {
        return soldierIndex >= 0
            && (soldierIndex < SOLDIERS_PER_WAVE || allEarlierWavesTransited);
    }

    /**
     * Finds or creates one source-dimension/portal/group session. The fixed table bounds retained
     * memory; expired and completed sessions are reusable, and no key wrapper is allocated.
     */
    public static synchronized Session acquire(
        String normalizedGroupKey,
        String sourceDimensionKey,
        long portalPosition,
        int memberCount,
        long nowNanos
    ) {
        if (normalizedGroupKey == null || normalizedGroupKey.isBlank()
            || sourceDimensionKey == null || sourceDimensionKey.isBlank() || memberCount < 1) {
            return null;
        }

        var reusableIndex = -1;
        var oldestIndex = -1;
        var oldestAge = Long.MIN_VALUE;
        for (var index = 0; index < SESSIONS.length; index++) {
            var session = SESSIONS[index];
            if (session == null || session.isExpired(nowNanos) || session.isCompleted()) {
                if (reusableIndex < 0) {
                    reusableIndex = index;
                }
                continue;
            }
            if (session.matches(normalizedGroupKey, sourceDimensionKey)) {
                return session;
            }
            var age = nowNanos - session.startedAtNanos();
            if (age > oldestAge) {
                oldestAge = age;
                oldestIndex = index;
            }
        }

        var index = reusableIndex >= 0 ? reusableIndex
            : oldestIndex >= 0 ? oldestIndex : evictionCursor;
        evictionCursor = (index + 1) % SESSIONS.length;
        var created = new Session(
            normalizedGroupKey, sourceDimensionKey, portalPosition, memberCount, nowNanos);
        SESSIONS[index] = created;
        return created;
    }

    /** Clears retained queue sessions when the owning swarm configuration shuts down. */
    public static synchronized void clearAll() {
        for (var index = 0; index < SESSIONS.length; index++) {
            SESSIONS[index] = null;
        }
        evictionCursor = 0;
    }

    /** Shared immutable identity plus one completion bit for a single group crossing. */
    public static final class Session {
        private final String normalizedGroupKey;
        private final String sourceDimensionKey;
        private final long portalPosition;
        private final int memberCount;
        private final long startedAtNanos;
        private volatile boolean completed;

        private Session(
            String normalizedGroupKey,
            String sourceDimensionKey,
            long portalPosition,
            int memberCount,
            long startedAtNanos
        ) {
            this.normalizedGroupKey = normalizedGroupKey;
            this.sourceDimensionKey = sourceDimensionKey;
            this.portalPosition = portalPosition;
            this.memberCount = memberCount;
            this.startedAtNanos = startedAtNanos;
        }

        public String sourceDimensionKey() {
            return sourceDimensionKey;
        }

        public int memberCount() {
            return memberCount;
        }

        public long startedAtNanos() {
            return startedAtNanos;
        }

        public long portalPosition() {
            return portalPosition;
        }

        public boolean isCompleted() {
            return completed;
        }

        public void markCompleted() {
            completed = true;
        }

        /** Group and source dimension define one active crossing; portalPosition is the canonical door. */
        public boolean matches(String groupKey, String dimensionKey) {
            return normalizedGroupKey.equals(groupKey) && sourceDimensionKey.equals(dimensionKey);
        }

        private boolean isExpired(long nowNanos) {
            var age = nowNanos - startedAtNanos;
            return age < 0L || age > SESSION_TTL_NANOS;
        }
    }
}
