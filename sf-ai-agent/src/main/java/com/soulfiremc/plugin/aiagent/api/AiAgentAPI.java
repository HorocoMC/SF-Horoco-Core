package com.soulfiremc.plugin.aiagent.api;

import com.soulfiremc.plugin.aiagent.config.AiAgentService;
import com.soulfiremc.sfcore.api.context.BotContext;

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
        var current = requireService();
        return current.askAsync(Objects.requireNonNull(context, "context must not be null"), prompt);
    }

    /** Returns a configuration snapshot with the API key masked. */
    public static AiAgentConfigSnapshot configSnapshot() {
        return requireService().configSnapshot();
    }

    /** Persists a validated update on a virtual thread and returns only the masked config snapshot. */
    public static CompletableFuture<AiAgentConfigSnapshot> updateConfigAsync(AiAgentConfigUpdate update) {
        return requireService().updateConfigAsync(Objects.requireNonNull(update, "update must not be null"));
    }

    /** Applies an OpenAI-compatible provider preset without exposing or replacing the configured key. */
    public static CompletableFuture<AiAgentConfigSnapshot> applyPresetAsync(String preset) {
        return requireService().applyPresetAsync(Objects.requireNonNull(preset, "preset must not be null"));
    }

    /** Returns an immutable chronological snapshot containing at most 30 recent interactions. */
    public static List<AiAgentHistoryEntry> history() {
        return requireService().history();
    }

    public static void clearHistory() {
        requireService().clearHistory();
    }

    /** Clears the requested Bot's six-turn memory and its entries in the recent history. */
    public static void clearConversation(BotContext context) {
        requireService().clearConversation(Objects.requireNonNull(context, "context must not be null"));
    }

    private static AiAgentService requireService() {
        var current = service;
        if (current == null) {
            throw new IllegalStateException("sf-ai-agent is not enabled");
        }
        return current;
    }
}
