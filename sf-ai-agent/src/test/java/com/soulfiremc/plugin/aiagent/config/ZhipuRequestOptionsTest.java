package com.soulfiremc.plugin.aiagent.config;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

final class ZhipuRequestOptionsTest {
    @Test
    void sendsDisabledThinkingForBigmodelHostAndSubdomainsByDefault() {
        var exactHostPayload = new JsonObject();
        AiAgentService.addZhipuThinkingOption(exactHostPayload, config(
            "https://bigmodel.cn/v4/chat/completions", true));

        assertEquals("disabled", exactHostPayload.getAsJsonObject("thinking").get("type").getAsString());

        var subdomainPayload = new JsonObject();
        AiAgentService.addZhipuThinkingOption(subdomainPayload, config(
            "https://OPEN.BIGMODEL.CN/api/paas/v4/chat/completions", true));

        assertEquals("disabled", subdomainPayload.getAsJsonObject("thinking").get("type").getAsString());
    }

    @Test
    void omitsDisabledThinkingWhenSwitchIsOffOrHostIsNotBigmodel() {
        var disabledSwitchPayload = new JsonObject();
        AiAgentService.addZhipuThinkingOption(disabledSwitchPayload, config(
            "https://open.bigmodel.cn/api/paas/v4/chat/completions", false));
        assertFalse(disabledSwitchPayload.has("thinking"));

        var unrelatedHostPayload = new JsonObject();
        AiAgentService.addZhipuThinkingOption(unrelatedHostPayload, config(
            "https://bigmodel.cn.attacker.example/v1/chat/completions", true));
        assertFalse(unrelatedHostPayload.has("thinking"));

        var openAiPayload = new JsonObject();
        AiAgentService.addZhipuThinkingOption(openAiPayload, AgentConfig.defaults());
        assertNull(openAiPayload.get("thinking"));
    }

    private static AgentConfig config(String endpoint, boolean zhipuThinkingDisabled) {
        var defaults = AgentConfig.defaults();
        return new AgentConfig(
            "zhipu", endpoint, "glm-4.7-flash", "", defaults.temperature(), defaults.timeoutSeconds(),
            defaults.chatTriggerEnabled(), defaults.senderWhitelist(), defaults.wakeWord(), defaults.cooldownSeconds(),
            zhipuThinkingDisabled);
    }
}
