package com.soulfiremc.plugin.elytra;

import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.event.EventBus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class ElytraPluginLifecycleTest {
    @Test
    void staysInStandbyWithoutCoreInsteadOfFailingHostStartup() {
        assertFalse(CoreAPI.isAvailable());

        var plugin = new ElytraPlugin();
        plugin.onEnable(null);
        plugin.onDisable();

        assertEquals(0, EventBus.getInstance().tickListenerCount());
    }
}
