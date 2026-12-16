package com.soulfiremc.plugin.aiagent.service;

import com.soulfiremc.sfcore.api.context.DisposableAttachment;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/** Completes AI futures when their owning BotContext is removed before queued work can run. */
public final class PendingAiRequests implements DisposableAttachment {
    private final Set<CompletableFuture<?>> pending = new HashSet<>();
    private boolean disposed;

    public synchronized boolean track(CompletableFuture<?> future) {
        Objects.requireNonNull(future, "future must not be null");
        if (disposed) {
            return false;
        }
        pending.add(future);
        return true;
    }

    public synchronized void forget(CompletableFuture<?> future) {
        if (future != null) {
            pending.remove(future);
        }
    }

    @Override
    public void dispose() {
        final List<CompletableFuture<?>> abandoned;
        synchronized (this) {
            if (disposed) {
                return;
            }
            disposed = true;
            abandoned = new ArrayList<>(pending);
            pending.clear();
        }
        var failure = new IllegalStateException("Bot context closed before the AI request completed");
        for (var future : abandoned) {
            future.completeExceptionally(failure);
        }
    }
}
