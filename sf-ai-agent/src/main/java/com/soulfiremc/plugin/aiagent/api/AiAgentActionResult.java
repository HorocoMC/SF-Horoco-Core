package com.soulfiremc.plugin.aiagent.api;

import java.util.Objects;

/** Outcome of validating or safely queueing one model-proposed action. */
public record AiAgentActionResult(String action, String status, String detail) {
    public AiAgentActionResult {
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(status, "status must not be null");
        detail = Objects.requireNonNullElse(detail, "");
    }
}
