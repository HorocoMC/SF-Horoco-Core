package com.soulfiremc.sfcore.api.command;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.CoreRuntime;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

/** Concurrent command registry, bounded parser, and source-aware command dispatcher. */
public final class CommandManager {
    public static final String DEFAULT_PREFIX = "#";
    public static final int MAX_COMMAND_LENGTH = 512;

    private static final Logger LOGGER = LoggerFactory.getLogger(CommandManager.class);
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final CommandManager INSTANCE = new CommandManager();

    private final ConcurrentMap<String, ISubCommand> commands = new ConcurrentHashMap<>();
    private volatile String prefix = DEFAULT_PREFIX;

    private CommandManager() {
        restoreBuiltInCommands();
    }

    public static CommandManager getInstance() {
        return INSTANCE;
    }

    public String prefix() {
        return prefix;
    }

    public void setPrefix(String prefix) {
        Objects.requireNonNull(prefix, "prefix must not be null");
        if (prefix.isBlank() || containsWhitespace(prefix)) {
            throw new IllegalArgumentException("prefix must not be blank or contain whitespace");
        }
        this.prefix = prefix;
    }

    public void registerCommand(ISubCommand command) {
        Objects.requireNonNull(command, "command must not be null");
        var name = normalize(command.getName());
        if (name.isEmpty() || containsWhitespace(name)) {
            throw new IllegalArgumentException("command name must not be blank or contain whitespace");
        }
        commands.put(name, command);
        LOGGER.debug("Registered sf-core subcommand: {}{}", prefix, name);
    }

    public Optional<ISubCommand> unregisterCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.remove(normalize(name)));
    }

    public Optional<ISubCommand> getCommand(String name) {
        Objects.requireNonNull(name, "name must not be null");
        return Optional.ofNullable(commands.get(normalize(name)));
    }

    /** Returns an immutable snapshot, never the mutable backing registry. */
    public List<ISubCommand> allCommands() {
        return List.copyOf(commands.values());
    }

    /** Clears the registry during plugin shutdown. */
    public void clearCommands() {
        commands.clear();
    }

    /** Reinitializes the built-in command and default prefix during plugin startup. */
    public void restoreBuiltInCommands() {
        commands.clear();
        prefix = DEFAULT_PREFIX;
        registerCommand(new PingCommand());
    }

    public boolean isCommand(String rawMessage) {
        if (rawMessage == null || rawMessage.length() > MAX_COMMAND_LENGTH) {
            return false;
        }
        return rawMessage.strip().startsWith(prefix);
    }

    /** Convenience overload for messages originating in in-game chat. */
    public boolean handleInput(BotConnection bot, String rawMessage) {
        return handleInput(bot, rawMessage, CommandSource.IN_GAME_CHAT);
    }

    /**
     * Handles one command. Inputs over {@value #MAX_COMMAND_LENGTH} UTF-16 code units are ignored.
     * A recognized but unknown or unauthorized command still returns {@code true}.
     */
    public boolean handleInput(BotConnection bot, String rawMessage, CommandSource source) {
        Objects.requireNonNull(source, "source must not be null");
        if (!CoreRuntime.isEnabled() || bot == null) {
            return false;
        }
        if (bot.isDisconnecting()) {
            BotContextManager.getInstance().remove(bot);
            return false;
        }
        if (rawMessage == null || rawMessage.length() > MAX_COMMAND_LENGTH) {
            return false;
        }

        var parsed = parseInput(rawMessage);
        if (parsed.isEmpty()) {
            return false;
        }
        var invocation = parsed.orElseThrow();
        var command = commands.get(invocation.name());
        if (command == null) {
            LOGGER.debug("Unknown sf-core subcommand '{}' from bot {}", invocation.name(), bot.accountName());
            return true;
        }

        try {
            if (!command.canExecute(source)) {
                LOGGER.debug("Denied sf-core subcommand '{}' from source {}", invocation.name(), source);
                return true;
            }

            var context = BotContextManager.getInstance().getOrCreate(bot);
            context.enqueueTask(tickContext -> {
                if (!CoreRuntime.isEnabled() || tickContext.isClosed()
                    || commands.get(invocation.name()) != command) {
                    return;
                }
                try {
                    switch (command) {
                        case TypedSubCommand typed -> typed.execute(tickContext, invocation);
                        case ISubCommand legacy -> legacy.execute(tickContext, invocation.rawArguments());
                    }
                } catch (Throwable failure) {
                    if (failure instanceof VirtualMachineError fatal) {
                        throw fatal;
                    }
                    if (failure instanceof ThreadDeath fatal) {
                        throw fatal;
                    }
                    LOGGER.error("sf-core subcommand '{}{}' failed for bot {} from {}",
                        invocation.prefix(), invocation.name(), tickContext.getBotName(), source, failure);
                }
            });
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            if (failure instanceof ThreadDeath fatal) {
                throw fatal;
            }
            LOGGER.error("sf-core subcommand '{}{}' failed for bot {} from {}",
                invocation.prefix(), invocation.name(), bot.accountName(), source, failure);
        }
        return true;
    }

    /** Package-visible parser for tests and integrations that need lexical validation only. */
    Optional<CommandInvocation> parseInput(String rawMessage) {
        if (rawMessage == null || rawMessage.length() > MAX_COMMAND_LENGTH) {
            return Optional.empty();
        }
        var currentPrefix = prefix;
        var input = rawMessage.strip();
        if (input.isEmpty() || !input.startsWith(currentPrefix)) {
            return Optional.empty();
        }

        var body = input.substring(currentPrefix.length()).strip();
        if (body.isEmpty()) {
            return Optional.empty();
        }

        var tokens = WHITESPACE.split(body);
        var arguments = new ArrayList<CommandArgument>(Math.max(0, tokens.length - 1));
        for (var index = 1; index < tokens.length; index++) {
            arguments.add(CommandArgument.parse(tokens[index]));
        }
        return Optional.of(new CommandInvocation(currentPrefix, normalize(tokens[0]), arguments));
    }

    private static String normalize(String name) {
        return name == null ? "" : name.strip().toLowerCase(Locale.ROOT);
    }

    private static boolean containsWhitespace(String value) {
        for (var index = 0; index < value.length(); index++) {
            if (Character.isWhitespace(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    /** Built-in connectivity check; its chat access is explicitly authorized. */
    public static final class PingCommand implements ISubCommand {
        @Override
        public String getName() {
            return "ping";
        }

        @Override
        public String getDescription() {
            return "Test command: replies with Pong! to verify sf-core is active.";
        }

        @Override
        public boolean canExecute(CommandSource source) {
            return source != null;
        }

        @Override
        public void execute(BotContext context, String[] args) {
            Objects.requireNonNull(context, "context must not be null");
            context.connection().sendChatMessage("Pong! sf-core is active.");
        }
    }
}
