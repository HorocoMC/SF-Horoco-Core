package com.soulfiremc.plugin.behavior.controller;

import com.soulfiremc.sfcore.api.math.RotationAngles;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmoothCameraHelperTest {
    @Test
    void cubicBezierHasClampedEndpointsAndSmoothstepMidpoint() {
        assertEquals(0.0D, SmoothCameraHelper.cubicBezier(0.0D, 0.0D, 1.0D, 1.0D, -1.0D), 1.0E-9D);
        assertEquals(0.5D, SmoothCameraHelper.cubicBezier(0.0D, 0.0D, 1.0D, 1.0D, 0.5D), 1.0E-9D);
        assertEquals(1.0D, SmoothCameraHelper.cubicBezier(0.0D, 0.0D, 1.0D, 1.0D, 2.0D), 1.0E-9D);
    }

    @Test
    void yawUsesTheShortestPathAcrossTheWrapBoundary() {
        var helper = new SmoothCameraHelper();
        helper.setEnabled(true);
        var output = new RotationAngles.Mutable();
        var yaw = 179.0F;

        for (var tick = 0; tick < 3; tick++) {
            helper.step(yaw, 0.0F, -179.0F, 0.0F, 30.0F, output);
            assertTrue(Math.abs(SmoothCameraHelper.wrapDegrees(output.yaw() - yaw)) < 2.0F);
            yaw = output.yaw();
        }

        assertTrue(Math.abs(SmoothCameraHelper.wrapDegrees(-179.0F - yaw)) < 0.02F);
    }

    @Test
    void retargetingCarriesAngularVelocityThroughTheBezierStartControlPoint() {
        var helper = new SmoothCameraHelper();
        helper.setEnabled(true);
        var output = new RotationAngles.Mutable();
        var yaw = 0.0F;
        var lastVelocity = 0.0F;

        for (var tick = 0; tick < 5; tick++) {
            var previousYaw = yaw;
            helper.step(yaw, 0.0F, 80.0F, 0.0F, 15.0F, output);
            yaw = output.yaw();
            lastVelocity = SmoothCameraHelper.wrapDegrees(yaw - previousYaw);
        }

        var previousYaw = yaw;
        helper.step(yaw, 0.0F, -80.0F, 0.0F, 15.0F, output);
        var retargetVelocity = SmoothCameraHelper.wrapDegrees(output.yaw() - previousYaw);

        assertTrue(Math.abs(retargetVelocity - lastVelocity) < 1.0F,
            "the retarget step should remain close to the previous angular velocity");
        assertTrue(Math.abs(retargetVelocity) <= 15.0F);
    }

    @Test
    void interpolationRespectsPerTickCapAndUsesRequestedAnglesWhenDisabled() {
        var helper = new SmoothCameraHelper();
        var output = new RotationAngles.Mutable();
        helper.setEnabled(true);
        helper.step(0.0F, 0.0F, 120.0F, 0.0F, 1.0F, output);
        assertTrue(Math.abs(SmoothCameraHelper.wrapDegrees(output.yaw())) <= 1.0F);

        helper.setEnabled(false);
        helper.step(output.yaw(), output.pitch(), -70.0F, 12.0F, 1.0F, output);
        assertEquals(-70.0F, output.yaw(), 1.0E-5F);
        assertEquals(12.0F, output.pitch(), 1.0E-5F);
    }

    @Test
    void invalidInputsFailClosedWithoutWritingNonFiniteAngles() {
        var helper = new SmoothCameraHelper();
        helper.setEnabled(true);
        var output = new RotationAngles.Mutable(15.0F, 2.0F);

        var remaining = helper.step(Float.NaN, Float.POSITIVE_INFINITY, 20.0F, 5.0F, 10.0F, output);

        assertEquals(Float.POSITIVE_INFINITY, remaining);
        assertEquals(0.0F, output.yaw());
        assertEquals(0.0F, output.pitch());
    }

    @Test
    void nullOutputIsRejected() {
        var helper = new SmoothCameraHelper();
        org.junit.jupiter.api.Assertions.assertThrows(
            NullPointerException.class,
            () -> helper.step(0.0F, 0.0F, 10.0F, 0.0F, 10.0F, null));
    }
}
