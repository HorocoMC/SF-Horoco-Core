package com.soulfiremc.plugin.aiagent.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ActionDispatcherTest {
    @Test
    void onlyTheLastManeuverActionInAResponseCanBeSelected() {
        var actions = List.of(
            action("behavior.follow"),
            action("swarm.shape"),
            action("elytra.stop"),
            action("behavior.attack"),
            action("elytra.auto_rockets"),
            action("swarm.charge"));

        assertEquals(5, ActionDispatcher.finalManeuverActionIndex(actions));
        assertTrue(ActionDispatcher.isManeuverAction("swarm.charge"));
        assertFalse(ActionDispatcher.isManeuverAction("swarm.shape"));
        assertFalse(ActionDispatcher.isManeuverAction("elytra.auto_rockets"));
    }

    @Test
    void dispatchMarksEarlierMovementModesSupersededInsteadOfQueuingThem() {
        var actions = List.of(
            action("behavior.follow"),
            action("behavior.stop"),
            action("behavior.attack"));
        var results = ActionDispatcher.dispatch(actions, List.of(), null, Runnable::run).join();

        assertEquals(3, results.size());
        assertEquals("rejected", results.get(0).status());
        assertTrue(results.get(0).detail().contains("behavior.attack"));
        assertEquals("rejected", results.get(1).status());
        assertTrue(results.get(1).detail().contains("behavior.attack"));
        assertEquals("Bot context closed before action dispatch.", results.get(2).detail());
    }

    private static ValidatedAction action(String type) {
        return new ValidatedAction(type, null, null, null, null, null, null,
            0.0D, 0.0D, 0.0D, 0.0D, 0, 0, false, List.of(), "");
    }
}
