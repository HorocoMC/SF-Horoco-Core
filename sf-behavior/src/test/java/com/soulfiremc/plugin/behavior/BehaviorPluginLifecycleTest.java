package com.soulfiremc.plugin.behavior;

import com.soulfiremc.plugin.behavior.state.BehaviorState;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.event.EventBus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class BehaviorPluginLifecycleTest {
    @Test
    void staysInStandbyWithoutCoreInsteadOfFailingHostStartup() {
        assertFalse(CoreAPI.isAvailable());

        var plugin = new BehaviorPlugin();
        plugin.onEnable(null);
        plugin.onDisable();

        assertEquals(0, EventBus.getInstance().tickListenerCount());
    }

    @Test
    void modeChangeDuringPendingBridgeSuppressesClearingAndNavigationForThatTick() {
        var state = new BehaviorState();
        state.setBridgeEnabled(true);
        var engineering = state.engineeringState();
        assertTrue(engineering.beginBridgePlacement(10, 63, -4, 2, 5, 18L));

        state.startGoto(20.0D, 64.0D, -4.0D);
        assertTrue(engineering.bridgePlacementPending());
        assertTrue(BehaviorPlugin.consumeBridgeCancellationRequest(state));
        assertFalse(BehaviorPlugin.consumeBridgeCancellationRequest(state));

        // The production gate short-circuits before ObstacleClearer.tick and before the mode switch.
        assertFalse(BehaviorPlugin.shouldRunMovementControllers(true, null, state, null));
    }
}
