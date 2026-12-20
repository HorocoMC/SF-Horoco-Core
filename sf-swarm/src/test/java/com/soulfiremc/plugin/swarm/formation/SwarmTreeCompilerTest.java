package com.soulfiremc.plugin.swarm.formation;

import com.soulfiremc.plugin.swarm.state.FormationShape;
import com.soulfiremc.plugin.swarm.state.SwarmTierDefinition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwarmTreeCompilerTest {
    private static final SwarmTreeCompiler COMPILER = new SwarmTreeCompiler();

    @Test
    void compilesArbitraryTiersInStableNameOrder() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Captain", 2, List.of()),
            new SwarmTierDefinition(2, "Sergeant", 2, List.of()),
            new SwarmTierDefinition(3, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var first = compile(tiers, Map.of(), List.of("Zulu", "Bravo", "Echo", "Charlie", "Alpha", "Delta"), 1L);
        var reordered = compile(tiers, Map.of(), List.of("Alpha", "Delta", "Charlie", "Echo", "Bravo", "Zulu"), 2L);

        assertEquals(first.members(), reordered.members());
        assertEquals(List.of("Alpha", "Bravo"), first.tiers().get(0).members());
        assertEquals(List.of("Charlie", "Delta"), first.tiers().get(1).members());
        assertEquals(List.of("Echo", "Zulu"), first.tiers().get(2).members());
        assertEquals("Captain", first.membersByNormalizedName().get("alpha").title());
        assertEquals(2, first.membersByNormalizedName().get("charlie").tier());
        assertEquals("Alpha", first.membersByNormalizedName().get("charlie").parentName());
        assertEquals(3, first.membersByNormalizedName().get("echo").tier());
        assertEquals("Charlie", first.membersByNormalizedName().get("echo").parentName());
    }

    @Test
    void emptySingleAndCommanderOnlyRostersCompileWithoutSyntheticMembers() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Leader", 2, List.of()),
            new SwarmTierDefinition(2, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));

        var empty = compile(tiers, Map.of(), List.of(), 1L);
        assertTrue(empty.members().isEmpty());
        assertEquals(1.0D, empty.subtreeWidth());
        assertEquals(0.5D, empty.subtreeDepth());

        var commanderOnly = compile(tiers, Map.of(), List.of("Commander"), 2L);
        assertTrue(commanderOnly.members().isEmpty());

        var single = compile(tiers, Map.of(), List.of("Solo"), 3L);
        assertEquals(1, single.members().size());
        assertEquals(1, single.tiers().getFirst().onlineMemberCount());
        assertEquals("Commander", single.members().getFirst().parentName());
    }

    @Test
    void explicitParentOverridesAreAppliedAndTierRulesAreValidated() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Leader", 2, List.of()),
            new SwarmTierDefinition(2, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var tree = compile(tiers, Map.of("charlie", "bravo"), List.of("Alpha", "Bravo", "Charlie"), 1L);

        assertEquals("Bravo", tree.membersByNormalizedName().get("charlie").parentName());
        assertNull(COMPILER.validateParentOverride("Charlie", "Bravo", tree, Map.of()));
        assertTrue(COMPILER.validateParentOverride("Charlie", "Charlie", tree, Map.of()).contains("own parent"));
        assertTrue(COMPILER.validateParentOverride("Alpha", "Charlie", tree, Map.of()).contains("higher tier"));
        assertTrue(COMPILER.validateParentOverride(
            "Charlie", "Alpha", tree, Map.of("alpha", "charlie")).contains("cycle"));
    }

    @Test
    void invalidSelfCyclesAndDownwardOverridesAreIgnoredDuringTreeConstruction() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Leader", 1, List.of()),
            new SwarmTierDefinition(2, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var overrides = Map.of(
            "alpha", "bravo",
            "bravo", "alpha",
            "charlie", "charlie");
        var tree = compile(tiers, overrides, List.of("Alpha", "Bravo", "Charlie"), 1L);

        assertEquals(1, tree.membersByNormalizedName().get("alpha").tier());
        assertEquals("Alpha", tree.membersByNormalizedName().get("bravo").parentName());
        assertEquals("Alpha", tree.membersByNormalizedName().get("charlie").parentName());
        assertTrue(tree.warnings().stream().anyMatch(warning -> warning.toLowerCase().contains("cyclic")));
        assertFalse(tree.membersByNormalizedName().get("bravo").parentName().equalsIgnoreCase("bravo"));
    }

    @Test
    void allFormationShapesSeparateSiblingSubtreesUsingBottomUpWidths() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Leader", 2, List.of()),
            new SwarmTierDefinition(2, "Sergeant", 4, List.of()),
            new SwarmTierDefinition(3, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var online = List.of("Alpha", "Bravo", "Charlie", "Delta", "Echo", "Foxtrot", "Golf", "Hotel",
            "India", "Juliet", "Kilo", "Lima", "Mike", "November");

        for (var shape : FormationShape.values()) {
            var tree = COMPILER.compile("Commander", shape, tiers, Map.of(), online, 1L, 2L, 3L);
            var left = tree.membersByNormalizedName().get("charlie");
            var right = tree.membersByNormalizedName().get("echo");
            assertNotNull(left);
            assertNotNull(right);
            assertEquals(left.parentName(), right.parentName());
            var separation = Math.hypot(left.offsetRight() - right.offsetRight(), left.offsetBack() - right.offsetBack());
            var requiredSeparation = (left.subtreeWidth() + right.subtreeWidth()) * 0.5D
                + FormationSlotCalculator.BASE_SLOT_SPACING;
            assertTrue(separation + 1.0E-9D >= requiredSeparation,
                shape + " overlaps sibling subtrees: separation=" + separation + ", required=" + requiredSeparation);
            assertTrue(tree.subtreeWidth() >= left.subtreeWidth());
            assertTrue(tree.subtreeDepth() > 0.5D);
        }
    }

    @Test
    void losingAnExplicitParentFailsOverAndRecoveryRestoresTheOverride() {
        var tiers = List.of(
            new SwarmTierDefinition(1, "Leader", 1, List.of()),
            new SwarmTierDefinition(2, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var online = List.of("Alpha", "Bravo", "Charlie");
        var before = compile(tiers, Map.of("charlie", "alpha"), online, 1L);
        var duringFailover = compile(tiers, Map.of("charlie", "alpha"), List.of("Bravo", "Charlie"), 2L);
        var afterRecovery = compile(tiers, Map.of("charlie", "alpha"), online, 3L);

        assertEquals("Alpha", before.membersByNormalizedName().get("charlie").parentName());
        assertEquals("Bravo", duringFailover.membersByNormalizedName().get("charlie").parentName());
        assertEquals("Alpha", afterRecovery.membersByNormalizedName().get("charlie").parentName());
    }

    @Test
    void leafSlotsFollowSameWorldLateralOrderAndFallBackWhenPositionsAreMissing() {
        var tiers = List.of(new SwarmTierDefinition(1, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var parent = new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
            "Commander", 0, 64, 0, 0, "overworld", 1L);
        var alpha = new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
            "Alpha", -10, 64, 0, 0, "overworld", 1L);
        var zulu = new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
            "Zulu", 10, 64, 0, 0, "overworld", 1L);
        var names = List.of("Alpha", "Zulu");
        var sorted = COMPILER.compile("Commander", FormationShape.LINE, tiers, Map.of(), names,
            1L, 1L, 1L, Map.of("commander", parent, "alpha", alpha, "zulu", zulu));
        assertTrue(sorted.membersByNormalizedName().get("zulu").offsetRight()
            < sorted.membersByNormalizedName().get("alpha").offsetRight());

        var fallback = COMPILER.compile("Commander", FormationShape.LINE, tiers, Map.of(), names,
            2L, 1L, 1L, Map.of("commander", parent, "alpha", alpha));
        assertTrue(fallback.membersByNormalizedName().get("alpha").offsetRight()
            < fallback.membersByNormalizedName().get("zulu").offsetRight());

        var otherWorld = new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
            "Zulu", 10, 64, 0, 0, "nether", 1L);
        var crossWorld = COMPILER.compile("Commander", FormationShape.LINE, tiers, Map.of(), names,
            3L, 1L, 1L, Map.of("commander", parent, "alpha", alpha, "zulu", otherWorld));
        assertTrue(crossWorld.membersByNormalizedName().get("alpha").offsetRight()
            < crossWorld.membersByNormalizedName().get("zulu").offsetRight());
    }

    @Test
    void multiRowLeafSlotsAreAssignedInLateralOrderRatherThanRowOrder() {
        var tiers = List.of(new SwarmTierDefinition(1, "Member", SwarmTierDefinition.UNBOUNDED, List.of()));
        var names = List.of("Alpha", "Bravo", "Charlie", "Delta");
        var positions = new java.util.HashMap<String, com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot>();
        positions.put("commander", new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
            "Commander", 0, 64, 0, 0, "world", 1L));
        for (var i = 0; i < names.size(); i++) {
            var name = names.get(i);
            positions.put(name.toLowerCase(java.util.Locale.ROOT),
                new com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.PositionSnapshot(
                    name, 10 - i * 5, 64, 0, 0, "world", 1L));
        }
        var tree = COMPILER.compile("Commander", FormationShape.SQUARE, tiers, Map.of(), names,
            1L, 1L, 1L, positions);
        for (var i = 1; i < names.size(); i++) {
            var previous = tree.membersByNormalizedName().get(names.get(i - 1).toLowerCase(java.util.Locale.ROOT));
            var current = tree.membersByNormalizedName().get(names.get(i).toLowerCase(java.util.Locale.ROOT));
            assertTrue(previous.offsetRight() <= current.offsetRight());
        }
        assertEquals(4, tree.members().stream()
            .map(member -> member.offsetRight() + ":" + member.offsetBack()).distinct().count());
    }

    private static SwarmTreeCompiler.CompiledTree compile(
        List<SwarmTierDefinition> tiers,
        Map<String, String> overrides,
        List<String> online,
        long generation
    ) {
        return COMPILER.compile("Commander", FormationShape.SQUARE, tiers, overrides, online,
            generation, 1L, 1L);
    }
}
