package com.soulfiremc.plugin.aiagent.command;

import com.soulfiremc.plugin.aiagent.config.AiAgentService;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.List;
import java.util.Objects;

/** #ai request and per-Bot conversation reset command. */
public final class AiCommand implements TypedSubCommand {
    private final AiAgentService service;

    public AiCommand(AiAgentService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @Override
    public String getName() {
        return "ai";
    }

    @Override
    public String getDescription() {
        return "Ask the AI agent for help or a safe Bot action; use #ai clear to clear this Bot's conversation.";
    }

    @Override
    public boolean canExecute(CommandSource source) {
        return source == CommandSource.CLIENT_CONSOLE || source == CommandSource.SYSTEM_INTERNAL;
    }

    @Override
    public boolean executeOnceForClientConsole() {
        return true;
    }

    @Override
    public void execute(BotContext context, CommandInvocation invocation) {
        List<String> args = invocation.positionalArguments();
        final boolean thinkForThisTurn;
        try {
            thinkForThisTurn = isThinkingRequested(invocation);
        } catch (IllegalArgumentException invalid) {
            service.queueChatMessage(context, "Usage: #ai --think <question> (or #ai --think=on|off <question>)");
            return;
        }
        if (args.isEmpty()) {
            service.queueChatMessage(context, "Usage: #ai [--think] <question> | #ai clear");
            return;
        }
        if (!thinkForThisTurn && args.size() == 1 && args.getFirst().equalsIgnoreCase("clear")) {
            service.clearConversation(context);
            service.queueChatMessage(context, "AI conversation memory and this Bot's history were cleared.");
            return;
        }
        var prompt = String.join(" ", args).strip();
        service.askAndReply(context, prompt, thinkForThisTurn);
    }

    static boolean isThinkingRequested(CommandInvocation invocation) {
        var option = invocation.option("think");
        if (option.isEmpty()) {
            return false;
        }
        var optionValue = option.orElseThrow().value();
        if (optionValue.isEmpty()) {
            return true;
        }
        return switch (optionValue.orElseThrow().toLowerCase(java.util.Locale.ROOT)) {
            case "true", "on" -> true;
            case "false", "off" -> false;
            default -> throw new IllegalArgumentException("--think accepts only on or off");
        };
    }
}
