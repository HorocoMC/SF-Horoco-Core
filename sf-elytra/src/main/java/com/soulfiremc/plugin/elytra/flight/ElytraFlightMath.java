package com.soulfiremc.plugin.elytra.flight;

import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.util.Mth;

/** Bounded, deterministic flight steering math shared by cruise, rescue, and landing flare. */
public final class ElytraFlightMath {
    public static final float MAX_YAW_CHANGE_PER_TICK = 12.0F;
    public static final float MAX_PITCH_CHANGE_PER_TICK = 3.5F;
    public static final float MAX_CLIMB_PITCH = -35.0F;
    public static final float MAX_DIVE_PITCH = 25.0F;
    public static final float MIN_FLARE_PITCH = -6.0F;
    public static final float MIN_EATING_PITCH = -5.0F;
    public static final float MAX_EATING_PITCH = 0.0F;
    public static final double ROCKET_SPEED_TRIGGER_SQUARED = 49.0D;
    public static final double MIN_ROCKET_DISTANCE_SQUARED = 32.0D * 32.0D;

    private static final double MIN_HORIZONTAL_DISTANCE = 1.0E-5D;
    private static final double MAX_FLARE_CLOSING_SPEED = 3.0D;
    private static final double MIN_FLARE_LIFT = 1.5D;
    private static final double MAX_FLARE_LIFT = 3.75D;

    private ElytraFlightMath() {
    }

    /** Applies a per-axis angular rate limit and clamps cruise pitch to avoid steep dives. */
    public static RotationAngles.Mutable limitRotation(
        float currentYaw,
        float currentPitch,
        float requestedYaw,
        float requestedPitch,
        boolean landingFlare,
        RotationAngles.Mutable output
    ) {
        return limitRotation(currentYaw, currentPitch, requestedYaw, requestedPitch,
            landingFlare, false, output);
    }

    /** Applies cruise limits or an eating-safe pitch band while preserving bounded angular updates. */
    public static RotationAngles.Mutable limitRotation(
        float currentYaw,
        float currentPitch,
        float requestedYaw,
        float requestedPitch,
        boolean landingFlare,
        boolean stabilizeDuringEating,
        RotationAngles.Mutable output
    ) {
        if (output == null) {
            throw new NullPointerException("output must not be null");
        }
        if (!Float.isFinite(currentYaw) || !Float.isFinite(currentPitch)
            || !Float.isFinite(requestedYaw) || !Float.isFinite(requestedPitch)) {
            var fallbackPitch = LookAtCalculator.clampPitch(Float.isFinite(currentPitch) ? currentPitch : 0.0F);
            if (stabilizeDuringEating) {
                fallbackPitch = clamp(fallbackPitch, MIN_EATING_PITCH, MAX_EATING_PITCH);
            }
            output.set(Float.isFinite(currentYaw) ? currentYaw : 0.0F, fallbackPitch);
            return output;
        }

        var safeYaw = Mth.wrapDegrees(currentYaw);
        var yawDelta = clamp(Mth.wrapDegrees(Mth.wrapDegrees(requestedYaw) - safeYaw),
            -MAX_YAW_CHANGE_PER_TICK, MAX_YAW_CHANGE_PER_TICK);
        var pitchTarget = clamp(requestedPitch, MAX_CLIMB_PITCH, MAX_DIVE_PITCH);
        if (stabilizeDuringEating) {
            pitchTarget = clamp(requestedPitch, MIN_EATING_PITCH, MAX_EATING_PITCH);
            // Keep the entire output inside the safe band even when eating begins from a steep dive.
            var currentEatingPitch = clamp(LookAtCalculator.clampPitch(currentPitch),
                MIN_EATING_PITCH, MAX_EATING_PITCH);
            var pitchDelta = clamp(pitchTarget - currentEatingPitch,
                -MAX_PITCH_CHANGE_PER_TICK, MAX_PITCH_CHANGE_PER_TICK);
            output.set(Mth.wrapDegrees(safeYaw + yawDelta),
                clamp(currentEatingPitch + pitchDelta, MIN_EATING_PITCH, MAX_EATING_PITCH));
            return output;
        }
        if (landingFlare) {
            // Negative Minecraft pitch points upward; the flare always keeps a small nose-up bias.
            pitchTarget = Math.min(pitchTarget, MIN_FLARE_PITCH);
        }
        var currentSafePitch = LookAtCalculator.clampPitch(currentPitch);
        var pitchDelta = clamp(pitchTarget - currentSafePitch,
            -MAX_PITCH_CHANGE_PER_TICK, MAX_PITCH_CHANGE_PER_TICK);
        output.set(Mth.wrapDegrees(safeYaw + yawDelta),
            LookAtCalculator.clampPitch(currentSafePitch + pitchDelta));
        return output;
    }

    /**
     * Computes lift from positive horizontal closing speed. Moving toward the destination faster
     * increases the flare aim height; lateral or receding velocity cannot request a negative lift.
     */
    public static double landingFlareLift(
        double playerX,
        double playerZ,
        double targetX,
        double targetZ,
        double velocityX,
        double velocityZ
    ) {
        if (!Double.isFinite(playerX) || !Double.isFinite(playerZ)
            || !Double.isFinite(targetX) || !Double.isFinite(targetZ)
            || !Double.isFinite(velocityX) || !Double.isFinite(velocityZ)) {
            return MIN_FLARE_LIFT;
        }
        var dx = targetX - playerX;
        var dz = targetZ - playerZ;
        var horizontalDistance = Math.hypot(dx, dz);
        if (!Double.isFinite(horizontalDistance) || horizontalDistance < MIN_HORIZONTAL_DISTANCE) {
            return MIN_FLARE_LIFT;
        }
        var closingSpeed = (velocityX * dx + velocityZ * dz) / horizontalDistance;
        if (!Double.isFinite(closingSpeed)) {
            return MIN_FLARE_LIFT;
        }
        closingSpeed = Math.max(0.0D, Math.min(MAX_FLARE_CLOSING_SPEED, closingSpeed));
        return Math.max(MIN_FLARE_LIFT,
            Math.min(MAX_FLARE_LIFT, MIN_FLARE_LIFT + closingSpeed * 0.75D));
    }

    /** Returns whether a boost is still needed after distance, cooldown, and current speed checks. */
    public static boolean shouldBoost(int cooldownTicks, double velocitySquared, double distanceSquared) {
        return cooldownTicks <= 0
            && Double.isFinite(velocitySquared) && velocitySquared >= 0.0D
            && Double.isFinite(distanceSquared) && distanceSquared > MIN_ROCKET_DISTANCE_SQUARED
            && velocitySquared < ROCKET_SPEED_TRIGGER_SQUARED;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}
