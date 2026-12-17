package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;

import java.util.Objects;

/** Stateless, allocation-free lateral separation force for nearby same-world swarm members. */
public final class SwarmCollisionAvoidance {
    public static final double INFLUENCE_RADIUS = 1.6D;
    public static final double MAX_LATERAL_OFFSET = 0.75D;
    private static final double MAX_VERTICAL_SEPARATION = 2.5D;
    private static final double MAX_POSITION_AGE_NANOS = 5_000_000_000.0D;
    private static final double COINCIDENT_DISTANCE_SQUARED = 1.0E-8D;

    private SwarmCollisionAvoidance() {
    }

    /**
     * Calculates a bounded side-step in world coordinates from recent same-world peers. A perfectly
     * overlapping pair uses stable name ordering to choose opposite sides instead of dividing by a
     * zero-length separation vector.
     */
    public static MutableOffset calculateOffset(
        String selfName,
        String worldKey,
        double selfX,
        double selfY,
        double selfZ,
        float selfYaw,
        Iterable<SwarmGlobalConfig.PositionSnapshot> positions,
        long nowNanos,
        MutableOffset output
    ) {
        Objects.requireNonNull(output, "output must not be null");
        if (selfName == null || selfName.isBlank() || worldKey == null || worldKey.isBlank()
            || positions == null || !Double.isFinite(selfX) || !Double.isFinite(selfY)
            || !Double.isFinite(selfZ) || !Float.isFinite(selfYaw)) {
            return output.set(0.0D, 0.0D);
        }

        var yaw = Math.toRadians(selfYaw);
        var rightX = Math.cos(yaw);
        var rightZ = Math.sin(yaw);
        var lateralForce = 0.0D;
        var influenceRadiusSquared = INFLUENCE_RADIUS * INFLUENCE_RADIUS;
        for (var peer : positions) {
            if (peer == null || peer.accountName().equalsIgnoreCase(selfName)
                || !peer.worldKey().equals(worldKey)
                || Math.abs(peer.y() - selfY) > MAX_VERTICAL_SEPARATION) {
                continue;
            }
            var age = nowNanos - peer.updatedAtNanos();
            if (age < 0L || (double) age > MAX_POSITION_AGE_NANOS) {
                continue;
            }
            var deltaX = peer.x() - selfX;
            var deltaZ = peer.z() - selfZ;
            var distanceSquared = deltaX * deltaX + deltaZ * deltaZ;
            if (!Double.isFinite(distanceSquared) || distanceSquared >= influenceRadiusSquared) {
                continue;
            }

            var sideProjection = deltaX * rightX + deltaZ * rightZ;
            final double awaySide;
            if (Math.abs(sideProjection) > 1.0E-4D) {
                awaySide = sideProjection > 0.0D ? -1.0D : 1.0D;
            } else {
                awaySide = selfName.compareToIgnoreCase(peer.accountName()) < 0 ? -1.0D : 1.0D;
            }
            var distance = distanceSquared <= COINCIDENT_DISTANCE_SQUARED
                ? 0.0D
                : Math.sqrt(distanceSquared);
            var overlap = Math.max(0.0D, INFLUENCE_RADIUS - distance);
            lateralForce += awaySide * Math.min(MAX_LATERAL_OFFSET, overlap * 0.55D);
        }

        lateralForce = Math.max(-MAX_LATERAL_OFFSET, Math.min(MAX_LATERAL_OFFSET, lateralForce));
        return output.set(rightX * lateralForce, rightZ * lateralForce);
    }

    /** Reusable world-space side-step; one instance belongs to each SwarmState. */
    public static final class MutableOffset {
        private double x;
        private double z;

        public double x() {
            return x;
        }

        public double z() {
            return z;
        }

        public MutableOffset set(double x, double z) {
            this.x = Double.isFinite(x) ? x : 0.0D;
            this.z = Double.isFinite(z) ? z : 0.0D;
            return this;
        }
    }
}
