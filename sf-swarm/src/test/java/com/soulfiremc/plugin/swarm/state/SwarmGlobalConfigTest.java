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
