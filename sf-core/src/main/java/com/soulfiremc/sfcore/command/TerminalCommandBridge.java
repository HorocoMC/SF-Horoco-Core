package com.soulfiremc.sfcore.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.soulfiremc.server.api.event.lifecycle.CommandManagerInitEvent;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.server.command.CommandSourceStack;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static com.soulfiremc.server.command.brigadier.BrigadierHelper.argument;
import static com.soulfiremc.server.command.brigadier.BrigadierHelper.literal;

/** Exposes registered sf-core subcommands through SoulFire's native Brigadier console. */
public final class TerminalCommandBridge {
    private static final Logger LOGGER = LoggerFactory.getLogger(TerminalCommandBridge.class);
    private static final String ROOT_COMMAND = "sf";

    private TerminalCommandBridge() {
    }

    /** Called from SoulFire 2.11.1's command-manager initialization event. */
    public static void register(CommandManagerInitEvent event) {
        if (event == null || event.commandManager() == null) {
            return;
        }
        var dispatcher = event.commandManager().dispatcher();
        if (dispatcher.getRoot().getChild(ROOT_COMMAND) != null) {
            LOGGER.warn("Not registering '{}' terminal bridge because another command already owns that name", ROOT_COMMAND);
            return;
        }

        dispatcher.register(literal(ROOT_COMMAND)
            .executes(context -> listCommands(context.getSource()))
            .then(argument("subcommand", StringArgumentType.string())
                .suggests(TerminalCommandBridge::suggestCommands)
                .executes(context -> execute(context, ""))
                .then(argument("arguments", StringArgumentType.greedyString())
                    .executes(context -> execute(context,
                        StringArgumentType.getString(context, "arguments"))))));
        LOGGER.info("Registered '{}' terminal bridge for sf-core plugin commands", ROOT_COMMAND);
    }

    private static int listCommands(CommandSourceStack source) {
        var commands = sortedCommands();
        if (commands.isEmpty()) {
            source.source().sendInfo("No sf-core plugin commands are currently registered.");
            return Command.SINGLE_SUCCESS;
        }

        source.source().sendInfo("Registered sf-core commands:");
        for (var command : commands) {
            var availability = isAllowedFromConsole(command) ? "" : " (not available from the client console)";
            source.source().sendInfo(" - {}: {}{}", normalizedName(command), command.getDescription(), availability);
        }
        return Command.SINGLE_SUCCESS;
    }

    private static CompletableFuture<Suggestions> suggestCommands(
        CommandContext<CommandSourceStack> ignored,
        SuggestionsBuilder builder
    ) {
        for (var command : sortedCommands()) {
            if (isAllowedFromConsole(command)) {
                builder.suggest(StringArgumentType.escapeIfRequired(normalizedName(command)));
            }
        }
        return builder.buildFuture();
    }

    private static int execute(CommandContext<CommandSourceStack> context, String arguments) {
        var source = context.getSource();
        var commandName = StringArgumentType.getString(context, "subcommand");
        var commandManager = CommandManager.getInstance();
        var command = commandManager.getCommand(commandName).orElse(null);
        if (command == null) {
            source.source().sendWarn("Unknown sf-core command '{}'. Use 'sf' to list registered commands.", commandName);
            return 0;
        }
        if (!isAllowedFromConsole(command)) {
            source.source().sendWarn("sf-core command '{}' is not authorized for the client console.", normalizedName(command));
            return 0;
        }

        var bots = visibleOnlineBots(source);
        if (bots.isEmpty()) {
            source.source().sendWarn("No online Bots are visible in the current instance or Bot scope.");
            return 0;
        }

        var invocationBots = command.executeOnceForClientConsole() ? List.of(bots.getFirst()) : bots;
        var rawInput = commandManager.prefix() + commandName + (arguments.isBlank() ? "" : " " + arguments);
        if (rawInput.length() > CommandManager.MAX_COMMAND_LENGTH) {
            source.source().sendWarn("sf-core command exceeds the {} character limit.", CommandManager.MAX_COMMAND_LENGTH);
            return 0;
        }

        var allAccepted = true;
        for (var bot : invocationBots) {
            Consumer<String> output = message -> source.source().sendInfo("[{}] {}", bot.accountName(), message);
            allAccepted &= commandManager.handleInput(bot, rawInput, CommandSource.CLIENT_CONSOLE, output);
        }
        return allAccepted ? Command.SINGLE_SUCCESS : 0;
    }

    /**
     * Enumerates only connected Bots from instances visible to this command source. The native
     * {@code bot} selector adds a bot-id restriction to the same stack, which this API preserves.
     */
    private static List<BotConnection> visibleOnlineBots(CommandSourceStack source) {
        // Same semantics as the former stream pipeline: encounter order preserved,
        // first-seen dedup via LinkedHashSet (Stream.distinct()), stable sort via
        // List.sort (TimSort), and an unmodifiable result via List.copyOf (Stream.toList()).
        var seen = new LinkedHashSet<BotConnection>();
        for (var instance : source.getVisibleInstances()) {
            for (var bot : source.getInstanceVisibleBots(instance)) {
                if (!bot.isDisconnecting()) {
                    seen.add(bot);
                }
            }
        }
        var result = new ArrayList<>(seen);
        result.sort(Comparator.comparing(BotConnection::accountName, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(bot -> bot.accountProfileId().toString()));
        return List.copyOf(result);
    }

    private static List<ISubCommand> sortedCommands() {
        // Same semantics as the former stream pipeline: iteration order of allCommands()
        // preserved, stable sort with the identical comparator via List.sort (TimSort),
        // and an unmodifiable result via List.copyOf (Stream.toList()).
        var result = new ArrayList<ISubCommand>();
        for (var command : CommandManager.getInstance().allCommands()) {
            result.add(command);
        }
        result.sort(Comparator.comparing(TerminalCommandBridge::normalizedName));
        return List.copyOf(result);
    }

    private static boolean isAllowedFromConsole(ISubCommand command) {
        return command.canExecute(CommandSource.CLIENT_CONSOLE);
    }

    private static String normalizedName(ISubCommand command) {
        return command.getName().strip().toLowerCase(Locale.ROOT);
    }
}
