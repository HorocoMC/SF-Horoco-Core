package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwarmCollisionAvoidanceTest {
    @Test
    void closePeerProducesABoundedLateralStepToTheOppositeSide() {
        var offset = new SwarmCollisionAvoidance.MutableOffset();
        var peer = new SwarmGlobalConfig.PositionSnapshot(
            "Bravo", 0.8D, 64.0D, 0.0D, 0.0F, "minecraft:overworld", null, 1_000L);

        SwarmCollisionAvoidance.calculateOffset(
            "alpha", "minecraft:overworld", 0.0D, 64.0D, 0.0D, 0.0F, List.of(peer), 1_000L, offset);

        assertTrue(offset.x() < 0.0D);
        assertEquals(0.0D, offset.z(), 1.0E-9D);
        assertTrue(Math.hypot(offset.x(), offset.z()) <= SwarmCollisionAvoidance.MAX_LATERAL_OFFSET);
    }

    @Test
    void coincidentBotsChooseOppositeStableSidesWithoutDividingByZero() {
        var alphaOffset = new SwarmCollisionAvoidance.MutableOffset();
        var bravoOffset = new SwarmCollisionAvoidance.MutableOffset();
        var alpha = new SwarmGlobalConfig.PositionSnapshot(
            "Alpha", 5.0D, 64.0D, 5.0D, 0.0F, "minecraft:overworld", null, 2_000L);
        var bravo = new SwarmGlobalConfig.PositionSnapshot(
            "Bravo", 5.0D, 64.0D, 5.0D, 0.0F, "minecraft:overworld", null, 2_000L);

        SwarmCollisionAvoidance.calculateOffset(
            "alpha", "minecraft:overworld", 5.0D, 64.0D, 5.0D, 0.0F, List.of(bravo), 2_000L, alphaOffset);
        SwarmCollisionAvoidance.calculateOffset(
            "bravo", "minecraft:overworld", 5.0D, 64.0D, 5.0D, 0.0F, List.of(alpha), 2_000L, bravoOffset);

        assertTrue(alphaOffset.x() < 0.0D);
        assertTrue(bravoOffset.x() > 0.0D);
        assertTrue(Double.isFinite(alphaOffset.x()) && Double.isFinite(bravoOffset.x()));
    }

    @Test
    void ignoresPeersOnDifferentVerticalLevels() {
        var output = new SwarmCollisionAvoidance.MutableOffset();
        var upperFloorPeer = new SwarmGlobalConfig.PositionSnapshot(
            "Bravo", 0.25D, 72.0D, 0.0D, 0.0F, "minecraft:overworld", null, 3_000L);

        SwarmCollisionAvoidance.calculateOffset(
            "alpha", "minecraft:overworld", 0.0D, 64.0D, 0.0D, 0.0F,
            List.of(upperFloorPeer), 3_000L, output);

        assertEquals(0.0D, output.x(), 1.0E-9D);
        assertEquals(0.0D, output.z(), 1.0E-9D);
    }

    @Test
    void ignoresSelfOtherDimensionsStalePositionsAndDistantPeers() {
        var output = new SwarmCollisionAvoidance.MutableOffset();
        var positions = List.of(
            new SwarmGlobalConfig.PositionSnapshot(
                "Alpha", 0.1D, 64.0D, 0.0D, 0.0F, "minecraft:overworld", null, 1_000L),
            new SwarmGlobalConfig.PositionSnapshot(
                "Bravo", 0.1D, 64.0D, 0.0D, 0.0F, "minecraft:the_nether", null, 1_000L),
            new SwarmGlobalConfig.PositionSnapshot(
                "Charlie", 0.1D, 64.0D, 0.0D, 0.0F, "minecraft:overworld", null, 0L),
            new SwarmGlobalConfig.PositionSnapshot(
                "Delta", 2.0D, 64.0D, 0.0D, 0.0F, "minecraft:overworld", null, 1_000L));

        SwarmCollisionAvoidance.calculateOffset(
            "alpha", "minecraft:overworld", 0.0D, 64.0D, 0.0D, 0.0F, positions, 10_000_000_000L, output);

        assertEquals(0.0D, output.x(), 1.0E-9D);
        assertEquals(0.0D, output.z(), 1.0E-9D);
    }
}
