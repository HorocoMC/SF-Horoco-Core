package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.sfcore.api.context.BotContext;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link CommandManager} 注册表与解析逻辑单元测试。
 *
 * <p>说明：完整的 {@code handleInput(bot, msg)} 分发路径需要真实的
 * {@code BotConnection}（依赖 Minecraft 运行时），无法在纯单元测试中构造；
 * 这里覆盖不依赖 Minecraft 的部分：前缀判定、注册/注销/查询与 null 防御。
 * 端到端验证请在真实 SoulFire 中发送 {@code #ping}。</p>
 */
class CommandManagerTest {
    /** 测试用假子命令，仅用于验证注册表的添加与移除。 */
    private static final class FakeCommand implements ISubCommand {
        private final String name;
        FakeCommand(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getDescription() {
            return "fake command for tests";
        }

        @Override
        public void execute(BotContext ctx, String[] args) {
            // 注册表测试不需要执行行为。
        }
    }

    @Test
    void builtInPingIsRegistered() {
        var manager = CommandManager.getInstance();
        assertTrue(manager.getCommand("ping").isPresent());
        assertTrue(manager.getCommand("PING").isPresent(), "command lookup must be case-insensitive");
    }

    @Test
    void registerAndUnregister() {
        var manager = CommandManager.getInstance();
        var fake = new FakeCommand("unittest-cmd");
        manager.registerCommand(fake);
        try {
            assertTrue(manager.getCommand("unittest-cmd").isPresent());
            assertTrue(manager.getCommand("UNITTEST-CMD").isPresent());
        } finally {
            manager.unregisterCommand("unittest-cmd");
        }
        assertFalse(manager.getCommand("unittest-cmd").isPresent());
    }

    @Test
    void commandSnapshotCannotMutateInternalRegistry() {
        var manager = CommandManager.getInstance();
        var snapshot = manager.allCommands();
        assertThrows(UnsupportedOperationException.class, snapshot::clear);
        assertTrue(manager.getCommand("ping").isPresent());
    }

    @Test
    void registerRejectsWhitespaceInCommandName() {
        var manager = CommandManager.getInstance();
        assertThrows(IllegalArgumentException.class,
            () -> manager.registerCommand(new FakeCommand("invalid command")));
    }

    @Test
    void parseSplitsCommandNameAndArguments() {
        var manager = CommandManager.getInstance();
        var parsed = manager.parseInput("#FoLlOw Steve  64");
        assertTrue(parsed.isPresent());
        assertEquals("follow", parsed.orElseThrow().name());
        assertArrayEquals(new String[]{"Steve", "64"}, parsed.orElseThrow().rawArguments());
    }

    @Test
    void typedArgumentsSupportPatternMatchingAndNamedOptions() {
        var option = CommandArgument.parse("--radius=8");
        var matched = switch (option) {
            case CommandArgument.Option parsed -> parsed.name() + "=" + parsed.value().orElseThrow();
            case CommandArgument.Positional positional -> positional.value();
        };
        assertEquals("radius=8", matched);

        var manager = CommandManager.getInstance();
        var invocation = manager.parseInput("#follow Steve --radius=8").orElseThrow();
        assertEquals("follow", invocation.name());
        assertEquals(List.of("Steve"), invocation.positionalArguments());
        assertEquals("8", invocation.option("radius").orElseThrow().value().orElseThrow());
        assertArrayEquals(new String[]{"Steve", "--radius=8"}, invocation.rawArguments());
    }

    @Test
    void malformedNamelessOptionRemainsPositionalAndInvocationIsDefensive() {
        var malformed = CommandArgument.parse("--=value");
        assertEquals(new CommandArgument.Positional("--=value"), malformed);

        var invocation = CommandManager.getInstance()
            .parseInput("#follow Steve --radius=8").orElseThrow();
        var rawCopy = invocation.rawArguments();
        rawCopy[0] = "mutated";
        assertArrayEquals(new String[]{"Steve", "--radius=8"}, invocation.rawArguments());
    }

    @Test
    void parseRejectsNonCommandsAndPrefixOnlyInput() {
        var manager = CommandManager.getInstance();
        assertFalse(manager.parseInput("hello").isPresent());
        assertFalse(manager.parseInput("#  ").isPresent());
        assertFalse(manager.parseInput("   ").isPresent());
        assertFalse(manager.parseInput(null).isPresent());
    }

    @Test
    void parserTrimsInputAndHandlesRepeatedUnicodeWhitespaceCaseInsensitively() {
        var invocation = CommandManager.getInstance()
            .parseInput("  \t#PiNg\u2003Steve   64  \n").orElseThrow();
        assertEquals("ping", invocation.name());
        assertArrayEquals(new String[]{"Steve", "64"}, invocation.rawArguments());
    }

    @Test
    void parserRejectsCommandsLongerThanTheConfiguredLimit() {
        var manager = CommandManager.getInstance();
        assertEquals(CommandManager.MAX_COMMAND_LENGTH, "#".length() + "x".repeat(511).length());
        assertTrue(manager.parseInput("#" + "x".repeat(511)).isPresent());
        assertFalse(manager.parseInput("#" + "x".repeat(512)).isPresent());
        assertFalse(manager.isCommand("#" + "x".repeat(512)));
    }

    @Test
    void defaultCommandAuthorizationRejectsInGameChat() {
        var command = new FakeCommand("secure");
        assertFalse(command.canExecute(CommandSource.IN_GAME_CHAT));
        assertTrue(command.canExecute(CommandSource.CLIENT_CONSOLE));
        assertTrue(command.canExecute(CommandSource.SYSTEM_INTERNAL));
        assertFalse(command.canExecute(null));
        assertFalse(command.executeOnceForClientConsole(), "commands fan out to each selected Bot by default");
        assertTrue(new CommandManager.PingCommand().canExecute(CommandSource.IN_GAME_CHAT));
    }

    @Test
    void isCommandChecksPrefix() {
        var manager = CommandManager.getInstance();
        assertTrue(manager.isCommand("#ping"));
        assertTrue(manager.isCommand("  #ping  "));
        assertTrue(manager.isCommand("#"));
        assertFalse(manager.isCommand("ping"));
        assertFalse(manager.isCommand(""));
        assertFalse(manager.isCommand(null));
    }

    @Test
    void handleInputIsNullSafe() {
        var manager = CommandManager.getInstance();
        // bot 为 null 时直接返回 false，绝不抛 NPE。
        assertFalse(manager.handleInput(null, "#ping"));
        assertFalse(manager.handleInput(null, null));
        assertFalse(manager.handleInput(null, "hello"));
    }

    @Test
    void handleInputIgnoresNonCommands() {
        var manager = CommandManager.getInstance();
        // 非命令消息返回 false（bot 为 null 也先走防御分支）。
        assertFalse(manager.handleInput(null, "just a chat message"));
        assertFalse(manager.handleInput(null, ""));
    }

    @Test
    void prefixIsConfigurable() {
        var manager = CommandManager.getInstance();
        var original = manager.prefix();
        try {
            manager.setPrefix("!");
            assertEquals("!", manager.prefix());
            assertTrue(manager.isCommand("!ping"));
            assertFalse(manager.isCommand("#ping"));
        } finally {
            manager.setPrefix(original);
        }
    }
}
