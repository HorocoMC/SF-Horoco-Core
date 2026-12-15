package com.soulfiremc.sfcore.api.context;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Per-Bot FIFO for container click operations with a four-tick minimum interval between packets.
 * An active operation may emit at most one click per invocation of {@link #tick(BotContext)}.
 */
public final class GlobalInventoryLimiter {
    public static final int CLICK_INTERVAL_TICKS = 4;

    private static final Logger LOGGER = LoggerFactory.getLogger(GlobalInventoryLimiter.class);

    private final ConcurrentLinkedQueue<InventoryClickOperation> pending = new ConcurrentLinkedQueue<>();
    private volatile InventoryClickOperation activeOperation;
    private volatile int cooldownTicksRemaining;
    private volatile boolean closed;

    /**
     * Reserves this Bot's next container-click window. A successful call consumes the cooldown
     * immediately and must be followed by exactly one container-input click on the Bot tick thread.
     */
    synchronized boolean canPerformInventoryClick() {
        if (closed || cooldownTicksRemaining > 0) {
            return false;
        }
        cooldownTicksRemaining = CLICK_INTERVAL_TICKS;
        return true;
    }

    /** Queues one multi-tick operation; only the FIFO head is advanced each Bot tick. */
    public synchronized boolean enqueue(InventoryClickOperation operation) {
        Objects.requireNonNull(operation, "operation must not be null");
        return !closed && pending.offer(operation);
    }

    /** Decrements the click timer once at the beginning of each ready Bot tick. */
    public synchronized void advanceTick() {
        var remaining = cooldownTicksRemaining;
        if (remaining > 0) {
            cooldownTicksRemaining = remaining - 1;
        }
    }

    /** Advances no more than one operation step; called before plugin tick listeners. */
    public synchronized void tick(BotContext context) {
        if (closed || context == null || context.isClosed()) {
            return;
        }
        var operation = activeOperation;
        if (operation == null) {
            operation = pending.poll();
            activeOperation = operation;
        }
        if (operation == null) {
            return;
        }

        final boolean complete;
        try {
            complete = operation.tick(context);
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError fatal) {
                throw fatal;
            }
            if (failure instanceof ThreadDeath fatal) {
                throw fatal;
            }
            final boolean continueRecovery;
            try {
                continueRecovery = operation.onFailure(context, failure);
            } catch (Throwable cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
                activeOperation = null;
                LOGGER.error("Queued inventory operation {} failed for bot {}",
                    operation.description(), context.getBotName(), failure);
                return;
            }
            LOGGER.error("Queued inventory operation {} failed for bot {}",
                operation.description(), context.getBotName(), failure);
            if (!continueRecovery) {
                activeOperation = null;
            }
            return;
        }
        if (complete && activeOperation == operation) {
            activeOperation = null;
        }
    }

    public boolean isBusy() {
        return activeOperation != null || !pending.isEmpty();
    }

    public int cooldownTicksRemaining() {
        return cooldownTicksRemaining;
    }

    /** Drops pending packet operations when the BotContext closes. */
    synchronized void close() {
        closed = true;
        pending.clear();
        activeOperation = null;
        cooldownTicksRemaining = 0;
    }

    /** A tick-stepped, Bot-thread-only container operation. */
    public interface InventoryClickOperation {
        /** @return true when this operation has completed and can leave the FIFO head. */
        boolean tick(BotContext context);

        /**
         * Releases operation-specific state after an uncaught failure.
         *
         * @return true only when the operation retains the FIFO head to finish safe recovery
         */
        default boolean onFailure(BotContext context, Throwable failure) {
            return false;
        }

        /** Human-readable name used only when an operation fails. */
        default String description() {
            return getClass().getSimpleName();
        }
    }
}
