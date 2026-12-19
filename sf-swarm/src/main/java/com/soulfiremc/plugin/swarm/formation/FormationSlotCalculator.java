package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.FormationShape;

import java.util.Objects;

/** Zero-allocation formation geometry with group-size-aware wings and leader separation. */
public final class FormationSlotCalculator {
    public static final double BASE_SLOT_SPACING = 2.75D;
    private static final double MAX_ADAPTIVE_SPACING_BONUS = 1.25D;

    private FormationSlotCalculator() {
    }

    /**
     * Calculates a local offset from a leader. {@code right} is positive to the leader's right and
     * {@code back} is positive behind the leader. The supplied output object is reused.
     */
    public static MutableOffset calculateOffset(
        FormationShape shape,
        int slotIndex,
        int memberCount,
        double spacing,
        MutableOffset output
    ) {
        Objects.requireNonNull(shape, "shape must not be null");
        Objects.requireNonNull(output, "output must not be null");
        if (memberCount < 1 || slotIndex < 0 || slotIndex >= memberCount) {
            throw new IllegalArgumentException("slotIndex must identify a member in a non-empty group");
        }
        if (!Double.isFinite(spacing) || spacing <= 0.0D) {
            throw new IllegalArgumentException("spacing must be finite and greater than zero");
        }

        final double right;
        final double back;
        var wingWidth = adaptiveWingWidth(shape, memberCount);
        switch (shape) {
            case LINE -> {
                right = (slotIndex - (memberCount - 1) * 0.5D) * spacing;
                back = spacing;
            }
            case COLUMN -> {
                right = 0.0D;
                back = (slotIndex + 1.0D) * spacing;
            }
            case SQUARE -> {
                var row = slotIndex / wingWidth;
                var column = slotIndex % wingWidth;
                var rowStart = row * wingWidth;
                var columnsInRow = Math.min(wingWidth, memberCount - rowStart);
                right = (column - (columnsInRow - 1) * 0.5D) * spacing;
                back = (row + 1.0D) * spacing;
            }
            case WEDGE -> {
                var row = triangularRow(slotIndex);
                var rowStart = (int) ((long) row * (row - 1L) / 2L);
                var column = slotIndex - rowStart;
                right = (column - (row - 1) * 0.5D) * spacing;
                back = row * spacing;
            }
            default -> throw new IllegalStateException("Unhandled formation shape: " + shape);
        }
        return output.set(right, back);
    }

    /**
     * Rotates a local formation offset into world coordinates without allocating intermediate
     * vectors. Minecraft yaw zero faces +Z; local right and back use the explicitly defined formation basis.
     */
    public static MutablePosition toWorldPosition(
        MutableOffset offset,
        double leaderX,
        double leaderY,
        double leaderZ,
        float leaderYaw,
        MutablePosition output
    ) {
        Objects.requireNonNull(offset, "offset must not be null");
        Objects.requireNonNull(output, "output must not be null");
        if (!Double.isFinite(leaderX) || !Double.isFinite(leaderY) || !Double.isFinite(leaderZ)
            || !Float.isFinite(leaderYaw)) {
            throw new IllegalArgumentException("leader position and yaw must be finite");
        }

        var yaw = Math.toRadians(leaderYaw);
        var sin = Math.sin(yaw);
        var cos = Math.cos(yaw);
        var rightX = -cos;
        var rightZ = -sin;
        var backX = sin;
        var backZ = -cos;
        var x = leaderX + offset.right() * rightX + offset.back() * backX;
        var z = leaderZ + offset.right() * rightZ + offset.back() * backZ;
        return output.set(x, leaderY, z);
    }

    /** Calculates and rotates one slot using caller-owned scratch objects. */
    public static MutablePosition calculateWorldPosition(
        FormationShape shape,
        int slotIndex,
        int memberCount,
        double spacing,
        double leaderX,
        double leaderY,
        double leaderZ,
        float leaderYaw,
        MutableOffset offsetScratch,
        MutablePosition output
    ) {
        calculateOffset(shape, slotIndex, memberCount, spacing, offsetScratch);
        return toWorldPosition(offsetScratch, leaderX, leaderY, leaderZ, leaderYaw, output);
    }

    /** Calculates one evenly spaced attack-ring position around a target. */
    public static MutablePosition calculateEncirclementPosition(
        double targetX,
        double targetY,
        double targetZ,
        int slotIndex,
        int memberCount,
        double radius,
        MutablePosition output
    ) {
        Objects.requireNonNull(output, "output must not be null");
        validateRingSlot(targetX, targetY, targetZ, slotIndex, memberCount, radius);
        var angle = 2.0D * Math.PI * slotIndex / memberCount;
        return output.set(
            targetX + Math.cos(angle) * radius,
            targetY,
            targetZ + Math.sin(angle) * radius);
    }

    /**
     * Maps an attack-ring slot onto the open half of the circle facing the supplied approach
     * direction. The half-circle endpoints are inset by half a slot to avoid placing Bots on a wall.
     */
    public static MutablePosition calculateOpenHemispherePosition(
        double targetX,
        double targetY,
        double targetZ,
        double towardX,
        double towardZ,
        int slotIndex,
        int memberCount,
        double radius,
        MutablePosition output
    ) {
        Objects.requireNonNull(output, "output must not be null");
        validateRingSlot(targetX, targetY, targetZ, slotIndex, memberCount, radius);
        if (!Double.isFinite(towardX) || !Double.isFinite(towardZ)
            || towardX * towardX + towardZ * towardZ <= 1.0E-12D) {
            throw new IllegalArgumentException("approach direction must be finite and non-zero");
        }
        var centerAngle = Math.atan2(towardZ, towardX);
        var slotAngle = centerAngle - Math.PI * 0.5D
            + ((slotIndex + 0.5D) / memberCount) * Math.PI;
        return output.set(
            targetX + Math.cos(slotAngle) * radius,
            targetY,
            targetZ + Math.sin(slotAngle) * radius);
    }

    private static void validateRingSlot(
        double targetX,
        double targetY,
        double targetZ,
        int slotIndex,
        int memberCount,
        double radius
    ) {
        if (!Double.isFinite(targetX) || !Double.isFinite(targetY) || !Double.isFinite(targetZ)
            || memberCount < 1 || slotIndex < 0 || slotIndex >= memberCount
            || !Double.isFinite(radius) || radius <= 0.0D) {
            throw new IllegalArgumentException("encirclement slot, target, and radius must be valid");
        }
    }

    /**
     * Returns a shape-aware lateral capacity. Large groups grow their wing instead of stacking
     * every member into a narrow column; LINE and COLUMN intentionally retain their named geometry.
     */
    public static int adaptiveWingWidth(FormationShape shape, int memberCount) {
        Objects.requireNonNull(shape, "shape must not be null");
        if (memberCount <= 0) {
            return 1;
        }
        return switch (shape) {
            case LINE -> memberCount;
            case COLUMN -> 1;
            case SQUARE -> ceilSquareRoot(memberCount);
            case WEDGE -> Math.min(memberCount, ceilSquareRoot(2L * memberCount));
        };
    }

    /** Returns the adaptive base gap between slots for the requested shape and group size. */
    public static double adaptiveSpacing(FormationShape shape, int memberCount) {
        var wingWidth = adaptiveWingWidth(shape, memberCount);
        var bonus = Math.min(MAX_ADAPTIVE_SPACING_BONUS, Math.max(0, wingWidth - 3) * 0.25D);
        return BASE_SLOT_SPACING + bonus;
    }

    /**
     * Minimum center separation for two adjacent general-led squads. It accounts for both lateral
     * wing width and rear depth, then adds an adaptive safety gap to avoid overlapping sub-formations.
     */
    public static double leaderSeparation(FormationShape shape, int soldierCount) {
        var count = Math.max(0, soldierCount);
        var spacing = adaptiveSpacing(shape, count);
        if (count == 0) {
            return spacing * 2.0D;
        }
        var width = adaptiveWingWidth(shape, count);
        var depth = depthLayers(shape, count);
        var lateralExtent = (width - 1) * 0.5D * spacing;
        var rearExtent = depth * spacing;
        var safetyGap = spacing * 0.75D;
        return Math.max(spacing * 2.0D,
            Math.max(2.0D * lateralExtent + safetyGap, rearExtent + safetyGap));
    }

    /** Maximum number of occupied rows needed by the requested shape. */
    public static int depthLayers(FormationShape shape, int memberCount) {
        Objects.requireNonNull(shape, "shape must not be null");
        if (memberCount <= 0) {
            return 0;
        }
        return switch (shape) {
            case LINE -> 1;
            case WEDGE -> triangularRow(memberCount - 1);
            case COLUMN -> memberCount;
            case SQUARE -> {
                var wingWidth = adaptiveWingWidth(shape, memberCount);
                yield (int) (((long) memberCount + wingWidth - 1L) / wingWidth);
            }
        };
    }

    private static int triangularRow(int slotIndex) {
        var value = (long) slotIndex + 1L;
        return (int) Math.ceil((Math.sqrt(8.0D * value + 1.0D) - 1.0D) * 0.5D);
    }

    private static int ceilSquareRoot(int value) {
        return ceilSquareRoot((long) value);
    }

    private static int ceilSquareRoot(long value) {
        return (int) Math.ceil(Math.sqrt(value));
    }

    /** Reusable local offset; owned by one Bot's tick state and never shared. */
    public static final class MutableOffset {
        private double right;
        private double back;

        public double right() {
            return right;
        }

        public double back() {
            return back;
        }

        public MutableOffset set(double right, double back) {
            if (!Double.isFinite(right) || !Double.isFinite(back)) {
                throw new IllegalArgumentException("formation offsets must be finite");
            }
            this.right = right;
            this.back = back;
            return this;
        }
    }

    /** Reusable world coordinate; owned by one Bot's tick state and never shared. */
    public static final class MutablePosition {
        private double x;
        private double y;
        private double z;

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        public MutablePosition set(double x, double y, double z) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("world position must be finite");
            }
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }
    }
}
