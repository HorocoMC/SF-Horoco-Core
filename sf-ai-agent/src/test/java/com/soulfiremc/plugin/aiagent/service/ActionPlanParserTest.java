package com.soulfiremc.plugin.aiagent.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ActionPlanParserTest {
    @Test
    void stripsMarkdownFenceAndParsesBoundedCoordinates() {
        var response = ActionPlanParser.parse("""
            <think>Ignore this untrusted draft: {"actions":[{"type":"swarm.stop"}]}</think>
            ```json
            {"reply":"Moving now.","actions":[{"type":"behavior.goto","parameters":{"x":"12.5","y":70,"z":-4}}]}
            ```
            """, "BotOne");

        assertEquals("Moving now.", response.reply());
        assertEquals(1, response.actions().size());
        assertEquals("behavior.goto", response.actions().getFirst().type());
        assertEquals(12.5D, response.actions().getFirst().x(), 0.0D);
        assertTrue(response.rejectedActions().isEmpty());
    }

    @Test
    void rejectsUnsafeOrUnknownActionsAndRetainsNoop() {
        var response = ActionPlanParser.parse("""
            {"reply":"No change.","actions":[
              {"type":"behavior.goto","x":999999999,"y":64,"z":0},
              {"type":"swarm.explode"},
              {"type":"noop","reason":"No safe action."}
            ]}
            """, "BotOne");

        assertEquals(1, response.actions().size());
        assertEquals("noop", response.actions().getFirst().type());
        assertEquals(2, response.rejectedActions().size());
    }

    @Test
    void findsJsonAfterProseAndIgnoresBracesInsideJsonStrings() {
        var response = ActionPlanParser.parse("""
            Here is the plan {plain-language note}; an example object is {"type":"noop"}.
            The actual JSON follows:
            {"reply":"Move toward {east}.","actions":[{"type":"noop"}]}
            """, "BotOne");

        assertEquals("Move toward {east}.", response.reply());
        assertEquals(1, response.actions().size());
        assertTrue(response.rejectedActions().isEmpty());
    }

    @Test
    void rejectsMalformedNestedParametersWithoutThrowing() {
        var response = ActionPlanParser.parse("""
            {"reply":"No action.","actions":[
              {"type":"behavior.goto","parameters":[]}
            ]}
            """, "BotOne");

        assertTrue(response.actions().isEmpty());
        assertEquals(1, response.rejectedActions().size());
        assertEquals("rejected", response.rejectedActions().getFirst().status());
    }

    @Test
    void rejectsAnInvalidActionWithoutDiscardingLaterValidActions() {
        var response = ActionPlanParser.parse("""
            {"reply":"Continuing with the safe action.","actions":[
              {"type":"behavior.goto","x":999999999,"y":64,"z":0},
              {"type":"noop","reason":"Safe action retained."}
            ]}
            """, "BotOne");

        assertEquals(1, response.rejectedActions().size());
        assertEquals(1, response.actions().size());
        assertEquals("noop", response.actions().getFirst().type());
    }

    @Test
    void enforcesSixActionLimit() {
        var response = ActionPlanParser.parse("""
            {"reply":"Queued safely.","actions":[
              {"type":"noop"},{"type":"noop"},{"type":"noop"},{"type":"noop"},
              {"type":"noop"},{"type":"noop"},{"type":"noop"}
            ]}
            """, "BotOne");

        assertEquals(6, response.actions().size());
        assertEquals(1, response.rejectedActions().size());
        assertEquals("action_limit", response.rejectedActions().getFirst().action());
    }

    @Test
    void rejectsMissingRequiredParametersWithoutThrowing() {
        var response = ActionPlanParser.parse("""
            {"reply":"No action.","actions":[
              {"type":"behavior.goto","parameters":{"x":"3.5","y":70}}
            ]}
            """, "BotOne");

        assertTrue(response.actions().isEmpty());
        assertEquals(1, response.rejectedActions().size());
        assertEquals("rejected", response.rejectedActions().getFirst().status());
    }
}
