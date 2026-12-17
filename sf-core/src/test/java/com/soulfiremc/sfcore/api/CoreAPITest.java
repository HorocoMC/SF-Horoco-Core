package com.soulfiremc.sfcore.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CoreAPITest {
    @Test
    void facadeFailsClearlyBeforeCoreLoad() {
        assertFalse(CoreAPI.isAvailable());
        assertFalse(CoreAPI.isInitialized());
        assertFalse(CoreAPI.isEnabled());
        assertThrows(IllegalStateException.class, () -> CoreAPI.commandManager());
        assertThrows(IllegalStateException.class, () -> CoreAPI.registerTickListener(context -> { }));
    }
}
