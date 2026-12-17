package com.soulfiremc.plugin.aiagent;

import com.soulfiremc.plugin.aiagent.api.AiAgentAPI;
import com.soulfiremc.sfcore.api.CoreAPI;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class AiAgentPluginLifecycleTest {
    @Test
    void staysInStandbyWithoutCoreInsteadOfFailingHostStartup() {
        assertFalse(CoreAPI.isAvailable());

        var plugin = new AiAgentPlugin();
        plugin.onEnable(null);
        plugin.onDisable();

        assertThrows(IllegalStateException.class, AiAgentAPI::configSnapshot);
    }
}
