package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotTaskQueueTest {
    @Test
    void closeDropsQueuedWorkAndRejectsFurtherEnqueue() {
        var queue = new BotTaskQueue();

        assertTrue(queue.enqueue(context -> { }));
        assertEquals(1, queue.pendingTaskCount());
        assertEquals(0, queue.drain(null));

        queue.close();

        assertEquals(0, queue.pendingTaskCount());
        assertFalse(queue.enqueue(context -> { }));
    }
}
