package com.soulfiremc.plugin.aiagent.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ActionPlanParserTest {
    @Test
    void stripsMarkdownFenceAndParsesBoundedCoordinates() {
        var response = ActionPlanParser.parse("""
            ```json
            {"reply":"Moving now.","actions":[{"type":"behavior.goto","parameters":{"x":12.5,"y":70,"z":-4}}]}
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
}
