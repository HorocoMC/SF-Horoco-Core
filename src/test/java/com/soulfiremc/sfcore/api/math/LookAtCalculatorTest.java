package com.soulfiremc.sfcore.api.math;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LookAtCalculator} 纯数学单元测试（不依赖 Minecraft 运行时）。
 */
class LookAtCalculatorTest {
    private static final float EPS = 1.0E-4F;

    @Test
    void lookAlongPositiveX() {
        // 朝 +X 看：atan2(0, 10) = 0 -> yaw = -90，pitch = 0。
        assertArrayEquals(new float[]{-90.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(0, 0, 0, 10, 0, 0), EPS);
    }

    @Test
    void lookAlongPositiveZ() {
        // 朝 +Z 看：atan2(10, 0) = 90 -> yaw = 0。
        assertArrayEquals(new float[]{0.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 0, 10), EPS);
    }

    @Test
    void lookAlongNegativeX() {
        // 朝 -X 看：atan2(0, -10) = 180 -> yaw = 90。
        assertArrayEquals(new float[]{90.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(0, 0, 0, -10, 0, 0), EPS);
    }

    @Test
    void lookAlongNegativeZ() {
        // 朝 -Z 看：atan2(-10, 0) = -90 -> yaw = -180（规范化下界）。
        assertArrayEquals(new float[]{-180.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 0, -10), EPS);
    }

    @Test
    void lookStraightUp() {
        // 正上方：水平距离为 0，atan2(dy, 0) = 90 -> pitch = -90（抬头）。
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, 10, 0);
        assertEquals(-90.0F, angles[1], EPS);
    }

    @Test
    void lookStraightDown() {
        // 正下方：pitch = +90（低头）。
        var angles = LookAtCalculator.getLookAtAngles(0, 0, 0, 0, -10, 0);
        assertEquals(90.0F, angles[1], EPS);
    }

    @Test
    void lookDiagonal() {
        // 对角线 (+X, +Z)：atan2(10, 10) = 45 -> yaw = -45。
        assertArrayEquals(new float[]{-45.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(0, 0, 0, 10, 0, 10), EPS);
    }

    @Test
    void samePositionIsSafe() {
        // 起点与目标重合：atan2(0, 0) = 0，不产生 NaN，结果确定。
        var angles = LookAtCalculator.getLookAtAngles(5, 64, 5, 5, 64, 5);
        assertArrayEquals(new float[]{-90.0F, 0.0F}, angles, EPS);
    }

    @Test
    void normalizeYawWraps() {
        assertEquals(-90.0F, LookAtCalculator.normalizeYaw(270.0F), EPS);
        assertEquals(90.0F, LookAtCalculator.normalizeYaw(-270.0F), EPS);
        assertEquals(0.0F, LookAtCalculator.normalizeYaw(360.0F), EPS);
        assertEquals(0.0F, LookAtCalculator.normalizeYaw(-360.0F), EPS);
        // 任意输入都必须落在 [-180, 180]。
        for (var yaw = -2000.0F; yaw <= 2000.0F; yaw += 37.5F) {
            var wrapped = LookAtCalculator.normalizeYaw(yaw);
            assertTrue(wrapped >= -180.0F && wrapped <= 180.0F,
                "yaw out of range: " + yaw + " -> " + wrapped);
        }
    }

    @Test
    void clampPitchClamps() {
        assertEquals(90.0F, LookAtCalculator.clampPitch(120.0F), EPS);
        assertEquals(-90.0F, LookAtCalculator.clampPitch(-120.0F), EPS);
        assertEquals(45.0F, LookAtCalculator.clampPitch(45.0F), EPS);
    }

    @Test
    void nonFiniteInputsProduceSafeAngles() {
        assertArrayEquals(new float[]{0.0F, 0.0F},
            LookAtCalculator.getLookAtAngles(Double.NaN, 0, 0, 1, 1, 1), EPS);
        assertEquals(0.0F, LookAtCalculator.normalizeYaw(Float.NaN), EPS);
        assertEquals(0.0F, LookAtCalculator.clampPitch(Float.NaN), EPS);
    }
}
