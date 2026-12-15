package com.soulfiremc.sfcore.api.event;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.CoreRuntime;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import net.minecraft.client.multiplayer.ClientLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-Bot Tick broadcaster with immutable hot-path snapshots and per-listener circuit breakers. */
public final class EventBus {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventBus.class);
    private static final EventBus INSTANCE = new EventBus();
    private static final int MAX_CONSECUTIVE_FAILURES = 10;

    private final CopyOnWriteArrayList<ListenerRegistration> tickListeners = new CopyOnWriteArrayList<>();
    private final Object listenerMutationLock = new Object();
    private volatile ListenerRegistration[] listenerSnapshot = new ListenerRegistration[0];

    private EventBus() {
    }

    public static EventBus getInstance() {
        return INSTANCE;
    }

    /** Registers the callback once by object identity. */
    public void registerTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        synchronized (listenerMutationLock) {
            for (var registration : tickListeners) {
                if (registration.callback == callback) {
                    return;
                }
            }
            tickListeners.add(new ListenerRegistration(callback));
            publishSnapshot();
        }
    }

    /** Removes a callback by object identity; an in-progress snapshot may invoke it one last time. */
    public boolean unregisterTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        synchronized (listenerMutationLock) {
            for (var index = 0; index < tickListeners.size(); index++) {
                if (tickListeners.get(index).callback == callback) {
                    tickListeners.remove(index);
                    publishSnapshot();
                    return true;
                }
            }
            return false;
        }
    }

    public int tickListenerCount() {
        return tickListeners.size();
    }

    /** Clears registrations and their failure counters during plugin shutdown. */
    public void clearTickListeners() {
        synchronized (listenerMutationLock) {
            tickListeners.clear();
            listenerSnapshot = new ListenerRegistration[0];
        }
    }

    /** Dispatches one Tick only while the Bot's connection, local player, and client level are ready. */
    public void dispatchTick(BotConnection bot) {
        if (bot == null || !CoreRuntime.isEnabled()) {
            return;
        }

        var contextManager = BotContextManager.getInstance();
        if (bot.isDisconnecting()) {
            contextManager.remove(bot);
            return;
        }

        var listeners = listenerSnapshot;
        if (!isBotReady(bot)) {
            return;
        }

        final BotContext context;
        try {
            if (listeners.length == 0) {
                context = contextManager.get(bot).orElse(null);
                if (context == null) {
                    return;
                }
            } else {
                context = contextManager.getOrCreate(bot);
            }
        } catch (IllegalStateException unavailable) {
            if (bot.isDisconnecting()) {
                contextManager.remove(bot);
            } else {
                LOGGER.debug("Skipping Tick because its BotContext is unavailable for {}", bot.accountName(), unavailable);
            }
            return;
        }

        context.resourceLock().advanceTick();
        context.inventoryLimiter().advanceTick();
        context.taskQueue().drain(context);
        context.inventoryLimiter().tick(context);

        for (var registration : listeners) {
            if (!CoreRuntime.isEnabled()) {
                return;
            }
            if (context.isClosed() || bot.isDisconnecting()) {
                contextManager.remove(bot);
                return;
            }
            if (registration.circuitBroken.get()) {
                continue;
            }

            try {
                registration.callback.onTick(context);
                registration.consecutiveFailures.set(0);
            } catch (Throwable failure) {
                if (failure instanceof VirtualMachineError fatal) {
                    throw fatal;
                }
                if (failure instanceof ThreadDeath fatal) {
                    throw fatal;
                }
                var failures = registration.consecutiveFailures.incrementAndGet();
                if (failures > MAX_CONSECUTIVE_FAILURES) {
                    if (registration.circuitBroken.compareAndSet(false, true)) {
                        LOGGER.warn("Tick listener {} was disabled after {} consecutive failures for bot {}",
                            registration.callback.getClass().getName(), failures, context.getBotName(), failure);
                    }
                } else {
                    LOGGER.error("Tick listener {} failed for bot {} (consecutive failure {})",
                        registration.callback.getClass().getName(), context.getBotName(), failures, failure);
                }
            }
        }
    }

    private static boolean isBotReady(BotConnection bot) {
        try {
            var minecraft = bot.minecraft();
            if (minecraft == null) {
                return false;
            }
            var player = minecraft.player;
            return player != null && !player.isRemoved() && player.level() instanceof ClientLevel;
        } catch (RuntimeException notReady) {
            return false;
        }
    }

    private void publishSnapshot() {
        listenerSnapshot = tickListeners.toArray(ListenerRegistration[]::new);
    }

    @FunctionalInterface
    public interface BotTickCallback {
        void onTick(BotContext context);
    }

    private static final class ListenerRegistration {
        private final BotTickCallback callback;
        private final AtomicInteger consecutiveFailures = new AtomicInteger();
        private final AtomicBoolean circuitBroken = new AtomicBoolean();

        private ListenerRegistration(BotTickCallback callback) {
            this.callback = callback;
        }
    }
}
