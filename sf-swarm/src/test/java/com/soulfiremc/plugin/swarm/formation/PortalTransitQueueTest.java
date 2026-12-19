package com.soulfiremc.plugin.swarm.formation;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PortalTransitQueueTest {
    @AfterEach
    void clearQueueSessions() {
        PortalTransitQueue.clearAll();
    }

    @Test
    void theFirstTwoSoldiersEnterAndLaterWavesWaitForEveryEarlierWave() {
        assertEqualsWaveStart(0, 0);
        assertEqualsWaveStart(1, 0);
        assertEqualsWaveStart(2, 2);
        assertEqualsWaveStart(5, 4);

        assertTrue(PortalTransitQueue.mayEnter(0, false));
        assertTrue(PortalTransitQueue.mayEnter(1, false));
        assertFalse(PortalTransitQueue.mayEnter(2, false));
        assertTrue(PortalTransitQueue.mayEnter(2, true));
        assertFalse(PortalTransitQueue.mayEnter(-1, true));
    }

    @Test
    void sessionsShareOneCanonicalDoorPerGroupAndSourceDimension() {
        var first = PortalTransitQueue.acquire("alpha", "minecraft:overworld", 123L, 6, 100L);
        var sameDoor = PortalTransitQueue.acquire("alpha", "minecraft:overworld", 123L, 6, 200L);
        var anotherMemberDoorProbe = PortalTransitQueue.acquire(
            "alpha", "minecraft:overworld", 124L, 6, 200L);
        var otherDimension = PortalTransitQueue.acquire("alpha", "minecraft:the_nether", 123L, 6, 200L);

        assertSame(first, sameDoor);
        assertSame(first, anotherMemberDoorProbe);
        assertNotSame(first, otherDimension);
        assertEquals(123L, first.portalPosition());
        assertEquals(100L, first.startedAtNanos());
        assertEquals(6, first.memberCount());
        assertFalse(first.isCompleted());

        first.markCompleted();
        var nextTransit = PortalTransitQueue.acquire("alpha", "minecraft:overworld", 123L, 6, 300L);
        assertNotSame(first, nextTransit);
    }

    private static void assertEqualsWaveStart(int soldierIndex, int expected) {
        assertEquals(expected, PortalTransitQueue.firstSoldierIndexInWave(soldierIndex));
    }
}
