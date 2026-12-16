package com.soulfiremc.plugin.aiagent.config;

import com.google.gson.JsonObject;
import com.soulfiremc.plugin.aiagent.service.AgentContextSnapshot;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory.ChatMessage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ZhipuRequestOptionsTest {
    @Test
    void usesLowLatencyDefaultsAndAllowsSingleTurnThinkingOverride() {
        var config = config("https://open.bigmodel.cn/api/paas/v4/chat/completions", true);
        var defaultPayload = payload(config, true, false);

        assertEquals(0.1D, defaultPayload.get("temperature").getAsDouble(), 0.0D);
        assertEquals(1_024, defaultPayload.get("max_tokens").getAsInt());
        assertEquals("disabled", defaultPayload.getAsJsonObject("thinking").get("type").getAsString());

        var thinkingPayload = payload(config, true, true);
        assertEquals("enabled", thinkingPayload.getAsJsonObject("thinking").get("type").getAsString());

        var fallbackPayload = payload(config, false, true);
        assertFalse(fallbackPayload.has("response_format"));
        assertFalse(fallbackPayload.has("thinking"));
    }

    @Test
    void omitsZhipuFieldsWhenSwitchIsOffOrHostIsNotBigmodel() {
        var disabledSwitchPayload = payload(config(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions", false), true, false);
        assertFalse(disabledSwitchPayload.has("thinking"));
        assertEquals(1_024, disabledSwitchPayload.get("max_tokens").getAsInt());

        var unrelatedHostPayload = payload(config(
            "https://bigmodel.cn.attacker.example/v1/chat/completions", true), true, false);
        assertFalse(unrelatedHostPayload.has("thinking"));
        assertFalse(unrelatedHostPayload.has("max_tokens"));

        var openAiPayload = payload(AgentConfig.defaults(), true, false);
        assertNull(openAiPayload.get("thinking"));
        assertNull(openAiPayload.get("max_tokens"));
    }

    @Test
    void recognizesOptionalFieldRejectionsForProtocolFallback() {
        assertTrue(OpenAiCompatibleClient.rejectsOptionalFields("unknown parameter: thinking"));
        assertTrue(OpenAiCompatibleClient.rejectsOptionalFields("response_format is unsupported"));
        assertFalse(OpenAiCompatibleClient.rejectsOptionalFields("invalid API key"));
    }

    private static JsonObject payload(AgentConfig config, boolean includeOptionalFields, boolean thinkForThisTurn) {
        return OpenAiCompatibleClient.buildPayload(
            config,
            new AgentContextSnapshot("BotOne", "world", false, "", false, "", false, "", List.of("sf-core")),
            List.of(new ChatMessage("user", "hello")),
            includeOptionalFields,
            thinkForThisTurn);
    }

    private static AgentConfig config(String endpoint, boolean zhipuThinkingDisabled) {
        var defaults = AgentConfig.defaults();
        return new AgentConfig(
            "zhipu", endpoint, "glm-4.7-flash", "", defaults.temperature(), defaults.timeoutSeconds(),
            defaults.chatTriggerEnabled(), defaults.senderWhitelist(), defaults.wakeWord(), defaults.cooldownSeconds(),
            zhipuThinkingDisabled);
    }
}
