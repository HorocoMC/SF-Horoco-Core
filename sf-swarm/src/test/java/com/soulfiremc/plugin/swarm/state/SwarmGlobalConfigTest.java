package com.soulfiremc.plugin.swarm.state;

import com.soulfiremc.plugin.swarm.formation.SwarmRosterAllocator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwarmGlobalConfigTest {
    private final SwarmGlobalConfig config = SwarmGlobalConfig.getInstance();

    @AfterEach
    void resetGlobalConfig() {
        config.shutdown();
    }

    @Test
    void configurationChangesAreReflectedInImmutableStatusSnapshot() {
        config.start("Commander", FormationShape.WEDGE, 3);
        var first = config.snapshot();

        assertTrue(first.active());
        assertEquals("Commander", first.commanderName());
        assertEquals(FormationShape.WEDGE, first.formationShape());
        assertEquals(3, first.requestedGeneralCount());

        config.setFormationShape(FormationShape.COLUMN);
        var second = config.snapshot();
        assertEquals(FormationShape.COLUMN, second.formationShape());
        assertTrue(second.revision() > first.revision());

        config.stop();
        assertFalse(config.snapshot().active());
    }

    @Test
    void formationSessionChangesOnlyForNewStartsAndRelaunches() {
        config.start("Commander", FormationShape.SQUARE, 2);
        var firstSession = config.formationSession();
        config.setFormationShape(FormationShape.LINE);
        assertEquals(firstSession, config.formationSession());
        config.stop();
        assertEquals(firstSession, config.formationSession());
        config.launch();
        var relaunchedSession = config.formationSession();
        assertTrue(relaunchedSession > firstSession);
        config.launch();
        assertEquals(relaunchedSession, config.formationSession());
        config.start("Commander", FormationShape.WEDGE, 1);
        assertTrue(config.formationSession() > relaunchedSession);
    }

    @Test
    void tierRostersAndTitlesSurviveStopAndLaunch() {
        config.start("Commander", FormationShape.SQUARE, 2);
        config.configureTier(2, "SquadLead", 4);
        config.configureTierRoster(3, "Scout", List.of("zulu", "Alpha"));

        var tiers = config.treeConfiguration().tiers();
        assertEquals(3, tiers.size());
        assertEquals("SquadLead", tiers.get(1).title());
        assertEquals(4, tiers.get(1).targetSize());
        assertEquals(List.of("Alpha", "zulu"), tiers.get(2).rosterNames());

        config.stop();
        config.launch();
        assertTrue(config.isActive());
        assertEquals("Scout", config.treeConfiguration().tiers().get(2).title());
    }

    @Test
    void coordinateFallbackRequiresTheSameWorldKeyAndSmoothsSharedYaw() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.observeBotPosition("Leader", 4.0D, 70.0D, 8.0D, 0.0F, "minecraft:overworld", 100L);
        assertNotNull(config.positionFor("Leader", "minecraft:overworld", 100L));
        assertNull(config.positionFor("Leader", "minecraft:the_nether", 100L));
        assertNull(config.positionFor("Leader", "minecraft:overworld", 5_000_000_101L));

        config.observeBotPosition("Leader", 4.0D, 70.0D, 8.0D, 90.0F,
            "minecraft:overworld", 50_000_100L);
        assertEquals(5.0F, config.positionFor("Leader", "minecraft:overworld", 50_000_100L).yaw());
    }

    @Test
    void latestPositionRetainsTheFreshParentDimensionForPortalTransitDetection() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.observeBotPosition("Leader", 2.0D, 68.0D, 4.0D, 0.0F,
            "minecraft:overworld", 100L);
        assertEquals("minecraft:overworld",
            config.latestPositionForNormalizedKey("leader", 100L).worldKey());

        config.observeBotPosition("Leader", 8.0D, 70.0D, -2.0D, 90.0F,
            "minecraft:the_nether", 200L);
        assertNull(config.positionForNormalizedKey("leader", "minecraft:overworld", 200L));
        var remote = config.latestPositionForNormalizedKey("leader", 200L);
        assertNotNull(remote);
        assertEquals("minecraft:the_nether", remote.worldKey());
        assertNull(config.latestPositionForNormalizedKey("leader", 5_000_000_201L));
    }

    @Test
    void stationaryLookAndTacticalRetreatKeepTheFormationHeadingLocked() {
        config.start("Commander", FormationShape.SQUARE, 1);
        assertEquals(0.0F, config.updateCommanderFormationYaw(
            "commander", 0.0F, 0.0D, 0.0D, false, 0L));

        assertEquals(0.0F, config.updateCommanderFormationYaw(
            "commander", 170.0F, 0.0D, 0.0D, false, 50_000_000L));
        assertEquals(SwarmGlobalConfig.TurnStatus.STOPPED_LOCKED, config.turnStatus());

        assertEquals(0.0F, config.updateCommanderFormationYaw(
            "commander", 170.0F, 0.0D, 1.0D, false, 100_000_000L));
        assertEquals(SwarmGlobalConfig.TurnStatus.RETREAT_LOCKED, config.turnStatus());
        assertEquals(0, config.turnIntentTicks());
    }

    @Test
    void walkingTurnRequiresEightDistinctTicksThenUsesNormalTurnRate() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.updateCommanderFormationYaw("commander", 0.0F, 0.0D, 0.0D, false, 0L);

        for (var tick = 1; tick <= SwarmGlobalConfig.TURN_INTENT_CONFIRMATION_TICKS; tick++) {
            var tickTimeNanos = tick * 50_000_000L;
            var yaw = config.updateCommanderFormationYaw(
                "commander", 180.0F, 0.0D, -1.0D, false, tickTimeNanos);
            var duplicateBotYaw = config.updateCommanderFormationYaw(
                "commander", 180.0F, 0.0D, -1.0D, false, tickTimeNanos);
            assertEquals(yaw, duplicateBotYaw);
            if (tick < SwarmGlobalConfig.TURN_INTENT_CONFIRMATION_TICKS) {
                assertEquals(0.0F, yaw);
                assertEquals(tick, config.turnIntentTicks());
                assertEquals(SwarmGlobalConfig.TurnStatus.TURN_CONFIRMING, config.turnStatus());
            } else {
                assertEquals(4.5F, Math.abs(yaw), 1.0E-4F);
                assertEquals(SwarmGlobalConfig.TurnStatus.CONFIRMED_TURN, config.turnStatus());
            }
        }
    }

    @Test
    void smallHeadingCorrectionsFollowAtNormalSpeedEvenDuringLateralMovement() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.updateCommanderFormationYaw("commander", 0.0F, 0.0D, 0.0D, false, 0L);

        var yaw = config.updateCommanderFormationYaw(
            "commander", 30.0F, -0.8660254037844386D, -0.5D, false, 50_000_000L);

        assertEquals(4.5F, yaw, 1.0E-4F);
        assertEquals(0, config.turnIntentTicks());
        assertEquals(SwarmGlobalConfig.TurnStatus.CRUISE_FOLLOW, config.turnStatus());
    }

    @Test
    void sprintingForwardUsesTheImmediateFastTurnChannel() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.updateCommanderFormationYaw("commander", 0.0F, 0.0D, 0.0D, false, 0L);

        var firstYaw = config.updateCommanderFormationYaw(
            "commander", 90.0F, -1.0D, 0.0D, true, 50_000_000L);
        var secondYaw = config.updateCommanderFormationYaw(
            "commander", 90.0F, -1.0D, 0.0D, true, 100_000_000L);

        assertEquals(12.0F, firstYaw, 1.0E-4F);
        assertEquals(24.0F, secondYaw, 1.0E-4F);
        assertEquals(SwarmGlobalConfig.TurnStatus.EMERGENCY_TURN, config.turnStatus());
        assertEquals(SwarmGlobalConfig.TURN_INTENT_CONFIRMATION_TICKS, config.turnIntentTicks());
    }

    @Test
    void manualHeadingLockOverridesSprintUntilExplicitlyUnlocked() {
        config.start("Commander", FormationShape.SQUARE, 1);
        config.updateCommanderFormationYaw("commander", 0.0F, 0.0D, 0.0D, false, 0L);
        assertTrue(config.lockFormationHeading());

        assertEquals(0.0F, config.updateCommanderFormationYaw(
            "commander", 180.0F, 0.0D, -1.0D, true, 50_000_000L));
        assertEquals(SwarmGlobalConfig.TurnStatus.MANUAL_LOCKED, config.turnStatus());
        assertEquals(0, config.turnIntentTicks());

        assertTrue(config.unlockFormationHeading());
        var yaw = config.updateCommanderFormationYaw(
            "commander", 180.0F, 0.0D, -1.0D, true, 100_000_000L);
        assertEquals(12.0F, Math.abs(yaw), 1.0E-4F);
        assertEquals(SwarmGlobalConfig.TurnStatus.EMERGENCY_TURN, config.turnStatus());
    }

    @Test
    void rejectsInvalidCommanderNamesAndGeneralCounts() {
        assertThrows(IllegalArgumentException.class,
            () -> config.start(" \n ", FormationShape.SQUARE, 1));
        assertThrows(IllegalArgumentException.class,
            () -> config.start("Alex", FormationShape.SQUARE, 0));
        assertThrows(IllegalArgumentException.class,
            () -> config.start("Alex", FormationShape.SQUARE, SwarmRosterAllocator.MAX_GENERALS + 1));
        assertThrows(IllegalStateException.class, () -> config.setFormationShape(FormationShape.LINE));
    }
}
