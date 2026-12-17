package com.soulfiremc.plugin.behavior;

import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.event.EventBus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

final class BehaviorPluginLifecycleTest {
    @Test
    void staysInStandbyWithoutCoreInsteadOfFailingHostStartup() {
        assertFalse(CoreAPI.isAvailable());

        var plugin = new BehaviorPlugin();
        plugin.onEnable(null);
        plugin.onDisable();

        assertEquals(0, EventBus.getInstance().tickListenerCount());
    }
}
