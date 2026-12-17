package com.soulfiremc.sfcore;

import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorePluginLifecycleTest {
    @BeforeEach
    void resetCoreRuntime() {
        CoreRuntime.disable();
    }

    @AfterEach
    void stopCoreRuntime() {
        CoreRuntime.disable();
        // Keep the singleton command registry in the baseline state expected by other unit tests.
        CommandManager.getInstance().restoreBuiltInCommands();
    }

    @Test
    void initializesCoreApiDuringLoadBeforeDependentEnableHooks() {
        var plugin = new CorePlugin();
        plugin.onLoad(null);

        assertTrue(CoreAPI.isAvailable());
        assertTrue(CoreAPI.isInitialized());
        assertTrue(CoreAPI.isEnabled());
        assertTrue(CoreAPI.commandManager().getCommand("ping").isPresent());

        ISubCommand dependentCommand = new TestCommand();
        CoreAPI.registerCommand(dependentCommand);

        // SoulFire may invoke CorePlugin.onEnable after a dependent plugin already registered.
        plugin.onEnable(null);
        assertSame(dependentCommand,
            CoreAPI.commandManager().getCommand(dependentCommand.getName()).orElseThrow());
    }

    private static final class TestCommand implements ISubCommand {
        @Override
        public String getName() {
            return "lifecycle-test";
        }

        @Override
        public String getDescription() {
            return "Tests registration before the core onEnable hook.";
        }

        @Override
        public void execute(BotContext context, String[] args) {
        }
    }
}
