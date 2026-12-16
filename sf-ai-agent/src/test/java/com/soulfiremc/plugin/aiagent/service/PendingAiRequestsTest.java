package com.soulfiremc.plugin.aiagent.service;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class PendingAiRequestsTest {
    @Test
    void completesTrackedFuturesWhenBotContextIsDisposed() {
        var requests = new PendingAiRequests();
        var pending = new CompletableFuture<String>();

        assertTrue(requests.track(pending));
        requests.dispose();

        assertTrue(pending.isCompletedExceptionally());
        assertFalse(requests.track(new CompletableFuture<>()));
    }

    @Test
    void forgetsCompletedRequestsBeforeContextDisposal() {
        var requests = new PendingAiRequests();
        var completed = new CompletableFuture<String>();

        assertTrue(requests.track(completed));
        requests.forget(completed);
        requests.dispose();

        assertFalse(completed.isCompletedExceptionally());
    }
}
