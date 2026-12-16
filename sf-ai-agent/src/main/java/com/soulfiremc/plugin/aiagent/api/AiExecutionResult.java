package com.soulfiremc.plugin.aiagent.api;

import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Immutable result/history item exposed to the SoulFireClient control plane. */
public record AiExecutionResult(
    Instant timestamp,
    String source,
    @Nullable String botName,
    String prompt,
    String reply,
    String reasoningContent,
    List<AiAgentActionResult> actions,
    String error
) {
    public AiExecutionResult {
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(source, "source must not be null");
        Objects.requireNonNull(prompt, "prompt must not be null");
        reply = Objects.requireNonNullElse(reply, "");
        reasoningContent = Objects.requireNonNullElse(reasoningContent, "");
        actions = List.copyOf(Objects.requireNonNull(actions, "actions must not be null"));
        error = Objects.requireNonNullElse(error, "");
    }

    public boolean successful() {
        return error.isEmpty();
    }
}
