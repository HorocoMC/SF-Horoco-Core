package com.soulfiremc.sfcore.api.math;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LookAtCalculator} 纯数学测试，不创建 Minecraft 实体或世界。
 */
class LookAtCalculatorTest {
    private static final float EPS = 1.0E-4F;

    @Test
    void lookAlongPositiveX() {
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 10, 0, 0);
        assertEquals(-90.0F, angles.yaw(), EPS);
        assertEquals(0.0F, angles.pitch(), EPS);
    }

    @Test
    void lookAlongPositiveZ() {
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 0, 10);
        assertEquals(0.0F, angles.yaw(), EPS);
        assertEquals(0.0F, angles.pitch(), EPS);
    }

    @Test
    void lookAlongNegativeX() {
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, -10, 0, 0);
        assertEquals(90.0F, angles.yaw(), EPS);
        assertEquals(0.0F, angles.pitch(), EPS);
    }

    @Test
    void lookAlongNegativeZ() {
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 0, -10);
        assertEquals(-180.0F, angles.yaw(), EPS);
        assertEquals(0.0F, angles.pitch(), EPS);
    }

    @Test
    void lookStraightUpAndDown() {
        var up = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 10, 0);
        var down = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, -10, 0);
        assertEquals(0.0F, up.yaw(), EPS);
        assertEquals(0.0F, down.yaw(), EPS);
        assertEquals(-90.0F, up.pitch(), EPS);
        assertEquals(90.0F, down.pitch(), EPS);
    }

    @Test
    void lookDiagonal() {
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 10, 0, 10);
        assertEquals(-45.0F, angles.yaw(), EPS);
        assertEquals(0.0F, angles.pitch(), EPS);
    }

    @Test
    void sameAndNearPositionUseNeutralAngles() {
        assertSame(RotationAngles.ZERO,
            LookAtCalculator.getLookAtAngles(5, 64, 5, 5, 64, 5));
        assertSame(RotationAngles.ZERO,
            LookAtCalculator.getLookAtAngles(0, 0, 0, 1.0E-7, 0, 0));
    }

    @Test
    void mutableOutputIsReusedWithoutChangingItsIdentity() {
        var output = new RotationAngles.Mutable();
        var result = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 0, 10, output);
        assertSame(output, result);
        assertEquals(0.0F, output.yaw(), EPS);
        assertEquals(0.0F, output.pitch(), EPS);

        LookAtCalculator.getLookAtAngles(0, 0, 0, 10, 10, 0, output);
        assertEquals(-90.0F, output.yaw(), EPS);
        assertEquals(-45.0F, output.pitch(), EPS);

        LookAtCalculator.getLookAtAngles(5, 64, 5, 5, 64, 5, output);
        assertEquals(0.0F, output.yaw(), EPS);
        assertEquals(0.0F, output.pitch(), EPS);
    }

    @Test
    void extremeCoordinatesStillProduceFiniteAngles() {
        var angles = LookAtCalculator.getLookAtAngles(
            0.0D, 0.0D, 0.0D, 1.0E200D, 1.0E200D, -1.0E200D);
        assertTrue(Float.isFinite(angles.yaw()));
        assertTrue(Float.isFinite(angles.pitch()));
        assertTrue(angles.yaw() >= -180.0F && angles.yaw() <= 180.0F);
        assertTrue(angles.pitch() >= -90.0F && angles.pitch() <= 90.0F);
    }

    @Test
    void nonFiniteInputsProduceFiniteSafeAngles() {
        var angles = LookAtCalculator.getLookAtAngles(Double.NaN, 0, 0, 1, 1, 1);
        assertSame(RotationAngles.ZERO, angles);
        assertEquals(0.0F, LookAtCalculator.normalizeYaw(Float.NaN), EPS);
        assertEquals(0.0F, LookAtCalculator.normalizeYaw(Float.POSITIVE_INFINITY), EPS);
        assertEquals(0.0F, LookAtCalculator.clampPitch(Float.NaN), EPS);
        assertEquals(90.0F, LookAtCalculator.clampPitch(Float.POSITIVE_INFINITY), EPS);
        assertEquals(-90.0F, LookAtCalculator.clampPitch(Float.NEGATIVE_INFINITY), EPS);
    }

    @Test
    void yawNormalizationAlwaysStaysInRange() {
        assertEquals(-90.0F, LookAtCalculator.normalizeYaw(270.0F), EPS);
        assertEquals(90.0F, LookAtCalculator.normalizeYaw(-270.0F), EPS);
        for (var yaw = -2000.0F; yaw <= 2000.0F; yaw += 37.5F) {
            var wrapped = LookAtCalculator.normalizeYaw(yaw);
            assertTrue(wrapped >= -180.0F && wrapped <= 180.0F);
        }
    }

    @Test
    void pitchClampStaysInRange() {
        assertEquals(90.0F, LookAtCalculator.clampPitch(120.0F), EPS);
        assertEquals(-90.0F, LookAtCalculator.clampPitch(-120.0F), EPS);
        assertEquals(45.0F, LookAtCalculator.clampPitch(45.0F), EPS);
    }

    @Test
    void immutableRotationRecordRejectsNonFiniteValuesAndNormalizes() {
        var angles = new RotationAngles(270.0F, 120.0F);
        assertEquals(-90.0F, angles.yaw(), EPS);
        assertEquals(90.0F, angles.pitch(), EPS);
        assertThrows(IllegalArgumentException.class, () -> new RotationAngles(Float.NaN, 0.0F));
    }
}
