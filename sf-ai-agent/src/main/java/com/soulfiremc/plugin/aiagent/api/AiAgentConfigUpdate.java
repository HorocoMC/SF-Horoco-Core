package com.soulfiremc.plugin.aiagent.api;

import java.util.List;

/** Optional-field patch for an AI-agent configuration update. Null fields retain their current values. */
public final class AiAgentConfigUpdate {
    private final String provider;
    private final String endpoint;
    private final String model;
    private final String apiKey;
    private final Double temperature;
    private final Integer timeoutSeconds;
    private final Boolean chatTriggerEnabled;
    private final List<String> senderWhitelist;
    private final String wakeWord;
    private final Integer cooldownSeconds;
    private final Boolean zhipuThinkingDisabled;

    private AiAgentConfigUpdate(Builder builder) {
        provider = builder.provider;
        endpoint = builder.endpoint;
        model = builder.model;
        apiKey = builder.apiKey;
        temperature = builder.temperature;
        timeoutSeconds = builder.timeoutSeconds;
        chatTriggerEnabled = builder.chatTriggerEnabled;
        senderWhitelist = builder.senderWhitelist == null ? null : List.copyOf(builder.senderWhitelist);
        wakeWord = builder.wakeWord;
        cooldownSeconds = builder.cooldownSeconds;
        zhipuThinkingDisabled = builder.zhipuThinkingDisabled;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String provider() {
        return provider;
    }

    public String endpoint() {
        return endpoint;
    }

    public String model() {
        return model;
    }

    /** The unmasked value is only present in an update explicitly created by its caller. */
    public String apiKey() {
        return apiKey;
    }

    public Double temperature() {
        return temperature;
    }

    /** Compatibility setting; the response deadline is fixed at 15 seconds. */
    public Integer timeoutSeconds() {
        return timeoutSeconds;
    }

    public Boolean chatTriggerEnabled() {
        return chatTriggerEnabled;
    }

    public List<String> senderWhitelist() {
        return senderWhitelist;
    }

    public String wakeWord() {
        return wakeWord;
    }

    public Integer cooldownSeconds() {
        return cooldownSeconds;
    }

    /** Whether to send Zhipu's explicit disabled-thinking mode on bigmodel.cn endpoints. */
    public Boolean zhipuThinkingDisabled() {
        return zhipuThinkingDisabled;
    }

    @Override
    public String toString() {
        return "AiAgentConfigUpdate[provider=" + provider + ", endpoint=" + endpoint + ", model=" + model
            + ", apiKey=" + (apiKey == null ? "<unchanged>" : mask(apiKey))
            + ", temperature=" + temperature + ", timeoutSeconds=" + timeoutSeconds
            + ", chatTriggerEnabled=" + chatTriggerEnabled + ", senderWhitelist=" + senderWhitelist
            + ", wakeWord=" + wakeWord + ", cooldownSeconds=" + cooldownSeconds
            + ", zhipuThinkingDisabled=" + zhipuThinkingDisabled + "]";
    }

    private static String mask(String value) {
        if (value.isEmpty()) {
            return "<empty>";
        }
        if (value.length() <= 8) {
            return "****";
        }
        return value.substring(0, 4) + "*".repeat(value.length() - 8) + value.substring(value.length() - 4);
    }

    public static final class Builder {
        private String provider;
        private String endpoint;
        private String model;
        private String apiKey;
        private Double temperature;
        private Integer timeoutSeconds;
        private Boolean chatTriggerEnabled;
        private List<String> senderWhitelist;
        private String wakeWord;
        private Integer cooldownSeconds;
        private Boolean zhipuThinkingDisabled;

        private Builder() {
        }

        public Builder provider(String value) {
            provider = value;
            return this;
        }

        public Builder endpoint(String value) {
            endpoint = value;
            return this;
        }

        public Builder model(String value) {
            model = value;
            return this;
        }

        /** Pass an empty string to remove the configured key. */
        public Builder apiKey(String value) {
            apiKey = value;
            return this;
        }

        public Builder temperature(double value) {
            temperature = value;
            return this;
        }

        /** Compatibility option; only the fixed response timeout of 15 seconds is accepted. */
        public Builder timeoutSeconds(int value) {
            timeoutSeconds = value;
            return this;
        }

        public Builder chatTriggerEnabled(boolean value) {
            chatTriggerEnabled = value;
            return this;
        }

        public Builder senderWhitelist(List<String> value) {
            senderWhitelist = value;
            return this;
        }

        public Builder wakeWord(String value) {
            wakeWord = value;
            return this;
        }

        public Builder cooldownSeconds(int value) {
            cooldownSeconds = value;
            return this;
        }

        /** When true, sends {@code thinking: {type: disabled}} for bigmodel.cn endpoints. */
        public Builder zhipuThinkingDisabled(boolean value) {
            zhipuThinkingDisabled = value;
            return this;
        }

        public AiAgentConfigUpdate build() {
            return new AiAgentConfigUpdate(this);
        }
    }
}
