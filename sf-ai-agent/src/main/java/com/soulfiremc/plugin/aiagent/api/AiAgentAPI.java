package com.soulfiremc.plugin.aiagent.api;

import com.soulfiremc.plugin.aiagent.config.AiAgentService;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/** Async public facade for AI requests, masked config access, config updates, and recent history. */
public final class AiAgentAPI {
    private static volatile AiAgentService service;

    private AiAgentAPI() {
    }

    /** Called by the Fabric plugin lifecycle when this module is enabled. */
    public static synchronized void install(AiAgentService next) {
        Objects.requireNonNull(next, "service must not be null");
        if (service != null && service != next) {
            throw new IllegalStateException("sf-ai-agent is already enabled");
        }
        service = next;
    }

    /** Called by the Fabric plugin lifecycle when this module is disabled. */
    public static synchronized void uninstall(AiAgentService expected) {
        if (service == expected) {
            service = null;
        }
    }

    /** Captures state on the Bot tick queue, then completes asynchronously after the provider reply. */
    public static CompletableFuture<AiAgentResponse> askAsync(BotContext context, String prompt) {
        return askAsync(context, prompt, false);
    }

    /** Enables provider reasoning for this request only, without changing the persisted default. */
    public static CompletableFuture<AiAgentResponse> askAsync(
        BotContext context,
        String prompt,
        boolean thinkForThisTurn
    ) {
        var current = requireService();
        return current.askAsync(
            Objects.requireNonNull(context, "context must not be null"), prompt, thinkForThisTurn, "api");
    }

    /**
     * Control-plane prompt entry point. A null Bot name is accepted only when exactly one live Bot exists,
     * avoiding implicit selection of an arbitrary Bot when actions may be dispatched.
     */
    public static CompletableFuture<AiExecutionResult> submitPrompt(
        String source,
        @Nullable String botName,
        String prompt
    ) {
        return submitPrompt(source, botName, prompt, false);
    }

    /** Control-plane submission with an optional one-request reasoning override. */
    public static CompletableFuture<AiExecutionResult> submitPrompt(
        String source,
        @Nullable String botName,
        String prompt,
        boolean thinkForThisTurn
    ) {
        final AiAgentService current;
        final BotContext context;
        try {
            current = requireService();
            context = resolveBotContext(botName);
        } catch (RuntimeException | LinkageError unavailable) {
            return CompletableFuture.failedFuture(unavailable);
        }
        return current.submitPrompt(source, context, prompt, thinkForThisTurn);
    }

    /** Returns a configuration snapshot with the API key masked. */
    public static AiAgentConfigSnapshot configSnapshot() {
        return requireService().configSnapshot();
    }

    /** Explicitly named alias for control panels; the API key is always masked. */
    public static AiAgentConfigSnapshot getMaskedConfigSnapshot() {
        return configSnapshot();
    }

    /** Persists a validated update on a virtual thread and returns only the masked config snapshot. */
    public static CompletableFuture<AiAgentConfigSnapshot> updateConfigAsync(AiAgentConfigUpdate update) {
        return requireService().updateConfigAsync(Objects.requireNonNull(update, "update must not be null"));
    }

    /** Persists and publishes a validated settings patch to the active service. */
    public static CompletableFuture<AiAgentConfigSnapshot> updateConfig(AiAgentConfigUpdate update) {
        return updateConfigAsync(update);
    }

    /** Applies an OpenAI-compatible provider preset without exposing or replacing the configured key. */
    public static CompletableFuture<AiAgentConfigSnapshot> applyPresetAsync(String preset) {
        return requireService().applyPresetAsync(Objects.requireNonNull(preset, "preset must not be null"));
    }

    /** Returns an immutable chronological snapshot containing at most 30 recent interactions. */
    public static List<AiAgentHistoryEntry> history() {
        return requireService().history();
    }

    /** Returns the last 30 executions, including any provider reasoning content for control-plane display. */
    public static List<AiExecutionResult> getRecentHistory() {
        return requireService().getRecentHistory();
    }

    public static void clearHistory() {
        requireService().clearHistory();
    }

    /** Clears the requested Bot's six-turn memory and its entries in the recent history. */
    public static void clearConversation(BotContext context) {
        requireService().clearConversation(Objects.requireNonNull(context, "context must not be null"));
    }

    private static BotContext resolveBotContext(@Nullable String botName) {
        if (!CoreAPI.isEnabled()) {
            throw new IllegalStateException("sf-core is not enabled");
        }
        var contexts = CoreAPI.botContextManager().allContexts();
        if (botName != null && !botName.isBlank()) {
            for (var context : contexts) {
                if (!context.isClosed() && context.getBotName().equalsIgnoreCase(botName.strip())) {
                    return context;
                }
            }
            throw new IllegalArgumentException("No online Bot matches '" + botName.strip() + "'");
        }
        if (contexts.size() == 1) {
            return contexts.getFirst();
        }
        if (contexts.isEmpty()) {
            throw new IllegalStateException("No online Bot is available; specify a Bot name after one connects");
        }
        throw new IllegalArgumentException("botName is required when multiple Bots are online");
    }

    private static AiAgentService requireService() {
        var current = service;
        if (current == null) {
            throw new IllegalStateException("sf-ai-agent is not enabled");
        }
        return current;
    }
}
