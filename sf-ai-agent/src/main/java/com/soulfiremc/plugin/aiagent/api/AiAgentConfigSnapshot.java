package com.soulfiremc.plugin.aiagent.api;

import java.util.List;
import java.util.Objects;

/** Immutable, safe-to-log configuration view; timeoutSeconds reports the fixed 15-second response deadline. */
public record AiAgentConfigSnapshot(
    String provider,
    String endpoint,
    String model,
    String maskedApiKey,
    double temperature,
    int timeoutSeconds,
    boolean chatTriggerEnabled,
    List<String> senderWhitelist,
    String wakeWord,
    int cooldownSeconds,
    boolean zhipuThinkingDisabled
) {
    public AiAgentConfigSnapshot {
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(endpoint, "endpoint must not be null");
        Objects.requireNonNull(model, "model must not be null");
        Objects.requireNonNull(maskedApiKey, "maskedApiKey must not be null");
        senderWhitelist = List.copyOf(Objects.requireNonNull(senderWhitelist, "senderWhitelist must not be null"));
        Objects.requireNonNull(wakeWord, "wakeWord must not be null");
    }
}
