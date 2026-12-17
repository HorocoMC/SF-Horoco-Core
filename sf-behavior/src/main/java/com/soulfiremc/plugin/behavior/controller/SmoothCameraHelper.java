package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.sfcore.api.math.LookAtCalculator;
import com.soulfiremc.sfcore.api.math.RotationAngles;
import net.minecraft.util.Mth;

/**
 * Per-Bot, allocation-free camera easing. The helper is owned by {@code BehaviorState}; call its
 * stateful methods only from that Bot's serialized tick (configuration changes are queued there).
 */
public final class SmoothCameraHelper {
    private static final int MIN_DURATION_TICKS = 3;
    private static final int MAX_DURATION_TICKS = 20;
    private static final float RETARGET_THRESHOLD_DEGREES = 8.0F;
    private static final double MICRO_JITTER_YAW_DEGREES = 0.025D;
    private static final double MICRO_JITTER_PITCH_DEGREES = 0.015D;

    private volatile boolean enabled;
    private boolean pathActive;
    private float startYaw;
    private float startPitch;
    private float startControlYaw;
    private float startControlPitch;
    private float targetYaw;
    private float targetPitch;
    private float lastYawVelocity;
    private float lastPitchVelocity;
    private boolean hasPreviousVelocity;
    private int elapsedTicks;
    private int durationTicks;

    public boolean isEnabled() {
        return enabled;
    }

    /** Enables/disables smoothing and resets an in-flight curve so it cannot leak across modes. */
    public synchronized void setEnabled(boolean enabled) {
        this.enabled = enabled;
        resetPath();
    }

    /**
     * Interpolates the current view toward the requested yaw/pitch with endpoint-zero micro-jitter.
     * The first Bezier control point carries the previous per-tick angular velocity across a
     * retarget, avoiding a sudden stop/start when a moving target changes direction. The output is
     * caller-owned and reused; no arrays, records, lambdas, or temporary vectors are created here.
     *
     * @return squared remaining angular error
     */
    public synchronized float step(
        float currentYaw,
        float currentPitch,
        float requestedYaw,
        float requestedPitch,
        float maxDegreesPerTick,
        RotationAngles.Mutable output
    ) {
        if (output == null) {
            throw new NullPointerException("output must not be null");
        }
        if (!Float.isFinite(currentYaw) || !Float.isFinite(currentPitch)
            || !Float.isFinite(requestedYaw) || !Float.isFinite(requestedPitch)
            || !Float.isFinite(maxDegreesPerTick) || maxDegreesPerTick <= 0.0F) {
            resetPath();
            output.set(finiteOrZero(currentYaw), finiteOrZero(currentPitch));
            return Float.POSITIVE_INFINITY;
        }

        var safeCurrentYaw = Mth.wrapDegrees(currentYaw);
        var safeCurrentPitch = LookAtCalculator.clampPitch(currentPitch);
        var safeTargetYaw = Mth.wrapDegrees(requestedYaw);
        var safeTargetPitch = LookAtCalculator.clampPitch(requestedPitch);
        var targetYawError = Mth.wrapDegrees(safeTargetYaw - safeCurrentYaw);
        var targetPitchError = safeTargetPitch - safeCurrentPitch;
        var maxSpan = Math.max(Math.abs(targetYawError), Math.abs(targetPitchError));
        if (!enabled || (maxSpan <= 0.02F && maxSpan <= maxDegreesPerTick)) {
            resetPath();
            output.set(safeTargetYaw, safeTargetPitch);
            return 0.0F;
        }

        var retargetYawError = pathActive
            ? Mth.wrapDegrees(safeTargetYaw - Mth.wrapDegrees(targetYaw))
            : Float.POSITIVE_INFINITY;
        var retargetPitchError = pathActive ? safeTargetPitch - targetPitch : Float.POSITIVE_INFINITY;
        if (!pathActive || elapsedTicks >= durationTicks
            || Math.abs(retargetYawError) > RETARGET_THRESHOLD_DEGREES
            || Math.abs(retargetPitchError) > RETARGET_THRESHOLD_DEGREES) {
            beginPath(safeCurrentYaw, safeCurrentPitch, safeTargetYaw, safeTargetPitch,
                maxSpan, maxDegreesPerTick);
        } else {
            // Follow small target movements without restarting the curve on every tick.
            targetYaw += retargetYawError;
            targetPitch = safeTargetPitch;
        }

        var t = Math.min(1.0F, (elapsedTicks + 1.0F) / durationTicks);
        var jitterEnvelope = Math.sin(Math.PI * t);
        var jitterPhase = (elapsedTicks + 1.0D) * 0.87D;
        var yawValue = cubicBezier(startYaw, startControlYaw, targetYaw, targetYaw, t)
            + Math.sin(jitterPhase) * MICRO_JITTER_YAW_DEGREES * jitterEnvelope;
        var pitchValue = cubicBezier(startPitch, startControlPitch, targetPitch, targetPitch, t)
            + Math.sin(jitterPhase * 0.83D + 0.4D) * MICRO_JITTER_PITCH_DEGREES * jitterEnvelope;

        var yawStep = Mth.wrapDegrees((float) yawValue - safeCurrentYaw);
        var pitchStep = (float) pitchValue - safeCurrentPitch;
        var stepLengthSquared = yawStep * yawStep + pitchStep * pitchStep;
        var maxStepSquared = maxDegreesPerTick * maxDegreesPerTick;
        if (stepLengthSquared > maxStepSquared) {
            var scale = maxDegreesPerTick / (float) Math.sqrt(stepLengthSquared);
            yawStep *= scale;
            pitchStep *= scale;
        }

        var resultYaw = Mth.wrapDegrees(safeCurrentYaw + yawStep);
        var resultPitch = LookAtCalculator.clampPitch(safeCurrentPitch + pitchStep);
        output.set(resultYaw, resultPitch);
        lastYawVelocity = Mth.wrapDegrees(resultYaw - safeCurrentYaw);
        lastPitchVelocity = resultPitch - safeCurrentPitch;
        hasPreviousVelocity = true;
        elapsedTicks++;
        if (t >= 1.0F) {
            pathActive = false;
        }

        var remainingYaw = Mth.wrapDegrees(safeTargetYaw - output.yaw());
        var remainingPitch = safeTargetPitch - output.pitch();
        return remainingYaw * remainingYaw + remainingPitch * remainingPitch;
    }

    /** Resets path timing and angular velocity when a behavior is stopped or disposed. */
    public synchronized void reset() {
        resetPath();
    }

    /** Cubic Bezier evaluation; callers may reuse it for deterministic animation tests. */
    static double cubicBezier(double p0, double p1, double p2, double p3, double t) {
        var clampedT = Math.max(0.0D, Math.min(1.0D, t));
        var inverse = 1.0D - clampedT;
        var inverseSquared = inverse * inverse;
        var tSquared = clampedT * clampedT;
        return inverseSquared * inverse * p0
            + 3.0D * inverseSquared * clampedT * p1
            + 3.0D * inverse * tSquared * p2
            + tSquared * clampedT * p3;
    }

    static float wrapDegrees(float angle) {
        return Mth.wrapDegrees(angle);
    }

    private void beginPath(
        float currentYaw,
        float currentPitch,
        float requestedYaw,
        float requestedPitch,
        float maxSpan,
        float maxDegreesPerTick
    ) {
        startYaw = currentYaw;
        startPitch = currentPitch;
        targetYaw = currentYaw + Mth.wrapDegrees(requestedYaw - currentYaw);
        targetPitch = requestedPitch;
        var desiredDuration = (int) Math.ceil(maxSpan / maxDegreesPerTick * 2.5D);
        durationTicks = Math.max(MIN_DURATION_TICKS, Math.min(MAX_DURATION_TICKS, desiredDuration));

        // A first-ever path starts at rest. On retarget, preserve the prior per-tick velocity
        // at the first discrete sample, not only as a continuous Bezier tangent; a distant
        // reversed target can otherwise make the first sampled step decelerate sharply.
        var tangentYaw = hasPreviousVelocity ? lastYawVelocity : 0.0F;
        var tangentPitch = hasPreviousVelocity ? lastPitchVelocity : 0.0F;
        var tangentLength = (float) Math.hypot(tangentYaw, tangentPitch);
        if (tangentLength > maxDegreesPerTick) {
            var scale = maxDegreesPerTick / tangentLength;
            tangentYaw *= scale;
            tangentPitch *= scale;
        }
        if (hasPreviousVelocity) {
            var firstT = 1.0D / durationTicks;
            var controlWeight = 3.0D * (1.0D - firstT) * (1.0D - firstT) * firstT;
            var jitterEnvelope = Math.sin(Math.PI * firstT);
            var jitterPhase = 0.87D;
            var firstYawJitter = Math.sin(jitterPhase) * MICRO_JITTER_YAW_DEGREES * jitterEnvelope;
            var firstPitchJitter = Math.sin(jitterPhase * 0.83D + 0.4D)
                * MICRO_JITTER_PITCH_DEGREES * jitterEnvelope;
            var yawWithoutStartControl = cubicBezier(startYaw, 0.0D, targetYaw, targetYaw, firstT);
            var pitchWithoutStartControl = cubicBezier(startPitch, 0.0D, targetPitch, targetPitch, firstT);
            startControlYaw = (float) ((startYaw + tangentYaw - firstYawJitter - yawWithoutStartControl)
                / controlWeight);
            startControlPitch = (float) ((startPitch + tangentPitch - firstPitchJitter - pitchWithoutStartControl)
                / controlWeight);
        } else {
            startControlYaw = startYaw;
            startControlPitch = startPitch;
        }
        elapsedTicks = 0;
        pathActive = true;
    }

    private void resetPath() {
        pathActive = false;
        startYaw = 0.0F;
        startPitch = 0.0F;
        startControlYaw = 0.0F;
        startControlPitch = 0.0F;
        targetYaw = 0.0F;
        targetPitch = 0.0F;
        lastYawVelocity = 0.0F;
        lastPitchVelocity = 0.0F;
        hasPreviousVelocity = false;
        elapsedTicks = 0;
        durationTicks = 0;
    }

    private static float finiteOrZero(float value) {
        return Float.isFinite(value) ? value : 0.0F;
    }
}
