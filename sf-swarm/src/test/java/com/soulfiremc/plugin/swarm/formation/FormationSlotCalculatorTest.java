package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.FormationShape;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormationSlotCalculatorTest {
    private static final double EPSILON = 1.0E-9D;

    @Test
    void squareFormationCentersEachAdaptiveRowBehindItsLeader() {
        var output = new FormationSlotCalculator.MutableOffset();
        var first = FormationSlotCalculator.calculateOffset(FormationShape.SQUARE, 0, 4, 2.0D, output);
        assertSame(output, first);
        assertEquals(-1.0D, output.right(), EPSILON);
        assertEquals(2.0D, output.back(), EPSILON);

        FormationSlotCalculator.calculateOffset(FormationShape.SQUARE, 1, 4, 2.0D, output);
        assertEquals(1.0D, output.right(), EPSILON);
        assertEquals(2.0D, output.back(), EPSILON);

        FormationSlotCalculator.calculateOffset(FormationShape.SQUARE, 2, 4, 2.0D, output);
        assertEquals(-1.0D, output.right(), EPSILON);
        assertEquals(4.0D, output.back(), EPSILON);
    }

    @Test
    void lineColumnAndWedgeHaveDistinctExpectedGeometry() {
        var output = new FormationSlotCalculator.MutableOffset();
        FormationSlotCalculator.calculateOffset(FormationShape.LINE, 0, 3, 2.0D, output);
        assertEquals(-2.0D, output.right(), EPSILON);
        assertEquals(2.0D, output.back(), EPSILON);

        FormationSlotCalculator.calculateOffset(FormationShape.COLUMN, 2, 3, 2.0D, output);
        assertEquals(0.0D, output.right(), EPSILON);
        assertEquals(6.0D, output.back(), EPSILON);

        FormationSlotCalculator.calculateOffset(FormationShape.WEDGE, 0, 3, 2.0D, output);
        assertEquals(0.0D, output.right(), EPSILON);
        assertEquals(2.0D, output.back(), EPSILON);
        FormationSlotCalculator.calculateOffset(FormationShape.WEDGE, 2, 3, 2.0D, output);
        assertEquals(1.0D, output.right(), EPSILON);
        assertEquals(4.0D, output.back(), EPSILON);
    }

    @Test
    void worldRotationMatchesMinecraftYawConventionAndReusesOutput() {
        var offset = new FormationSlotCalculator.MutableOffset().set(2.0D, 3.0D);
        var output = new FormationSlotCalculator.MutablePosition();
        var result = FormationSlotCalculator.toWorldPosition(offset, 10.0D, 64.0D, 20.0D, 0.0F, output);
        assertSame(output, result);
        assertEquals(8.0D, output.x(), EPSILON);
        assertEquals(64.0D, output.y(), EPSILON);
        assertEquals(17.0D, output.z(), EPSILON);

        FormationSlotCalculator.toWorldPosition(offset, 10.0D, 64.0D, 20.0D, 90.0F, output);
        assertEquals(13.0D, output.x(), EPSILON);
        assertEquals(64.0D, output.y(), EPSILON);
        assertEquals(18.0D, output.z(), EPSILON);

        FormationSlotCalculator.toWorldPosition(offset, 10.0D, 64.0D, 20.0D, 180.0F, output);
        assertEquals(12.0D, output.x(), EPSILON);
        assertEquals(23.0D, output.z(), EPSILON);
        FormationSlotCalculator.toWorldPosition(offset, 10.0D, 64.0D, 20.0D, 270.0F, output);
        assertEquals(7.0D, output.x(), EPSILON);
        assertEquals(22.0D, output.z(), EPSILON);
    }

    @Test
    void blockedEncirclementSlotsCanBeMappedAcrossTheOpenTargetHemisphere() {
        var output = new FormationSlotCalculator.MutablePosition();
        var ringSlot = FormationSlotCalculator.calculateEncirclementPosition(
            10.0D, 64.0D, -4.0D, 0, 4, 3.0D, output);
        assertSame(output, ringSlot);
        assertEquals(13.0D, output.x(), EPSILON);
        assertEquals(64.0D, output.y(), EPSILON);
        assertEquals(-4.0D, output.z(), EPSILON);

        for (var slot = 0; slot < 4; slot++) {
            FormationSlotCalculator.calculateOpenHemispherePosition(
                10.0D, 64.0D, -4.0D, 1.0D, 0.0D, slot, 4, 3.0D, output);
            assertTrue(output.x() > 10.0D);
            assertEquals(64.0D, output.y(), EPSILON);
            assertTrue(Math.hypot(output.x() - 10.0D, output.z() + 4.0D) <= 3.0D + EPSILON);
        }
    }

    @Test
    void widerGroupsReceiveMoreLateralCapacityAndCollisionSpacing() {
        assertEquals(1, FormationSlotCalculator.adaptiveWingWidth(FormationShape.COLUMN, 20));
        assertEquals(20, FormationSlotCalculator.adaptiveWingWidth(FormationShape.LINE, 20));
        assertTrue(FormationSlotCalculator.adaptiveWingWidth(FormationShape.SQUARE, 20) > 1);
        assertTrue(FormationSlotCalculator.adaptiveWingWidth(FormationShape.WEDGE, 20) > 1);
        assertTrue(FormationSlotCalculator.adaptiveSpacing(FormationShape.LINE, 16)
            > FormationSlotCalculator.adaptiveSpacing(FormationShape.LINE, 2));
        assertTrue(FormationSlotCalculator.leaderSeparation(FormationShape.SQUARE, 10)
            > FormationSlotCalculator.BASE_SLOT_SPACING);
        assertEquals(1, FormationSlotCalculator.depthLayers(FormationShape.LINE, 16));
        assertEquals(46_341, FormationSlotCalculator.depthLayers(FormationShape.SQUARE, Integer.MAX_VALUE));
    }

    @Test
    void rejectsInvalidSlotsSpacingAndNonFiniteWorldPositions() {
        var offset = new FormationSlotCalculator.MutableOffset();
        assertThrows(IllegalArgumentException.class,
            () -> FormationSlotCalculator.calculateOffset(FormationShape.SQUARE, 2, 2, 2.0D, offset));
        assertThrows(IllegalArgumentException.class,
            () -> FormationSlotCalculator.calculateOffset(FormationShape.LINE, 0, 1, 0.0D, offset));
        assertThrows(IllegalArgumentException.class,
            () -> FormationSlotCalculator.toWorldPosition(offset, Double.NaN, 0.0D, 0.0D, 0.0F,
                new FormationSlotCalculator.MutablePosition()));
    }
}
