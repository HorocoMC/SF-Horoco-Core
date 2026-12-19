package com.soulfiremc.plugin.aiagent.command;

import com.soulfiremc.plugin.aiagent.api.AiAgentConfigSnapshot;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigUpdate;
import com.soulfiremc.plugin.aiagent.config.AiAgentService;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletionException;
import java.util.function.Consumer;

/** Persistent provider, model, safety, and optional chat-trigger settings command. */
public final class AiConfigCommand implements TypedSubCommand {
    private final AiAgentService service;

    public AiConfigCommand(AiAgentService service) {
        this.service = Objects.requireNonNull(service, "service must not be null");
    }

    @Override
    public String getName() {
        return "aiconfig";
    }

    @Override
    public String getDescription() {
        return "Inspect or update persistent AI provider and chat-trigger settings.";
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
        var output = context.commandOutput();
        var args = invocation.positionalArguments();
        if (args.isEmpty() || args.getFirst().equalsIgnoreCase("status")) {
            if (args.size() > 1) {
                service.queueChatMessage(context, usage(), output);
                return;
            }
            service.queueChatMessage(context, format(service.configSnapshot()), output);
            return;
        }
        if (args.getFirst().equalsIgnoreCase("help")) {
            service.queueChatMessage(context, usage(), output);
            return;
        }

        var option = args.getFirst().toLowerCase(Locale.ROOT);
        if (option.equals("preset")) {
            if (args.size() != 2) {
                service.queueChatMessage(context, "Usage: #aiconfig preset <openai|openrouter|groq|ollama|zhipu>", output);
                return;
            }
            service.applyPresetAsync(args.get(1)).whenComplete((snapshot, failure) ->
                completeUpdate(context, output, snapshot, failure));
            return;
        }

        try {
            var update = parseUpdate(option, args);
            service.updateConfigAsync(update).whenComplete((snapshot, failure) ->
                completeUpdate(context, output, snapshot, failure));
        } catch (IllegalArgumentException invalid) {
            service.queueChatMessage(context, "Invalid AI-agent setting: " + safeError(invalid.getMessage()), output);
        }
    }

    private static AiAgentConfigUpdate parseUpdate(String option, List<String> args) {
        if (args.size() < 2) {
            throw new IllegalArgumentException("A value is required. " + usage());
        }
        var value = String.join(" ", args.subList(1, args.size())).strip();
        var builder = AiAgentConfigUpdate.builder();
        switch (option) {
            case "provider" -> builder.provider(value);
            case "endpoint" -> builder.endpoint(value);
            case "model" -> builder.model(value);
            case "key", "apikey" -> builder.apiKey(value.equalsIgnoreCase("clear") ? "" : value);
            case "temperature" -> builder.temperature(parseDouble(value, "temperature"));
            case "timeout" -> builder.timeoutSeconds(parseInteger(value, "timeout"));
            case "chat" -> builder.chatTriggerEnabled(parseBoolean(value));
            case "whitelist" -> builder.senderWhitelist(parseWhitelist(value));
            case "wakeword" -> builder.wakeWord(value);
            case "cooldown" -> builder.cooldownSeconds(parseInteger(value, "cooldown"));
            case "zhipu-thinking-disabled" -> builder.zhipuThinkingDisabled(parseBoolean(value));
            default -> throw new IllegalArgumentException("Unknown option. " + usage());
        }
        return builder.build();
    }

    private void completeUpdate(
        BotContext context,
        Consumer<String> output,
        AiAgentConfigSnapshot snapshot,
        Throwable failure
    ) {
        if (failure != null) {
            var cause = failure;
            while (cause instanceof CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            service.queueChatMessage(context, "Config was not changed: " + safeError(cause.getMessage()), output);
            return;
        }
        service.queueChatMessage(context, "Config saved. " + format(snapshot), output);
    }

    private static List<String> parseWhitelist(String value) {
        if (value.equalsIgnoreCase("clear") || value.isBlank()) {
            return List.of();
        }
        var result = new ArrayList<String>();
        var start = 0;
        for (var index = 0; index <= value.length(); index++) {
            if (index != value.length() && value.charAt(index) != ',') {
                continue;
            }
            var sender = value.substring(start, index).strip();
            if (sender.isEmpty()) {
                throw new IllegalArgumentException("Whitelist entries must be comma-separated player names.");
            }
            result.add(sender);
            start = index + 1;
        }
        return List.copyOf(result);
    }

    private static double parseDouble(String value, String field) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(field + " must be a number.", invalid);
        }
    }

    private static int parseInteger(String value, String field) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            throw new IllegalArgumentException(field + " must be an integer.", invalid);
        }
    }

    private static boolean parseBoolean(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "on", "true", "yes" -> true;
            case "off", "false", "no" -> false;
            default -> throw new IllegalArgumentException("value must be on or off.");
        };
    }

    private static String format(AiAgentConfigSnapshot snapshot) {
        var whitelist = snapshot.senderWhitelist();
        var shown = whitelist.size() <= 5
            ? String.join(",", whitelist)
            : String.join(",", whitelist.subList(0, 5)) + ",…(+" + (whitelist.size() - 5) + ")";
        return "provider=" + snapshot.provider()
            + ", model=" + snapshot.model()
            + ", endpoint=" + snapshot.endpoint()
            + ", key=" + snapshot.maskedApiKey()
            + ", temperature=" + snapshot.temperature()
            + ", response-timeout=" + snapshot.timeoutSeconds() + "s (fixed)"
            + ", chat=" + (snapshot.chatTriggerEnabled() ? "on" : "off")
            + ", whitelist=[" + shown + "]"
            + ", wakeword=" + snapshot.wakeWord()
            + ", cooldown=" + snapshot.cooldownSeconds() + "s"
            + ", zhipuThinkingDisabled=" + (snapshot.zhipuThinkingDisabled() ? "on" : "off");
    }

    private static String safeError(String error) {
        if (error == null || error.isBlank()) {
            return "please check the requested value and saved config";
        }
        var safe = error.replace('\n', ' ').replace('\r', ' ');
        return safe.length() > 180 ? safe.substring(0, 177) + "..." : safe;
    }

    private static String usage() {
        return "#aiconfig [status|preset <openai|openrouter|groq|ollama|zhipu>|provider|endpoint|model|key|temperature|timeout 15 (fixed)|chat|whitelist|wakeword|cooldown|zhipu-thinking-disabled <on|off>]";
    }
}
