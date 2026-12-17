package com.soulfiremc.plugin.elytra.flight;

import com.soulfiremc.sfcore.api.math.RotationAngles;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElytraFlightMathTest {
    @Test
    void rotationUsesTheYawShortArcAndCapsPitchRateAndExtremeDives() {
        var output = new RotationAngles.Mutable();
        ElytraFlightMath.limitRotation(179.0F, 0.0F, -179.0F, 80.0F, false, output);

        assertEquals(-179.0F, output.yaw(), 1.0E-4F);
        assertEquals(ElytraFlightMath.MAX_PITCH_CHANGE_PER_TICK, output.pitch(), 1.0E-4F);
        assertTrue(output.pitch() <= ElytraFlightMath.MAX_DIVE_PITCH);
    }

    @Test
    void landingFlareKeepsANoseUpBiasAndAddsLiftAsClosingSpeedRises() {
        var output = new RotationAngles.Mutable();
        ElytraFlightMath.limitRotation(0.0F, 0.0F, 0.0F, 30.0F, true, output);

        assertEquals(-ElytraFlightMath.MAX_PITCH_CHANGE_PER_TICK, output.pitch(), 1.0E-4F);
        assertTrue(ElytraFlightMath.landingFlareLift(0.0D, 0.0D, 10.0D, 0.0D, 2.5D, 0.0D)
            > ElytraFlightMath.landingFlareLift(0.0D, 0.0D, 10.0D, 0.0D, 0.0D, 0.0D));
        assertEquals(1.5D,
            ElytraFlightMath.landingFlareLift(0.0D, 0.0D, 10.0D, 0.0D, -2.0D, 0.0D), 1.0E-9D);
    }

    @Test
    void rocketsAreSkippedWhenCurrentSpeedIsAdequateOrDestinationIsNear() {
        assertTrue(ElytraFlightMath.shouldBoost(0, 9.0D, 1_100.0D));
        assertTrue(ElytraFlightMath.shouldBoost(0, 20.0D, 1_100.0D));
        assertFalse(ElytraFlightMath.shouldBoost(0, 50.0D, 1_100.0D));
        assertFalse(ElytraFlightMath.shouldBoost(1, 1.0D, 1_100.0D));
        assertFalse(ElytraFlightMath.shouldBoost(0, 1.0D, 1_024.0D));
        assertFalse(ElytraFlightMath.shouldBoost(0, Double.NaN, 1_100.0D));
    }
}
