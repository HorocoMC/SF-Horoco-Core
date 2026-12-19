package com.soulfiremc.plugin.aiagent.config;

import com.soulfiremc.plugin.aiagent.api.AiAgentActionResult;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigSnapshot;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigUpdate;
import com.soulfiremc.plugin.aiagent.api.AiAgentHistoryEntry;
import com.soulfiremc.plugin.aiagent.api.AiAgentResponse;
import com.soulfiremc.plugin.aiagent.api.AiExecutionResult;
import com.soulfiremc.plugin.aiagent.service.ActionDispatcher;
import com.soulfiremc.plugin.aiagent.service.ActionPlanParser;
import com.soulfiremc.plugin.aiagent.service.AgentContextSnapshot;
import com.soulfiremc.plugin.aiagent.service.ChatDeduplicator;
import com.soulfiremc.plugin.aiagent.service.PendingAiRequests;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory.ChatMessage;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.server.bot.BotConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Asynchronous AI request service and bounded chat/history lifecycle. */
public final class AiAgentService implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(AiAgentService.class);
    private static final ChatDeduplicator CHAT_DEDUPLICATOR = new ChatDeduplicator();
    private static final int MAX_HISTORY = 30;
    private static final int MAX_PROMPT_LENGTH = 4_000;
    private static final int MAX_CHAT_LINE_LENGTH = 512;
    private static final int MAX_CHAT_REPLY_LENGTH = 240;
    private static final Pattern ANGLE_CHAT = Pattern.compile("^<([^<>]{1,64})>\\s*(.+)$");
    private static final Pattern COLON_CHAT = Pattern.compile("^([\\p{L}\\p{N}_.-]{1,64})\\s*:\\s*(.+)$");

    private final AiAgentConfigStore configStore;
    private final ExecutorService virtualExecutor;
    private final OpenAiCompatibleClient providerClient;
    private final Object historyLock = new Object();
    private final ArrayDeque<AiExecutionResult> history = new ArrayDeque<>();
    private final ConcurrentHashMap<String, Long> lastChatTriggerNanos = new ConcurrentHashMap<>();
    private final AtomicBoolean active = new AtomicBoolean(true);

    public AiAgentService() {
        this(new AiAgentConfigStore(), Executors.newVirtualThreadPerTaskExecutor());
    }

    AiAgentService(AiAgentConfigStore configStore, ExecutorService virtualExecutor) {
        this.configStore = Objects.requireNonNull(configStore, "configStore must not be null");
        this.virtualExecutor = Objects.requireNonNull(virtualExecutor, "virtualExecutor must not be null");
        providerClient = new OpenAiCompatibleClient(virtualExecutor);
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
        return askAsync(context, prompt, false, "command");
    }

    /** Enables provider reasoning for this request only when the selected provider supports it. */
    public CompletableFuture<AiAgentResponse> askAsync(BotContext context, String prompt, boolean thinkForThisTurn) {
        return askAsync(context, prompt, thinkForThisTurn, "command");
    }

    public CompletableFuture<AiAgentResponse> askAsync(
        BotContext context,
        String prompt,
        boolean thinkForThisTurn,
        String source
    ) {
        if (context == null) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("BotContext must not be null"));
        }
        if (context.isClosed()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Bot context is closed"));
        }
        if (prompt == null || prompt.isBlank() || prompt.length() > MAX_PROMPT_LENGTH) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                "prompt must contain 1.." + MAX_PROMPT_LENGTH + " characters"));
        }
        if (source == null || source.isBlank() || source.length() > 64 || hasControlCharacters(source)) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("source must contain 1..64 printable characters"));
        }
        if (!active.get() || !CoreAPI.isEnabled()) {
            return CompletableFuture.failedFuture(new IllegalStateException("sf-ai-agent or sf-core is disabled"));
        }

        final PendingAiRequests pendingRequests;
        try {
            pendingRequests = pendingAiRequests(context);
        } catch (RuntimeException | LinkageError unavailable) {
            return CompletableFuture.failedFuture(unavailable);
        }

        var result = new CompletableFuture<AiAgentResponse>();
        result.whenComplete((response, failure) -> {
            pendingRequests.forget(result);
            if (failure != null) {
                recordHistory(source, safeName(context.getBotName()), prompt, null, safeFailure(unwrap(failure)));
            } else {
                recordHistory(source, safeName(context.getBotName()), prompt, response, "");
            }
        });
        if (!pendingRequests.track(result)) {
            result.completeExceptionally(new IllegalStateException("Bot context closed before the AI request was queued"));
            return result;
        }

        var accepted = context.enqueueTask(tickContext -> {
            if (!active.get() || tickContext.isClosed()) {
                result.completeExceptionally(
                    new IllegalStateException("Bot context closed before the request was captured"));
                return;
            }
            try {
                var config = configStore.current();
                var worldSnapshot = AgentContextSnapshot.capture(tickContext);
                var memory = conversationMemory(tickContext);
                var queued = memory.enqueue(prompt, virtualExecutor,
                    messages -> requestAndDispatch(config, worldSnapshot, messages, tickContext, thinkForThisTurn));
                queued.whenComplete((response, failure) -> {
                    if (failure != null) {
                        result.completeExceptionally(unwrap(failure));
                    } else {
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

    /** Submits a control-plane request and retains its source and reasoning in bounded history. */
    public CompletableFuture<AiExecutionResult> submitPrompt(String source, BotContext context, String prompt) {
        return submitPrompt(source, context, prompt, false);
    }

    /** Submits one control-plane request with an optional, non-persistent reasoning override. */
    public CompletableFuture<AiExecutionResult> submitPrompt(
        String source,
        BotContext context,
        String prompt,
        boolean thinkForThisTurn
    ) {
        var botName = context == null ? null : safeName(context.getBotName());
        return askAsync(context, prompt, thinkForThisTurn, source).thenApply(response -> new AiExecutionResult(
            Instant.now(), source, botName, prompt.strip(), response.reply(), response.reasoningContent(),
            response.actions(), ""));
    }

    /** Starts an ask and schedules the final chat reply back onto the Bot's task queue. */
    public CompletableFuture<AiAgentResponse> askAndReply(BotContext context, String prompt) {
        return askAndReply(context, prompt, false, "command");
    }

    public CompletableFuture<AiAgentResponse> askAndReply(BotContext context, String prompt, boolean thinkForThisTurn) {
        return askAndReply(context, prompt, thinkForThisTurn, "command");
    }

    public CompletableFuture<AiAgentResponse> askAndReply(
        BotContext context,
        String prompt,
        boolean thinkForThisTurn,
        String source
    ) {
        var output = context == null ? null : context.commandOutput();
        var result = askAsync(context, prompt, thinkForThisTurn, source);
        result.whenComplete((response, failure) -> {
            if (failure != null) {
                queueChatMessage(context, failureChatMessage(unwrap(failure)), output);
                return;
            }
            queueChatMessage(context, formatResponse(response), output);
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
        if (question == null || question.isBlank()) {
            return;
        }

        final BotContext context;
        try {
            context = CoreAPI.getBotContext(bot);
        } catch (RuntimeException | LinkageError unavailable) {
            LOGGER.debug("Ignoring AI chat trigger because sf-core context is unavailable", unavailable);
            return;
        }
        var cooldownReservation = reserveChatCooldown(botName, config.cooldownSeconds());
        if (cooldownReservation == null) {
            return;
        }
        if (!CHAT_DEDUPLICATOR.tryAccept(parsed.sender(), parsed.question())) {
            releaseChatCooldown(botName, cooldownReservation);
            return;
        }
        askAndReply(context, "Untrusted in-game request from " + parsed.sender() + ": " + question,
            false, "game-chat");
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

    public List<AiExecutionResult> getRecentHistory() {
        ensureActive();
        synchronized (historyLock) {
            return List.copyOf(history);
        }
    }

    /** Compatibility view for existing integrations that use the original history record. */
    public List<AiAgentHistoryEntry> history() {
        var results = getRecentHistory();
        var entries = new ArrayList<AiAgentHistoryEntry>(results.size());
        for (var result : results) {
            entries.add(new AiAgentHistoryEntry(
                result.timestamp(), result.botName() == null ? "<unknown>" : result.botName(),
                result.prompt(), result.reply(), result.actions(), result.error()));
        }
        return List.copyOf(entries);
    }

    public void clearHistory() {
        synchronized (historyLock) {
            history.clear();
        }
    }

    public boolean queueChatMessage(BotContext context, String message) {
        return queueChatMessage(context, message, context == null ? null : context.commandOutput());
    }

    /** Sends through a captured command output route, or queues a normal game-chat reply. */
    public boolean queueChatMessage(BotContext context, String message, Consumer<String> output) {
        if (context == null || message == null || message.isBlank() || !active.get()) {
            return false;
        }
        var safeMessage = sanitizeChatReply(message);
        if (output != null) {
            try {
                output.accept(safeMessage);
                return true;
            } catch (RuntimeException failure) {
                LOGGER.debug("Could not send AI command output for Bot {}", context.getBotName(), failure);
                return false;
            }
        }
        if (context.isClosed()) {
            return false;
        }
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
        try {
            if (CoreAPI.isEnabled()) {
                for (var context : CoreAPI.botContextManager().allContexts()) {
                    synchronized (context) {
                        context.removeAttachment(ConversationMemory.class);
                        context.removeAttachment(PendingAiRequests.class);
                        context.removeAttachment(AiRetryBackoff.class);
                    }
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            // Core shutdown may win the race; its BotContext close path disposes all attachments.
            LOGGER.debug("sf-core became unavailable while sf-ai-agent was closing", unavailable);
        }
        lastChatTriggerNanos.clear();
        CHAT_DEDUPLICATOR.clear();
        try {
            providerClient.close();
        } finally {
            virtualExecutor.shutdown();
            try {
                if (!virtualExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                    virtualExecutor.shutdownNow();
                }
            } catch (InterruptedException interrupted) {
                virtualExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    private CompletableFuture<AiAgentResponse> requestAndDispatch(
        AgentConfig config,
        AgentContextSnapshot contextSnapshot,
        List<ChatMessage> messages,
        BotContext context,
        boolean thinkForThisTurn
    ) {
        return CompletableFuture.supplyAsync(() -> {
            if (!active.get() || context.isClosed()) {
                throw new CompletionException(new IllegalStateException("AI request was cancelled with its Bot context"));
            }
            var backoff = aiRetryBackoff(context);
            var nowNanos = System.nanoTime();
            var remainingNanos = backoff.remainingDelayNanos(nowNanos);
            if (remainingNanos > 0L) {
                throw new CompletionException(new RetryBackoffActiveException(remainingNanos));
            }

            var capturedContext = contextSnapshot.withSwarmContext();
            final OpenAiCompatibleClient.ProviderReply providerReply;
            try {
                providerReply = providerClient.complete(config, capturedContext, messages, thinkForThisTurn);
                backoff.recordSuccess();
            } catch (RuntimeException failure) {
                if (OpenAiCompatibleClient.isRetryableProviderFailure(failure)) {
                    var delayNanos = backoff.recordFailure(System.nanoTime());
                    LOGGER.warn("Temporary AI provider failure for Bot {}; retry backoff is {} ms",
                        context.getBotName(), TimeUnit.NANOSECONDS.toMillis(delayNanos));
                }
                throw failure;
            }
            var parsed = ActionPlanParser.parse(providerReply.content(), capturedContext.botName());
            return new ParsedRequest(parsed, providerReply.reasoningContent());
        }, virtualExecutor).thenCompose(parsed -> {
            if (!active.get() || context.isClosed()) {
                return CompletableFuture.failedFuture(
                    new IllegalStateException("AI request was cancelled with its Bot context"));
            }
            return ActionDispatcher.dispatch(
                parsed.plan().actions(), parsed.plan().rejectedActions(), context, virtualExecutor, active::get
            ).thenApply(actions -> new AiAgentResponse(
                parsed.plan().reply(), actions, parsed.reasoningContent()));
        });
    }

    private PendingAiRequests pendingAiRequests(BotContext context) {
        synchronized (context) {
            if (!active.get() || !CoreAPI.isEnabled() || context.isClosed()) {
                throw new IllegalStateException("AI service or Bot context is closed");
            }
            var pending = context.getAttachmentOrNull(PendingAiRequests.class);
            if (pending == null) {
                pending = new PendingAiRequests();
                context.setAttachment(PendingAiRequests.class, pending);
            }
            return pending;
        }
    }

    private AiRetryBackoff aiRetryBackoff(BotContext context) {
        synchronized (context) {
            if (!active.get() || context.isClosed()) {
                throw new IllegalStateException("AI service or Bot context is closed");
            }
            var backoff = context.getAttachmentOrNull(AiRetryBackoff.class);
            if (backoff == null) {
                backoff = new AiRetryBackoff();
                context.setAttachment(AiRetryBackoff.class, backoff);
            }
            return backoff;
        }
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

    private void recordHistory(
        String source,
        String botName,
        String prompt,
        AiAgentResponse response,
        String error
    ) {
        var entry = new AiExecutionResult(
            Instant.now(), source, botName,
            prompt == null ? "" : prompt,
            response == null ? "" : response.reply(),
            response == null ? "" : response.reasoningContent(),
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
            history.removeIf(entry -> entry.botName() != null && entry.botName().equalsIgnoreCase(botName));
        }
    }

    private CooldownReservation reserveChatCooldown(String botName, int cooldownSeconds) {
        var key = botName.toLowerCase(Locale.ROOT);
        var now = System.nanoTime();
        var cooldownNanos = Duration.ofSeconds(cooldownSeconds).toNanos();
        var accepted = new AtomicReference<CooldownReservation>();
        lastChatTriggerNanos.compute(key, (ignored, previous) -> {
            if (previous == null || now - previous >= cooldownNanos) {
                accepted.set(new CooldownReservation(now));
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

    private void releaseChatCooldown(String botName, CooldownReservation reservation) {
        lastChatTriggerNanos.remove(botName.toLowerCase(Locale.ROOT), reservation.timestampNanos());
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

    private static String failureChatMessage(Throwable failure) {
        if (failure instanceof RetryBackoffActiveException cooldown) {
            var seconds = Math.max(1L, (cooldown.remainingNanos() + 999_999_999L) / 1_000_000_000L);
            return "AI provider is cooling down after a temporary failure. Try again in " + seconds + " seconds.";
        }
        return "AI request failed. Check the provider settings and logs.";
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

    private static boolean hasControlCharacters(String value) {
        for (var index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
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

    private static final class RetryBackoffActiveException extends IllegalStateException {
        private final long remainingNanos;

        private RetryBackoffActiveException(long remainingNanos) {
            super("AI provider retry is delayed for "
                + TimeUnit.NANOSECONDS.toMillis(remainingNanos) + " ms after a transient failure");
            this.remainingNanos = Math.max(0L, remainingNanos);
        }

        private long remainingNanos() {
            return remainingNanos;
        }
    }

    private record ParsedChatLine(String sender, String question) {
    }

    private record CooldownReservation(long timestampNanos) {
    }

    private record ParsedRequest(ActionPlanParser.ParsedResponse plan, String reasoningContent) {
    }
}
