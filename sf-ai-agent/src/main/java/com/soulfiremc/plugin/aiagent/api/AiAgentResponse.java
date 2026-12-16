package com.soulfiremc.plugin.aiagent.api;

import java.util.List;
import java.util.Objects;

/** Parsed assistant reply, provider reasoning, and validation/dispatch results. */
public record AiAgentResponse(String reply, List<AiAgentActionResult> actions, String reasoningContent) {
    public AiAgentResponse(String reply, List<AiAgentActionResult> actions) {
        this(reply, actions, "");
    }

    public AiAgentResponse {
        Objects.requireNonNull(reply, "reply must not be null");
        actions = List.copyOf(Objects.requireNonNull(actions, "actions must not be null"));
        reasoningContent = Objects.requireNonNullElse(reasoningContent, "");
    }
}
