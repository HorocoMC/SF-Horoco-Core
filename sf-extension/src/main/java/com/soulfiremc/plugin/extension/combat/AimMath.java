package com.soulfiremc.plugin.extension.combat;

/** Allocation-free angle helpers shared by the extension combat controllers. */
public final class AimMath {
    private AimMath() {
    }

    /** Normalizes an angle to [-180, 180] degrees without allocating. */
    public static float wrapDegrees(float angle) {
        var wrapped = angle % 360.0F;
        if (wrapped >= 180.0F) {
            wrapped -= 360.0F;
        }
        if (wrapped < -180.0F) {
            wrapped += 360.0F;
        }
        return wrapped;
    }

    /** Returns the scale in (0, 1] that limits a yaw/pitch delta vector to {@code maxDegrees}. */
    public static float limitScale(float yawDelta, float pitchDelta, float maxDegrees) {
        if (!Float.isFinite(yawDelta) || !Float.isFinite(pitchDelta)
            || !Float.isFinite(maxDegrees) || maxDegrees <= 0.0F) {
            return 0.0F;
        }
        var deltaSquared = yawDelta * yawDelta + pitchDelta * pitchDelta;
        var maxSquared = maxDegrees * maxDegrees;
        if (deltaSquared <= maxSquared || deltaSquared <= 0.0F) {
            return 1.0F;
        }
        return (float) (maxDegrees / Math.sqrt(deltaSquared));
    }

    /** Squared angular error between the requested and the applied rotation. */
    public static float remainingSquared(float targetYaw, float targetPitch, float yaw, float pitch) {
        var yawDelta = wrapDegrees(targetYaw - yaw);
        var pitchDelta = targetPitch - pitch;
        return yawDelta * yawDelta + pitchDelta * pitchDelta;
    }
}