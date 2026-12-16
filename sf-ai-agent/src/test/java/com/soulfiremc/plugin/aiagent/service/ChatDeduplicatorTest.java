package com.soulfiremc.plugin.aiagent.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class ChatDeduplicatorTest {
    @Test
    void suppressesSamePairForTwoAndAHalfSecondsAndThenAllowsItAgain() {
        var deduplicator = new ChatDeduplicator();

        assertTrue(deduplicator.tryAcceptAt("Alice", "@ai follow me", 1_000L));
        assertFalse(deduplicator.tryAcceptAt("alice", "@ai follow me", 2_500_000_999L));
        assertTrue(deduplicator.tryAcceptAt("ALICE", "@ai follow me", 2_500_001_000L));
        assertTrue(deduplicator.tryAcceptAt("Bob", "@ai follow me", 2_500_001_001L));
    }

    @Test
    void concurrentClaimsHaveExactlyOneWinner() throws Exception {
        var deduplicator = new ChatDeduplicator();
        var executor = Executors.newFixedThreadPool(32);
        var ready = new CountDownLatch(32);
        var start = new CountDownLatch(1);
        var results = new ArrayList<java.util.concurrent.Future<Boolean>>();
        try {
            for (var index = 0; index < 32; index++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return deduplicator.tryAccept("Alice", "@ai go");
                }));
            }
            ready.await();
            start.countDown();
            var accepted = 0;
            for (var result : results) {
                if (result.get()) {
                    accepted++;
                }
            }
            assertEquals(1, accepted);
        } finally {
            executor.shutdownNow();
        }
    }
}
