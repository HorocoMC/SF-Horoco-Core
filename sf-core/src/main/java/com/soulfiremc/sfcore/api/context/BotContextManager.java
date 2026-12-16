package com.soulfiremc.sfcore.api.context;

import com.soulfiremc.server.api.event.bot.BotConnectionRemovedEvent;
import com.soulfiremc.server.api.event.bot.BotDisconnectedEvent;
import com.soulfiremc.server.bot.BotConnection;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Concurrent BotConnection-to-context registry with lifecycle cleanup and stale-entry sweeping. */
public final class BotContextManager {
    private static final BotContextManager INSTANCE = new BotContextManager();
    private static final long SWEEP_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    private final ConcurrentMap<BotConnection, BotContext> contexts = new ConcurrentHashMap<>();
    private final AtomicLong nextSweepAtNanos = new AtomicLong();
    private final AtomicLong membershipRevision = new AtomicLong();
    private volatile boolean acceptingContexts;

    private BotContextManager() {
    }

    public static BotContextManager getInstance() {
        return INSTANCE;
    }

    /** Internal plugin lifecycle hook; enables creation after all registries are ready. */
    public void start() {
        nextSweepAtNanos.set(0L);
        acceptingContexts = true;
    }

    /** Stops new context creation before closing every currently mapped context. */
    public void stopAndClear() {
        acceptingContexts = false;
        clear();
    }

    /** Atomically returns the active context for a bot, creating it only when absent or closed. */
    public BotContext getOrCreate(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        while (true) {
            ensureAccepting(bot);
            var context = contexts.get(bot);
            if (context == null) {
                var created = new BotContext(bot);
                var existing = contexts.putIfAbsent(bot, created);
                if (existing == null) {
                    membershipRevision.incrementAndGet();
                    context = created;
                } else {
                    context = existing;
                }
            } else if (context.isClosed()) {
                var replacement = new BotContext(bot);
                if (!contexts.replace(bot, context, replacement)) {
                    continue;
                }
                membershipRevision.incrementAndGet();
                context = replacement;
            }

            if (!acceptingContexts) {
                remove(bot);
                throw new IllegalStateException("sf-core stopped while the BotContext was being created");
            }
            if (bot.isDisconnecting()) {
                remove(bot);
                throw new IllegalStateException("Bot disconnected while its BotContext was being created");
            }
            if (!context.isClosed() && contexts.get(bot) == context) {
                return context;
            }
        }
    }

    /** Looks up an active context without creating one. */
    public Optional<BotContext> get(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        if (!acceptingContexts) {
            return Optional.empty();
        }
        if (bot.isDisconnecting()) {
            remove(bot);
            return Optional.empty();
        }
        var context = contexts.get(bot);
        return context == null || context.isClosed() ? Optional.empty() : Optional.of(context);
    }

    /** Removes and closes the context for one bot. Safe to call repeatedly and concurrently. */
    public Optional<BotContext> remove(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        var context = contexts.remove(bot);
        if (context == null) {
            return Optional.empty();
        }
        membershipRevision.incrementAndGet();
        context.close();
        return Optional.of(context);
    }

    public void onBotDisconnected(BotDisconnectedEvent event) {
        if (event != null && event.connection() != null) {
            remove(event.connection());
        }
    }

    public void onBotRemoved(BotConnectionRemovedEvent event) {
        if (event != null && event.connection() != null) {
            remove(event.connection());
        }
    }

    /** Monotonic, allocation-free fingerprint of context additions/removals for slow-path compilers. */
    public long membershipRevision() {
        return membershipRevision.get();
    }

    /** Returns an immutable snapshot of currently active contexts. */
    public List<BotContext> allContexts() {
        var result = new ArrayList<BotContext>();
        for (var context : contexts.values()) {
            if (!context.isClosed()) {
                result.add(context);
            }
        }
        return List.copyOf(result);
    }

    /** Counts active contexts without allocating a Stream or exposing the backing map. */
    public int size() {
        var count = 0;
        for (var context : contexts.values()) {
            if (!context.isClosed()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Checks whether an active Bot with this account name is managed by sf-core.
     *
     * <p>This allocation-light read-only query lets companion plugins protect all managed Bots
     * without copying {@link #allContexts()} on a combat tick.</p>
     */
    public boolean isBotNameOnline(String accountName) {
        if (accountName == null || accountName.isBlank()) {
            return false;
        }
        for (var context : contexts.values()) {
            if (!context.isClosed() && context.botName().equalsIgnoreCase(accountName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes contexts whose Bot is disconnecting or whose context has already been closed.
     * The ConcurrentHashMap traversal is weakly consistent and does not block bot ticks.
     *
     * @return number of map entries removed by this sweep
     */
    public int sweepStaleContexts() {
        var removed = 0;
        for (var entry : contexts.entrySet()) {
            var bot = entry.getKey();
            var context = entry.getValue();
            if ((context.isClosed() || bot.isDisconnecting()) && contexts.remove(bot, context)) {
                context.close();
                removed++;
            }
        }
        if (removed > 0) {
            membershipRevision.incrementAndGet();
        }
        return removed;
    }

    /** Performs at most one full stale-context scan every 30 seconds. Call from the lifecycle sweeper. */
    public int sweepStaleContextsIfDue() {
        if (!acceptingContexts) {
            return 0;
        }
        var now = System.nanoTime();
        while (true) {
            var deadline = nextSweepAtNanos.get();
            if (deadline != 0L && now - deadline < 0L) {
                return 0;
            }
            var nextDeadline = now + SWEEP_INTERVAL_NANOS;
            if (nextDeadline == 0L) {
                nextDeadline = 1L;
            }
            if (nextSweepAtNanos.compareAndSet(deadline, nextDeadline)) {
                return sweepStaleContexts();
            }
        }
    }

    /** Removes and closes all currently visible contexts without stopping the manager. */
    public void clear() {
        var removed = false;
        for (var entry : contexts.entrySet()) {
            var bot = entry.getKey();
            var context = entry.getValue();
            if (contexts.remove(bot, context)) {
                context.close();
                removed = true;
            }
        }
        if (removed) {
            membershipRevision.incrementAndGet();
        }
    }

    private void ensureAccepting(BotConnection bot) {
        if (!acceptingContexts) {
            throw new IllegalStateException("sf-core is not enabled; BotContexts cannot be created");
        }
        if (bot.isDisconnecting()) {
            remove(bot);
            throw new IllegalStateException("Cannot create a BotContext for a disconnecting bot");
        }
    }
}
