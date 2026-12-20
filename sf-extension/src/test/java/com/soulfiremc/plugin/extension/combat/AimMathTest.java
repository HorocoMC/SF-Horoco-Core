package com.soulfiremc.plugin.extension.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AimMathTest {
    @Test
    void wrapsAnglesIntoTheSignedRange() {
        assertEquals(0.0F, AimMath.wrapDegrees(360.0F), 1.0E-4F);
        assertEquals(-170.0F, AimMath.wrapDegrees(190.0F), 1.0E-4F);
        assertEquals(170.0F, AimMath.wrapDegrees(-190.0F), 1.0E-4F);
    }

    @Test
    void limitsDeltaVectorsToThePerTickBudget() {
        assertEquals(1.0F, AimMath.limitScale(3.0F, 4.0F, 10.0F), 1.0E-6F);
        assertEquals(0.2F, AimMath.limitScale(30.0F, 40.0F, 10.0F), 1.0E-6F);
        assertEquals(0.0F, AimMath.limitScale(Float.NaN, 1.0F, 10.0F), 1.0E-6F);
    }

    @Test
    void reportsRemainingSquaredAngularError() {
        assertEquals(25.0F, AimMath.remainingSquared(10.0F, 0.0F, 7.0F, 4.0F), 1.0E-4F);
    }
}