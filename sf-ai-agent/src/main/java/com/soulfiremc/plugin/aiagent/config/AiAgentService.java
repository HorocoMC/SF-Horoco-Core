package com.soulfiremc.plugin.aiagent.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.soulfiremc.plugin.aiagent.api.AiAgentActionResult;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigSnapshot;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigUpdate;
import com.soulfiremc.plugin.aiagent.api.AiAgentHistoryEntry;
import com.soulfiremc.plugin.aiagent.api.AiAgentResponse;
import com.soulfiremc.plugin.aiagent.service.ActionDispatcher;
import com.soulfiremc.plugin.aiagent.service.ActionPlanParser;
import com.soulfiremc.plugin.aiagent.service.AgentContextSnapshot;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory.ChatMessage;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.server.bot.BotConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Asynchronous AI request service and bounded chat/history lifecycle. */
public final class AiAgentService implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(AiAgentService.class);
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_HISTORY = 30;
    private static final int MAX_PROMPT_LENGTH = 4_000;
    private static final int MAX_CHAT_LINE_LENGTH = 512;
    private static final int MAX_CHAT_REPLY_LENGTH = 240;
    private static final Pattern ANGLE_CHAT = Pattern.compile("^<([^<>]{1,64})>\\s*(.+)$");
    private static final Pattern COLON_CHAT = Pattern.compile("^([\\p{L}\\p{N}_.-]{1,64})\\s*:\\s*(.+)$");

    private final AiAgentConfigStore configStore;
    private final ExecutorService virtualExecutor;
    private final HttpClient httpClient;
    private final Object historyLock = new Object();
    private final ArrayDeque<AiAgentHistoryEntry> history = new ArrayDeque<>();
    private final ConcurrentHashMap<String, Long> lastChatTriggerNanos = new ConcurrentHashMap<>();
    private final AtomicBoolean active = new AtomicBoolean(true);

    public AiAgentService() {
        configStore = new AiAgentConfigStore();
        virtualExecutor = Executors.newVirtualThreadPerTaskExecutor();
        httpClient = HttpClient.newBuilder()
            .executor(virtualExecutor)
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    public AiAgentConfigSnapshot configSnapshot() {
        ensureActive();
        return configStore.snapshot();
    }

    /** Config writes happen on a virtual thread; the in-memory value is published after atomic save. */
    public CompletableFuture<AiAgentConfigSnapshot> updateConfigAsync(AiAgentConfigUpdate update) {
        ensureActive();
        return CompletableFuture.supplyAsync(() -> configStore.update(update), virtualExecutor);
    }

    public CompletableFuture<AiAgentConfigSnapshot> applyPresetAsync(String name) {
        ensureActive();
        return CompletableFuture.supplyAsync(() -> configStore.applyPreset(name), virtualExecutor);
    }

    /** Captures all game state on the owning Bot tick before submitting network work. */
    public CompletableFuture<AiAgentResponse> askAsync(BotContext context, String prompt) {
        if (context == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("BotContext must not be null"));
        }
        if (prompt == null || prompt.isBlank() || prompt.length() > MAX_PROMPT_LENGTH) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "prompt must contain 1.." + MAX_PROMPT_LENGTH + " characters"));
        }
        if (!active.get() || !CoreAPI.isEnabled()) {
            return CompletableFuture.failedFuture(new IllegalStateException("sf-ai-agent or sf-core is disabled"));
        }

        var result = new CompletableFuture<AiAgentResponse>();
        var accepted = context.enqueueTask(tickContext -> {
            if (!active.get() || tickContext.isClosed()) {
                result.completeExceptionally(new IllegalStateException("Bot context closed before the request was captured"));
                return;
            }
            try {
                var config = configStore.current();
                var worldSnapshot = AgentContextSnapshot.capture(tickContext);
                var memory = conversationMemory(tickContext);
                var queued = memory.enqueue(prompt, virtualExecutor,
                    messages -> requestAndDispatch(config, worldSnapshot, messages, tickContext));
                queued.whenComplete((response, failure) -> {
                    if (failure != null) {
                        var cause = unwrap(failure);
                        recordHistory(tickContext.getBotName(), prompt, null, safeFailure(cause));
                        result.completeExceptionally(cause);
                    } else {
                        recordHistory(tickContext.getBotName(), prompt, response, "");
                        result.complete(response);
                    }
                });
            } catch (RuntimeException | LinkageError failure) {
                result.completeExceptionally(failure);
            }
        });
        if (!accepted) {
            result.completeExceptionally(new IllegalStateException("Bot task queue is closed"));
        }
        return result;
    }

    /** Starts an ask and schedules the final chat reply back onto the Bot's task queue. */
    public CompletableFuture<AiAgentResponse> askAndReply(BotContext context, String prompt) {
        var result = askAsync(context, prompt);
        result.whenComplete((response, failure) -> {
            if (failure != null) {
                queueChatMessage(context, "AI request failed. Check the provider settings and logs.");
                return;
            }
            queueChatMessage(context, formatResponse(response));
        });
        return result;
    }

    /** Optional wake-word path: sender, whitelist, self-message, and cooldown checks precede capture. */
    public void onIncomingChat(BotConnection bot, String plainText) {
        if (!active.get() || bot == null || bot.isDisconnecting() || plainText == null
            || plainText.length() > MAX_CHAT_LINE_LENGTH) {
            return;
        }
        var config = configStore.current();
        if (!config.chatTriggerEnabled() || config.senderWhitelist().isEmpty()) {
            return;
        }
        var parsed = parseChatLine(plainText);
        if (parsed == null || parsed.question().isBlank()) {
            return;
        }
        var botName = safeName(bot.accountName());
        if (parsed.sender().equalsIgnoreCase(botName) || !isWhitelisted(config.senderWhitelist(), parsed.sender())) {
            return;
        }
        var question = stripWakeWord(parsed.question(), config.wakeWord());
        if (question == null || question.isBlank() || !reserveChatCooldown(botName, config.cooldownSeconds())) {
            return;
        }

        final BotContext context;
        try {
            context = CoreAPI.getBotContext(bot);
        } catch (RuntimeException | LinkageError unavailable) {
            LOGGER.debug("Ignoring AI chat trigger because sf-core context is unavailable", unavailable);
            return;
        }
        askAndReply(context, "Untrusted in-game request from " + parsed.sender() + ": " + question);
    }

    public void clearConversation(BotContext context) {
        if (context == null || context.isClosed()) {
            return;
        }
        var memory = context.getAttachmentOrNull(ConversationMemory.class);
        if (memory != null) {
            memory.clear();
        }
        clearHistoryForBot(context.getBotName());
    }

    public List<AiAgentHistoryEntry> history() {
        ensureActive();
        synchronized (historyLock) {
            return List.copyOf(history);
        }
    }

    public void clearHistory() {
        synchronized (historyLock) {
            history.clear();
        }
    }

    public boolean queueChatMessage(BotContext context, String message) {
        if (context == null || context.isClosed() || message == null || message.isBlank() || !active.get()) {
            return false;
        }
        var safeMessage = sanitizeChatReply(message);
        return context.enqueueTask(tickContext -> {
            if (!active.get() || tickContext.isClosed()) {
                return;
            }
            try {
                var bot = tickContext.connection();
                if (!bot.isDisconnecting()) {
                    bot.sendChatMessage(safeMessage);
                }
            } catch (RuntimeException failure) {
                LOGGER.debug("Could not send AI reply for Bot {}", tickContext.getBotName(), failure);
            }
        });
    }

    @Override
    public void close() {
        if (!active.compareAndSet(true, false)) {
            return;
        }
        if (CoreAPI.isEnabled()) {
            for (var context : CoreAPI.botContextManager().allContexts()) {
                context.removeAttachment(ConversationMemory.class);
            }
        }
        lastChatTriggerNanos.clear();
        virtualExecutor.shutdownNow();
    }

    private CompletableFuture<AiAgentResponse> requestAndDispatch(
        AgentConfig config,
        AgentContextSnapshot contextSnapshot,
        List<ChatMessage> messages,
        BotContext context
    ) {
        return CompletableFuture.supplyAsync(() -> {
            var capturedContext = contextSnapshot.withSwarmContext();
            var providerResponse = sendRequest(config, capturedContext, messages);
            return ActionPlanParser.parse(providerResponse, capturedContext.botName());
        }, virtualExecutor).thenCompose(parsed -> ActionDispatcher.dispatch(
            parsed.actions(), parsed.rejectedActions(), context, virtualExecutor
        ).thenApply(actions -> new AiAgentResponse(parsed.reply(), actions)));
    }

    private String sendRequest(AgentConfig config, AgentContextSnapshot context, List<ChatMessage> messages) {
        var responseWithFormat = sendOnce(config, context, messages, true);
        if ((responseWithFormat.statusCode() == 400 || responseWithFormat.statusCode() == 422)
            && rejectsResponseFormat(responseWithFormat.body())) {
            LOGGER.debug("AI provider rejected response_format; retrying without that optional field");
            responseWithFormat = sendOnce(config, context, messages, false);
        }
        if (responseWithFormat.statusCode() < 200 || responseWithFormat.statusCode() >= 300) {
            throw new IllegalStateException("AI provider returned HTTP status " + responseWithFormat.statusCode());
        }
        return extractAssistantContent(responseWithFormat.body());
    }

    private HttpResponse<String> sendOnce(
        AgentConfig config,
        AgentContextSnapshot context,
        List<ChatMessage> messages,
        boolean includeResponseFormat
    ) {
        var payload = new JsonObject();
        payload.addProperty("model", config.model());
        payload.addProperty("temperature", config.temperature());
        payload.addProperty("stream", false);
        if (includeResponseFormat) {
            var format = new JsonObject();
            format.addProperty("type", "json_object");
            payload.add("response_format", format);
        }
        addZhipuThinkingOption(payload, config);
        var jsonMessages = new JsonArray();
        addMessage(jsonMessages, "system", context.systemPrompt());
        for (var message : messages) {
            addMessage(jsonMessages, message.role(), message.content());
        }
        payload.add("messages", jsonMessages);

        var builder = HttpRequest.newBuilder(URI.create(config.endpoint()))
            .timeout(Duration.ofSeconds(config.timeoutSeconds()))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8));
        if (!config.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + config.apiKey());
        }
        try {
            return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new CompletionException(new IOException("AI request was interrupted", interrupted));
        } catch (IOException failure) {
            throw new CompletionException(new IOException("AI provider request failed", failure));
        }
    }

    static void addZhipuThinkingOption(JsonObject payload, AgentConfig config) {
        if (!config.zhipuThinkingDisabled() || !isZhipuEndpoint(config.endpoint())) {
            return;
        }
        var thinking = new JsonObject();
        thinking.addProperty("type", "disabled");
        payload.add("thinking", thinking);
    }

    private static boolean isZhipuEndpoint(String endpoint) {
        final String host;
        try {
            host = URI.create(endpoint).getHost();
        } catch (IllegalArgumentException malformed) {
            return false;
        }
        if (host == null) {
            return false;
        }
        var normalizedHost = host.toLowerCase(Locale.ROOT);
        return normalizedHost.equals("bigmodel.cn") || normalizedHost.endsWith(".bigmodel.cn");
    }

    private ConversationMemory conversationMemory(BotContext context) {
        synchronized (context) {
            var memory = context.getAttachmentOrNull(ConversationMemory.class);
            if (memory == null) {
                memory = new ConversationMemory();
                context.setAttachment(ConversationMemory.class, memory);
            }
            return memory;
        }
    }

    private void recordHistory(String botName, String prompt, AiAgentResponse response, String error) {
        var entry = new AiAgentHistoryEntry(
            Instant.now(), botName, prompt,
            response == null ? "" : response.reply(),
            response == null ? List.of() : response.actions(),
            error
        );
        synchronized (historyLock) {
            history.addLast(entry);
            while (history.size() > MAX_HISTORY) {
                history.removeFirst();
            }
        }
    }

    private void clearHistoryForBot(String botName) {
        synchronized (historyLock) {
            history.removeIf(entry -> entry.botName().equalsIgnoreCase(botName));
        }
    }

    private boolean reserveChatCooldown(String botName, int cooldownSeconds) {
        var key = botName.toLowerCase(Locale.ROOT);
        var now = System.nanoTime();
        var cooldownNanos = Duration.ofSeconds(cooldownSeconds).toNanos();
        var accepted = new AtomicBoolean();
        lastChatTriggerNanos.compute(key, (ignored, previous) -> {
            if (previous == null || now - previous >= cooldownNanos) {
                accepted.set(true);
                return now;
            }
            return previous;
        });
        if (lastChatTriggerNanos.size() > 2_048) {
            var cutoff = now - Duration.ofHours(2).toNanos();
            lastChatTriggerNanos.entrySet().removeIf(entry -> now - entry.getValue() > 0L
                && entry.getValue() < cutoff);
        }
        return accepted.get();
    }

    private static boolean isWhitelisted(List<String> whitelist, String sender) {
        for (var allowed : whitelist) {
            if (allowed.equalsIgnoreCase(sender)) {
                return true;
            }
        }
        return false;
    }

    private static ParsedChatLine parseChatLine(String input) {
        var line = input.strip();
        if (line.isEmpty()) {
            return null;
        }
        Matcher angle = ANGLE_CHAT.matcher(line);
        if (angle.matches()) {
            return new ParsedChatLine(angle.group(1).strip(), angle.group(2).strip());
        }
        Matcher colon = COLON_CHAT.matcher(line);
        if (colon.matches()) {
            return new ParsedChatLine(colon.group(1).strip(), colon.group(2).strip());
        }
        return null;
    }

    private static String stripWakeWord(String text, String wakeWord) {
        var value = text.stripLeading();
        if (value.length() < wakeWord.length() || !value.regionMatches(true, 0, wakeWord, 0, wakeWord.length())) {
            return null;
        }
        if (value.length() > wakeWord.length()) {
            var boundary = value.charAt(wakeWord.length());
            if (Character.isLetterOrDigit(boundary) || boundary == '_') {
                return null;
            }
        }
        var remainder = value.substring(wakeWord.length()).stripLeading();
        while (!remainder.isEmpty() && ":,;".indexOf(remainder.charAt(0)) >= 0) {
            remainder = remainder.substring(1).stripLeading();
        }
        return remainder;
    }

    private static String extractAssistantContent(String responseBody) {
        if (responseBody == null || responseBody.length() > 128_000) {
            throw new IllegalStateException("AI provider response was empty or exceeded 128 KB");
        }
        final JsonElement parsed;
        try {
            parsed = JsonParser.parseString(responseBody);
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("AI provider returned malformed JSON", malformed);
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalStateException("AI provider response did not contain a JSON object");
        }
        var root = parsed.getAsJsonObject();
        var outputText = root.get("output_text");
        if (outputText != null && outputText.isJsonPrimitive() && outputText.getAsJsonPrimitive().isString()) {
            return outputText.getAsString();
        }
        var choices = root.getAsJsonArray("choices");
        if (choices == null || choices.isEmpty() || !choices.get(0).isJsonObject()) {
            throw new IllegalStateException("AI provider response did not contain a chat completion");
        }
        var message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
        if (message == null) {
            throw new IllegalStateException("AI provider response did not contain an assistant message");
        }
        var content = message.get("content");
        if (content == null || content.isJsonNull()) {
            throw new IllegalStateException("AI provider returned an empty assistant message");
        }
        if (content.isJsonPrimitive() && content.getAsJsonPrimitive().isString()) {
            return content.getAsString();
        }
        if (content.isJsonArray()) {
            var text = new StringBuilder();
            for (var part : content.getAsJsonArray()) {
                if (part.isJsonPrimitive() && part.getAsJsonPrimitive().isString()) {
                    text.append(part.getAsString());
                } else if (part.isJsonObject()) {
                    var itemText = part.getAsJsonObject().get("text");
                    if (itemText != null && itemText.isJsonPrimitive()) {
                        text.append(itemText.getAsString());
                    }
                }
            }
            if (text.length() > 0) {
                return text.toString();
            }
        }
        throw new IllegalStateException("AI provider returned assistant content in an unsupported format");
    }

    private static boolean rejectsResponseFormat(String body) {
        if (body == null) {
            return false;
        }
        var lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("response_format") || lower.contains("json_object");
    }

    private static void addMessage(JsonArray messages, String role, String content) {
        var item = new JsonObject();
        item.addProperty("role", role);
        item.addProperty("content", content);
        messages.add(item);
    }

    private static String formatResponse(AiAgentResponse response) {
        var result = response.reply();
        var queued = 0;
        var rejected = 0;
        for (AiAgentActionResult action : response.actions()) {
            if ("queued".equals(action.status())) {
                queued++;
            } else if ("rejected".equals(action.status()) || "unavailable".equals(action.status())) {
                rejected++;
            }
        }
        if (queued > 0 || rejected > 0) {
            result += " (actions queued: " + queued + (rejected == 0 ? ")" : ", rejected/unavailable: " + rejected + ")");
        }
        return result;
    }

    private static String sanitizeChatReply(String message) {
        var cleaned = message.replace('\n', ' ').replace('\r', ' ').strip();
        var safe = new StringBuilder(Math.min(MAX_CHAT_REPLY_LENGTH, cleaned.length()));
        for (var index = 0; index < cleaned.length() && safe.length() < MAX_CHAT_REPLY_LENGTH; index++) {
            var character = cleaned.charAt(index);
            if (!Character.isISOControl(character)) {
                safe.append(character);
            }
        }
        var result = safe.toString().strip();
        if (result.startsWith("/")) {
            result = "AI: " + result;
        }
        if (result.length() > MAX_CHAT_REPLY_LENGTH) {
            result = result.substring(0, MAX_CHAT_REPLY_LENGTH - 3) + "...";
        }
        return result.isBlank() ? "AI: (empty reply)" : result;
    }

    private static String safeName(String value) {
        return value == null || value.isBlank() ? "<unknown>" : value.strip();
    }

    private static Throwable unwrap(Throwable failure) {
        var current = failure;
        while ((current instanceof CompletionException || current instanceof java.util.concurrent.ExecutionException)
            && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private static String safeFailure(Throwable failure) {
        var message = failure.getMessage();
        if (message == null || message.isBlank()) {
            return failure.getClass().getSimpleName();
        }
        return message.length() > 240 ? message.substring(0, 237) + "..." : message;
    }

    private void ensureActive() {
        if (!active.get()) {
            throw new IllegalStateException("sf-ai-agent is disabled");
        }
    }

    private record ParsedChatLine(String sender, String question) {
    }
}
