package com.soulfiremc.plugin.swarm.state;

import com.soulfiremc.plugin.swarm.formation.SwarmRosterAllocator;
import com.soulfiremc.plugin.swarm.formation.SwarmTreeCompiler;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SwarmStateTest {
    @Test
    void surroundAndChargeTransitionsAreExplicitAndReformCanClearThem() {
        var state = new SwarmState();
        state.startSwarmSurround("Dummy", 1, 3);
        assertTrue(state.isCharging());
        assertTrue(state.isSurroundOnly());
        assertEquals("Dummy", state.swarmChargeTarget());
        assertEquals(1, state.chargeSlotIndex());
        assertEquals(3, state.chargeSlotCount());
        assertTrue(state.takeSwarmCharge());
        assertFalse(state.isCharging());
        assertFalse(state.isSurroundOnly());
        state.startSwarmCharge("Player", 0, 1);
        assertTrue(state.isCharging());
        assertFalse(state.isSurroundOnly());
        state.dispose();
        assertFalse(state.isSurroundOnly());
    }

    @Test
    void formationSessionIsConsumedOnce() {
        var state = new SwarmState();
        assertTrue(state.beginFormationSession(1L));
        assertFalse(state.beginFormationSession(1L));
        assertTrue(state.beginFormationSession(2L));
        assertFalse(state.beginFormationSession(2L));
    }

    @Test
    void formationArrivalUsesHysteresisAndClearsWhenAnchorIsLost() {
        var state = new SwarmState();
        assertFalse(state.updateInPosition(0.46D * 0.46D));
        assertTrue(state.updateInPosition(0.45D * 0.45D));
        assertTrue(state.updateInPosition(1.25D * 1.25D));
        assertFalse(state.updateInPosition(1.26D * 1.26D));
        assertTrue(state.updateInPosition(0.0D));
        state.clearAnchor();
        assertFalse(state.inPosition());
    }

    @Test
    void appliesAssignmentAndClearsSlotWithoutDisposingAttachment() {
        var assignment = SwarmRosterAllocator.allocate(java.util.List.of("General", "Soldier"), 1).get("soldier");
        var state = new SwarmState();
        state.applyAssignment(assignment, 7L);
        state.setAnchor(10.0D, 64.0D, 20.0D, 90.0F);
        state.setTarget(12.0D, 64.0D, 22.0D);
        state.startSwarmCharge("Target");
        state.markMovementActive();

        assertEquals(SwarmRole.SOLDIER, state.role());
        assertEquals("General", state.generalName());
        assertEquals(0, state.slotIndex());
        assertEquals(1, state.squadSize());
        assertEquals(7L, state.rosterGeneration());
        assertTrue(state.hasAnchor());
        assertTrue(state.hasTarget());
        assertTrue(state.isMovementActive());

        state.clearAssignment(8L);
        assertEquals(SwarmRole.NONE, state.role());
        assertEquals(-1, state.slotIndex());
        assertFalse(state.hasAnchor());
        assertFalse(state.hasTarget());
        assertFalse(state.isMovementActive());
        assertFalse(state.isCharging());
        assertEquals(8L, state.rosterGeneration());
        assertFalse(state.isDisposed());
    }

    @Test
    void compiledTreeNodeCachesParentTierTitleOffsetAndChargeOwnership() {
        var state = new SwarmState();
        var member = new SwarmTreeCompiler.CompiledMember(
            "Scout", "scout", "Leader", "leader", 3, "Scout", 1, 2,
            "Captain", 0, 1, 1, 2.5D, 4.0D, 10.0D, 6.0D);
        var parentUuid = UUID.randomUUID();

        state.applyCompiledMember(member, 19L);
        state.setParentPlayerUuid(parentUuid);
        state.startSwarmCharge("Target");
        state.applyCompiledMember(member, 19L);

        assertEquals("Leader", state.parentName());
        assertEquals(3, state.tier());
        assertEquals("Scout", state.tierTitle());
        assertEquals(2.5D, state.offsetRight());
        assertEquals(4.0D, state.offsetBack());
        assertEquals(parentUuid, state.parentPlayerUuid());
        assertTrue(state.isCharging());
        assertEquals("Target", state.swarmChargeTarget());
        assertTrue(state.takeSwarmCharge());
        assertFalse(state.isCharging());
    }

    @Test
    void chargeStoresStableEncirclementSlotsAndRejectsInvalidAssignments() {
        var state = new SwarmState();
        state.startSwarmCharge("Target", 3, 8);

        assertTrue(state.isCharging());
        assertEquals(3, state.chargeSlotIndex());
        assertEquals(8, state.chargeSlotCount());
        state.takeSwarmCharge();
        assertEquals(0, state.chargeSlotIndex());
        assertEquals(1, state.chargeSlotCount());

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
            () -> state.startSwarmCharge("Target", 8, 8));
    }

    @Test
    void collisionAvoidanceOffsetsSmoothAndDecayBackTowardTheCompiledSlot() {
        var state = new SwarmState();
        state.collisionAvoidanceScratch().set(0.6D, 0.0D);
        state.updateCollisionAvoidance(0.6D, 0.0D);
        assertEquals(0.21D, state.collisionAvoidanceX(), 1.0E-9D);
        assertEquals(0.0D, state.collisionAvoidanceZ(), 1.0E-9D);
        assertTrue(state.hasCollisionAvoidanceSample());

        state.decayCollisionAvoidance();
        assertTrue(state.collisionAvoidanceX() > 0.0D);
        assertTrue(state.collisionAvoidanceX() < 0.21D);
        state.clearAssignment(3L);
        assertFalse(state.hasCollisionAvoidanceSample());
        assertEquals(0.0D, state.collisionAvoidanceX());
    }

    @Test
    void disposalIsIdempotentAndRejectsFurtherAssignments() {
        var state = new SwarmState();
        var assignment = SwarmRosterAllocator.allocate(java.util.List.of("A"), 1).get("a");
        state.applyAssignment(assignment, 1L);
        state.setTarget(1.0D, 2.0D, 3.0D);

        state.dispose();
        state.dispose();
        state.applyAssignment(assignment, 2L);
        state.setTarget(4.0D, 5.0D, 6.0D);

        assertTrue(state.isDisposed());
        assertEquals(SwarmRole.NONE, state.role());
        assertFalse(state.hasTarget());
        assertFalse(state.markMovementActive());
    }
}
