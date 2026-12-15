package com.soulfiremc.sfcore.api.context;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/** Thread-safe FIFO of work that must run on the owning Bot's tick thread. */
public final class BotTaskQueue {
    public static final int MAX_TASKS_PER_TICK = 256;

    private static final Logger LOGGER = LoggerFactory.getLogger(BotTaskQueue.class);

    private final ConcurrentLinkedQueue<Consumer<BotContext>> tasks = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;
    private int pendingTasks;
    private boolean draining;

    /** Enqueues work from any thread. Returns false after this queue has been closed. */
    public synchronized boolean enqueue(Consumer<BotContext> task) {
        if (task == null || closed) {
            return false;
        }
        if (!tasks.offer(task)) {
            return false;
        }
        pendingTasks++;
        return true;
    }

    /** Runs the tasks present at the start of this bounded drain on the Bot tick thread. */
    public int drain(BotContext context) {
        if (context == null || context.isClosed()) {
            return 0;
        }

        final int batchSize;
        synchronized (this) {
            if (closed || draining) {
                return 0;
            }
            draining = true;
            batchSize = Math.min(pendingTasks, MAX_TASKS_PER_TICK);
        }

        var drained = 0;
        try {
            for (var index = 0; index < batchSize; index++) {
                if (context.isClosed() || closed) {
                    break;
                }
                final Consumer<BotContext> task;
                synchronized (this) {
                    if (closed) {
                        break;
                    }
                    task = tasks.poll();
                    if (task == null) {
                        break;
                    }
                    pendingTasks--;
                }
                drained++;
                try {
                    if (!context.isClosed() && !closed) {
                        task.accept(context);
                    }
                } catch (Throwable failure) {
                    if (failure instanceof VirtualMachineError fatal) {
                        throw fatal;
                    }
                    if (failure instanceof ThreadDeath fatal) {
                        throw fatal;
                    }
                    LOGGER.error("Queued Bot task failed for bot {}", context.getBotName(), failure);
                }
            }
            return drained;
        } finally {
            synchronized (this) {
                draining = false;
            }
        }
    }

    public synchronized int pendingTaskCount() {
        return pendingTasks;
    }

    /** Drops queued captures during BotContext shutdown. */
    synchronized void close() {
        closed = true;
        tasks.clear();
        pendingTasks = 0;
    }
}
