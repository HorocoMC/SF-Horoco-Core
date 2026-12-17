package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTaskQueueTest {
    @Test
    void drainsFifoOnTheBotTickAndDefersNewWorkToTheNextBatch() {
        var queue = new BotTaskQueue();
        var results = new java.util.ArrayList<Integer>();
        try (var context = new BotContext("QueueTestBot")) {
            assertTrue(queue.enqueue(tickContext -> {
                assertEquals(context, tickContext);
                results.add(1);
                assertTrue(queue.enqueue(ignored -> results.add(3)));
            }));
            assertTrue(queue.enqueue(ignored -> results.add(2)));

            assertEquals(2, queue.drain(context));
            assertEquals(java.util.List.of(1, 2), results);
            assertEquals(1, queue.pendingTaskCount());
            assertEquals(1, queue.drain(context));
            assertEquals(java.util.List.of(1, 2, 3), results);
        }
    }

    @Test
    void boundsWorkToOneTickAndCloseDropsQueuedWork() {
        var queue = new BotTaskQueue();
        var executed = new java.util.concurrent.atomic.AtomicInteger();
        try (var context = new BotContext("QueueTestBot")) {
            for (var index = 0; index < BotTaskQueue.MAX_TASKS_PER_TICK + 10; index++) {
                assertTrue(queue.enqueue(ignored -> executed.incrementAndGet()));
            }

            assertEquals(BotTaskQueue.MAX_TASKS_PER_TICK, queue.drain(context));
            assertEquals(10, queue.pendingTaskCount());
            assertEquals(BotTaskQueue.MAX_TASKS_PER_TICK, executed.get());

            queue.close();
            assertEquals(0, queue.pendingTaskCount());
            assertFalse(queue.enqueue(ignored -> { }));
        }
    }
}
