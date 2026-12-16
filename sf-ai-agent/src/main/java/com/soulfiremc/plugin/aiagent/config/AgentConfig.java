package com.soulfiremc.plugin.aiagent.config;

import com.soulfiremc.plugin.aiagent.api.AiAgentConfigSnapshot;

import java.util.List;

/** Immutable internal configuration; the real API key never leaves the config package's safe view. */
record AgentConfig(
    String provider,
    String endpoint,
    String model,
    String apiKey,
    double temperature,
    int timeoutSeconds,
    boolean chatTriggerEnabled,
    List<String> senderWhitelist,
    String wakeWord,
    int cooldownSeconds,
    boolean zhipuThinkingDisabled
) {
    AgentConfig {
        senderWhitelist = List.copyOf(senderWhitelist);
    }

    static AgentConfig defaults() {
        return new AgentConfig(
            "openai",
            "https://api.openai.com/v1/chat/completions",
            "gpt-4o-mini",
            "",
            0.1D,
            45,
            false,
            List.of(),
            "@ai",
            30,
            true
        );
    }

    AiAgentConfigSnapshot maskedSnapshot() {
        return new AiAgentConfigSnapshot(
            provider,
            endpoint,
            model,
            maskApiKey(apiKey),
            temperature,
            timeoutSeconds,
            chatTriggerEnabled,
            senderWhitelist,
            wakeWord,
            cooldownSeconds,
            zhipuThinkingDisabled
        );
    }

    static String maskApiKey(String value) {
        if (value == null || value.isEmpty()) {
            return "<not set>";
        }
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "*".repeat(value.length() - 8) + value.substring(value.length() - 4);
    }

    @Override
    public String toString() {
        return "AgentConfig[provider=" + provider + ", endpoint=" + endpoint + ", model=" + model
            + ", apiKey=" + maskApiKey(apiKey) + ", temperature=" + temperature
            + ", timeoutSeconds=" + timeoutSeconds + ", chatTriggerEnabled=" + chatTriggerEnabled
            + ", senderWhitelist=" + senderWhitelist + ", wakeWord=" + wakeWord
            + ", cooldownSeconds=" + cooldownSeconds + ", zhipuThinkingDisabled=" + zhipuThinkingDisabled + "]";
    }
}
