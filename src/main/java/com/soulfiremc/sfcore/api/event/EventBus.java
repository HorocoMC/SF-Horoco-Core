package com.soulfiremc.sfcore.api.event;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Per-Bot Tick 事件广播总线。
 *
 * <p>{@code CorePlugin} 将 SoulFire 的 {@code BotPostTickEvent} 转发到
 * {@link #dispatchTick(BotConnection)}。总线针对该 Bot 取得隔离 Context，逐一调用监听器；
 * Bot disconnect 状态也在此处做第二道检查，以便没有 Tick listener 时仍能清理过期 Context。</p>
 *
 * <p><strong>Thread-safe：</strong>监听器集合使用 {@link CopyOnWriteArrayList}，注册/注销可以与
 * 多 Bot Tick 并发执行。低频修改时重建 volatile 数组快照，Tick 热路径只做数组读取/索引，
 * 不创建 COW iterator；回调内注销监听器不会影响当前这轮快照。</p>
 *
 * <p>每个监听器应保持非阻塞，并自行保护跨 Bot 共享的可变状态。</p>
 */
public final class EventBus {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventBus.class);
    private static final EventBus INSTANCE = new EventBus();

    /** 写少读多的权威监听器表。 */
    private final CopyOnWriteArrayList<BotTickCallback> tickListeners = new CopyOnWriteArrayList<>();

    /** 仅用于串行化低频注册操作；Tick 分发不获取此锁。 */
    private final Object listenerMutationLock = new Object();

    /**
     * 注册时重建、每 Tick 只读取一次的不可变数组快照，避免高频 COW iterator 分配。
     */
    private volatile BotTickCallback[] listenerSnapshot = new BotTickCallback[0];

    private EventBus() {
    }

    /**
     * 获取单例事件总线。
     *
     * @return 全局唯一实例
     */
    public static EventBus getInstance() {
        return INSTANCE;
    }

    /**
     * 注册 Bot Tick 监听器。相同对象重复注册会被忽略。
     *
     * <p><strong>Thread-safe：</strong>支持与注册、注销和事件分发并发执行。</p>
     *
     * @param callback Tick 回调，不能为 null
     * @throws NullPointerException 若回调为 null
     */
    public void registerTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        synchronized (listenerMutationLock) {
            if (tickListeners.addIfAbsent(callback)) {
                listenerSnapshot = tickListeners.toArray(BotTickCallback[]::new);
            }
        }
    }

    /**
     * 注销 Bot Tick 监听器。
     *
     * <p><strong>Thread-safe：</strong>正在进行的快照分发仍可能调用一次被注销的回调。</p>
     *
     * @param callback 监听器，不能为 null
     * @return 若该监听器已被移除则返回 {@code true}
     * @throws NullPointerException 若监听器为 null
     */
    public boolean unregisterTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        synchronized (listenerMutationLock) {
            var removed = tickListeners.remove(callback);
            if (removed) {
                listenerSnapshot = tickListeners.toArray(BotTickCallback[]::new);
            }
            return removed;
        }
    }

    /**
     * 获取已注册 Tick 监听器数量。
     *
     * @return 监听器数量
     */
    public int tickListenerCount() {
        return tickListeners.size();
    }

    /**
     * 注销所有 Tick 监听器；仅供测试或插件卸载流程使用。
     */
    public void clearTickListeners() {
        synchronized (listenerMutationLock) {
            tickListeners.clear();
            listenerSnapshot = new BotTickCallback[0];
        }
    }

    /**
     * 为指定 Bot 分发一次 Tick，并在回调间隔离异常。
     *
     * <p>Bot 已进入断线流程时，不执行监听器并立即移除其 Context。SoulFire 2.10.10
     * 使用 {@link BotConnection#isDisconnecting()} 表示断线已启动（实际 API 没有通用
     * {@code isConnected()} getter），并另外通过 disconnected/removed 事件完成清理。</p>
     *
     * <p><strong>Thread-safe：</strong>监听器集合可并发修改。listener callback 在 Bot Tick 线程中
     * 同步执行；不同 Bot 的回调可同时运行。</p>
     *
     * @param bot 已完成 Tick 的 Bot；null 输入安全忽略
     */
    public void dispatchTick(BotConnection bot) {
        if (bot == null) {
            return;
        }

        var contextManager = BotContextManager.getInstance();
        if (bot.isDisconnecting()) {
            contextManager.remove(bot);
            return;
        }
        var listeners = listenerSnapshot;
        if (listeners.length == 0) {
            return;
        }

        final BotContext context;
        try {
            context = contextManager.getOrCreate(bot);
        } catch (IllegalStateException disconnectRace) {
            if (bot.isDisconnecting()) {
                contextManager.remove(bot);
                return;
            }
            throw disconnectRace;
        }

        for (var listener : listeners) {
            // 下线事件可能与当前 Tick 并发。停止后续 listener 并清理，不让后续 Bot Tick 重建状态。
            if (context.isClosed() || bot.isDisconnecting()) {
                contextManager.remove(bot);
                return;
            }
            try {
                listener.onTick(context);
            } catch (Throwable throwable) {
                // 隔离插件错误：不能让一个 listener 中断本轮剩余监听器或 Bot Tick。
                LOGGER.error("Error executing tick listener for bot {}", context.getBotName(), throwable);
            }
        }
    }

    /**
     * 单个 Bot 完成 Tick 时调用的回调。
     *
     * <p>回调在线程安全的广播容器中注册，但回调对其捕获状态的并发安全性由实现者负责。</p>
     */
    @FunctionalInterface
    public interface BotTickCallback {
        /**
         * 处理一个 Bot 的 Tick。
         *
         * @param ctx 该 Bot 的活动上下文
         */
        void onTick(BotContext ctx);
    }
}
