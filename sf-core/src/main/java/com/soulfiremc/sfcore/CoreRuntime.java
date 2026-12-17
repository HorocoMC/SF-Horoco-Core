package com.soulfiremc.sfcore;

import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import com.soulfiremc.sfcore.api.event.EventBus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Internal lifecycle coordinator shared by the plugin entry point and the public facade. */
public final class CoreRuntime {
    private static final Logger LOGGER = LoggerFactory.getLogger(CoreRuntime.class);
    private static final long CONTEXT_SWEEP_SECONDS = 30L;

    private enum State {
        DISABLED,
        STARTING,
        ENABLED,
        STOPPING
    }

    private static final AtomicBoolean API_AVAILABLE = new AtomicBoolean();

    private static volatile State state = State.DISABLED;
    private static volatile ScheduledExecutorService contextSweeper;

    private CoreRuntime() {
    }

    /** Returns whether sf-core initialized its API foundation and accepts API calls. */
    public static boolean isInitialized() {
        return API_AVAILABLE.get();
    }

    /** Backward-compatible alias for {@link #isInitialized()}. */
    public static boolean isEnabled() {
        return isInitialized();
    }

    /** Initializes the shared API foundation during onLoad, before any plugin onEnable hook. */
    static synchronized void initialize() {
        if (state == State.ENABLED) {
            return;
        }
        if (state != State.DISABLED) {
            throw new IllegalStateException("sf-core is already changing lifecycle state: " + state);
        }

        API_AVAILABLE.set(false);
        state = State.STARTING;
        try {
            BotContextManager.getInstance().start();
            CommandManager.getInstance().restoreBuiltInCommands();
            EventBus.getInstance().clearTickListeners();
            startContextSweeper();
            state = State.ENABLED;
            API_AVAILABLE.set(true);
            LOGGER.info("sf-core API initialized during plugin load");
        } catch (RuntimeException | Error failure) {
            API_AVAILABLE.set(false);
            state = State.STOPPING;
            cleanupRegistriesAndContexts();
            state = State.DISABLED;
            throw failure;
        }
    }

    /** Rechecks initialization from onEnable; this is a no-op after the onLoad initialization. */
    static synchronized void enable() {
        initialize();
    }

    /** Called only by {@link CorePlugin} from SoulFire's plugin lifecycle. */
    static synchronized void disable() {
        API_AVAILABLE.set(false);
        if (state == State.STOPPING) {
            return;
        }
        state = State.STOPPING;
        cleanupRegistriesAndContexts();
        state = State.DISABLED;
        LOGGER.info("sf-core runtime disabled");
    }

    private static void startContextSweeper() {
        ThreadFactory factory = runnable -> {
            var thread = new Thread(runnable, "sf-core-context-sweeper");
            thread.setDaemon(true);
            return thread;
        };
        var executor = Executors.newSingleThreadScheduledExecutor(factory);
        contextSweeper = executor;
        executor.scheduleWithFixedDelay(() -> {
            try {
                BotContextManager.getInstance().sweepStaleContextsIfDue();
            } catch (Throwable failure) {
                // A periodic-task exception would otherwise cancel all future scheduled executions.
                LOGGER.error("Failed to sweep stale sf-core BotContexts", failure);
            }
        }, CONTEXT_SWEEP_SECONDS, CONTEXT_SWEEP_SECONDS, TimeUnit.SECONDS);
    }

    private static void cleanupRegistriesAndContexts() {
        var executor = contextSweeper;
        contextSweeper = null;
        if (executor != null) {
            runCleanup("context sweeper", () -> {
                executor.shutdownNow();
                try {
                    if (!executor.awaitTermination(5L, TimeUnit.SECONDS)) {
                        LOGGER.warn("sf-core context sweeper did not terminate within five seconds");
                    }
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
        }
        runCleanup("tick listeners", EventBus.getInstance()::clearTickListeners);
        runCleanup("command registry", CommandManager.getInstance()::clearCommands);
        runCleanup("bot contexts", BotContextManager.getInstance()::stopAndClear);
    }

    private static void runCleanup(String resource, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (Throwable failure) {
            LOGGER.error("Failed to clear sf-core {} during shutdown", resource, failure);
        }
    }
}
