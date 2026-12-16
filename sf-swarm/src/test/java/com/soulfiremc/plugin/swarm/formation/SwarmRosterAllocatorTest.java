package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.SwarmRole;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SwarmRosterAllocatorTest {
    @Test
    void allocationIsStableAndBalancesSoldiersAcrossSortedGenerals() {
        var names = List.of("zulu", "bravo", "Echo", "charlie", "Alpha", "delta");
        var first = SwarmRosterAllocator.allocate(names, 2);
        var second = SwarmRosterAllocator.allocate(List.of("Alpha", "bravo", "charlie", "delta", "Echo", "zulu"), 2);

        assertEquals(first, second);
        assertEquals(SwarmRole.GENERAL, first.get("alpha").role());
        assertEquals(SwarmRole.GENERAL, first.get("bravo").role());
        assertEquals("Alpha", first.get("charlie").generalName());
        assertEquals("bravo", first.get("delta").generalName());
        assertEquals("Alpha", first.get("echo").generalName());
        assertEquals("bravo", first.get("zulu").generalName());
        assertEquals(2, first.get("alpha").squadSize());
        assertEquals(2, first.get("bravo").squadSize());
    }

    @Test
    void losingAGeneralDeterministicallyPromotesAnotherBotAndReassignsItsSquad() {
        var before = SwarmRosterAllocator.allocate(List.of("A", "B", "C", "D", "E"), 2);
        assertEquals(SwarmRole.GENERAL, before.get("a").role());
        assertEquals(SwarmRole.GENERAL, before.get("b").role());

        var after = SwarmRosterAllocator.allocate(List.of("A", "C", "D", "E"), 2);
        assertEquals(SwarmRole.GENERAL, after.get("a").role());
        assertEquals(SwarmRole.GENERAL, after.get("c").role());
        assertEquals("A", after.get("d").generalName());
        assertEquals("C", after.get("e").generalName());
        assertNull(after.get("b"));
    }

    @Test
    void clampsGeneralCountToRosterAndIgnoresBlankOrCaseDuplicateNames() {
        var assignments = SwarmRosterAllocator.allocate(List.of(" BotA ", "bota", "", "BotB"), 32);
        var reversedDuplicates = SwarmRosterAllocator.allocate(List.of("BotB", "bota", " BotA ", ""), 32);

        assertEquals(assignments, reversedDuplicates);
        assertEquals(2, assignments.size());
        assertEquals("BotA", assignments.get("bota").botName());
        assertEquals(SwarmRole.GENERAL, assignments.get("bota").role());
        assertEquals(SwarmRole.GENERAL, assignments.get("botb").role());
        assertEquals(2, assignments.get("bota").generalCount());
    }

    @Test
    void emptyRosterAndInvalidGeneralLimitsAreHandled() {
        assertEquals(0, SwarmRosterAllocator.allocate(List.of(), 1).size());
        assertNotNull(SwarmRosterAllocator.allocate(List.of("Solo"), 3).get("solo"));
        assertThrows(IllegalArgumentException.class, () -> SwarmRosterAllocator.allocate(List.of("A"), 0));
        assertThrows(IllegalArgumentException.class,
            () -> SwarmRosterAllocator.allocate(List.of("A"), SwarmRosterAllocator.MAX_GENERALS + 1));
    }
}
