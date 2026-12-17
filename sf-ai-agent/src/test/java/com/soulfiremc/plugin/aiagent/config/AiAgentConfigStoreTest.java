package com.soulfiremc.plugin.aiagent.config;

import com.soulfiremc.plugin.aiagent.api.AiAgentConfigUpdate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class AiAgentConfigStoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void zhipuPresetUsesExpectedEndpointModelAndThinkingDefault() throws Exception {
        var store = new AiAgentConfigStore(temporaryDirectory.resolve("config/sf-ai-agent.json"));

        var snapshot = store.applyPreset("zhipu");

        assertEquals("zhipu", snapshot.provider());
        assertEquals("https://open.bigmodel.cn/api/paas/v4/chat/completions", snapshot.endpoint());
        assertEquals("glm-4.7-flash", snapshot.model());
        assertEquals(0.1D, snapshot.temperature(), 0.0D);
        assertTrue(snapshot.zhipuThinkingDisabled());
    }

    @Test
    void keepsResponseTimeoutFixedWhenReadingLegacyConfigAndRejectsOverrides() throws Exception {
        var configPath = temporaryDirectory.resolve("legacy/sf-ai-agent.json");
        Files.createDirectories(configPath.getParent());
        Files.writeString(configPath, "{\"timeoutSeconds\":45}");
        var store = new AiAgentConfigStore(configPath);

        assertEquals(15, store.snapshot().timeoutSeconds());
        assertThrows(IllegalArgumentException.class,
            () -> store.update(AiAgentConfigUpdate.builder().timeoutSeconds(30).build()));
        assertEquals(15, store.update(AiAgentConfigUpdate.builder().timeoutSeconds(15).build()).timeoutSeconds());
    }

    @Test
    void createsDefaultsAndPersistsUpdatesWithMaskedSnapshots() throws Exception {
        var configPath = temporaryDirectory.resolve("config/sf-ai-agent.json");
        var store = new AiAgentConfigStore(configPath);

        assertEquals("openai", store.snapshot().provider());
        assertEquals(15, store.snapshot().timeoutSeconds());
        assertFalse(store.snapshot().chatTriggerEnabled());
        assertTrue(store.snapshot().zhipuThinkingDisabled());
        assertTrue(store.snapshot().senderWhitelist().isEmpty());
        assertTrue(Files.exists(configPath));

        var snapshot = store.update(AiAgentConfigUpdate.builder()
            .apiKey("1234567890abcdef")
            .chatTriggerEnabled(true)
            .senderWhitelist(java.util.List.of("Operator"))
            .zhipuThinkingDisabled(false)
            .build());

        assertEquals("1234********cdef", snapshot.maskedApiKey());
        assertTrue(snapshot.chatTriggerEnabled());
        assertFalse(snapshot.zhipuThinkingDisabled());
        assertEquals("Operator", snapshot.senderWhitelist().getFirst());
        assertTrue(Files.readString(configPath).contains("1234567890abcdef"));
        assertFalse(snapshot.toString().contains("1234567890abcdef"));

        var reloaded = new AiAgentConfigStore(configPath);
        assertEquals(snapshot.maskedApiKey(), reloaded.snapshot().maskedApiKey());
        assertTrue(reloaded.snapshot().chatTriggerEnabled());
        assertFalse(reloaded.snapshot().zhipuThinkingDisabled());
    }
}
