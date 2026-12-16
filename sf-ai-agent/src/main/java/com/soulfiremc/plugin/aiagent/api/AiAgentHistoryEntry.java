package com.soulfiremc.plugin.aiagent.api;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** One in-memory item in the bounded 30-entry agent history. */
public record AiAgentHistoryEntry(
    Instant timestamp,
    String botName,
    String prompt,
    String reply,
    List<AiAgentActionResult> actions,
    String error
) {
    public AiAgentHistoryEntry {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(botName, "botName must not be null");
        Objects.requireNonNull(prompt, "prompt must not be null");
        reply = Objects.requireNonNullElse(reply, "");
        actions = List.copyOf(Objects.requireNonNull(actions, "actions must not be null"));
        error = Objects.requireNonNullElse(error, "");
    }
}
