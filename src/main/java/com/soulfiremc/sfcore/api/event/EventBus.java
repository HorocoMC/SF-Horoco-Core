package com.soulfiremc.sfcore.api.event;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Tick 事件广播总线。
 *
 * <p>后续插件通过 {@link #registerTickListener(BotTickCallback)} 订阅假人 Tick，
 * 每当任意假人完成一 Tick，{@code CorePlugin} 监听 SoulFire 的
 * {@code BotPostTickEvent} 并调用 {@link #dispatchTick(BotConnection)}，
 * 总线会为该假人解析 {@link BotContext} 后依次触发全部已注册回调。</p>
 *
 * <p>线程安全：监听器列表使用 {@link CopyOnWriteArrayList}，
 * 注册/注销与分发可并发进行；分发时遍历的是快照，
 * 监听器在回调中注销自身也不会影响本次分发。</p>
 *
 * <p>故障隔离：单个回调抛出的异常会被捕获并记录日志，
 * 不会中断其余回调或假人 Tick 循环。</p>
 */
public final class EventBus {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventBus.class);

    /** 全局唯一实例（急切初始化）。 */
    private static final EventBus INSTANCE = new EventBus();

    /** 已注册的 Tick 回调（写时复制，读多写少场景最优）。 */
    private final CopyOnWriteArrayList<BotTickCallback> tickListeners = new CopyOnWriteArrayList<>();

    /** 私有构造，强制单例。 */
    private EventBus() {
    }

    /**
     * 获取单例实例。
     *
     * @return 全局唯一的 {@code EventBus}
     */
    public static EventBus getInstance() {
        return INSTANCE;
    }

    /**
     * 注册一个假人 Tick 回调。重复注册同一实例会被忽略（避免重复触发）。
     *
     * @param callback 回调实现，不能为 null
     * @throws NullPointerException 若 {@code callback} 为 null
     */
    public void registerTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        tickListeners.addIfAbsent(callback);
    }

    /**
     * 注销一个假人 Tick 回调。
     *
     * @param callback 回调实现，不能为 null
     * @return 若该回调曾被注册并已移除返回 {@code true}，否则返回 {@code false}
     * @throws NullPointerException 若 {@code callback} 为 null
     */
    public boolean unregisterTickListener(BotTickCallback callback) {
        Objects.requireNonNull(callback, "callback must not be null");
        return tickListeners.remove(callback);
    }

    /**
     * 返回当前已注册的 Tick 回调数量。
     *
     * @return 回调数量
     */
    public int tickListenerCount() {
        return tickListeners.size();
    }

    /**
     * 清空全部 Tick 回调（仅供测试或插件卸载时使用）。
     */
    public void clearTickListeners() {
        tickListeners.clear();
    }

    /**
     * 为指定假人分发一次 Tick：解析其 {@link BotContext} 后依次触发全部回调。
     *
     * <p>本方法由 {@code CorePlugin} 在 SoulFire 的 {@code BotPostTickEvent}
     * 中调用，即每个在线假人每 Tick 触发一次。{@code bot} 为 null 时静默跳过。</p>
     *
     * @param bot 完成 Tick 的假人连接，可为 null
     */
    public void dispatchTick(BotConnection bot) {
        if (bot == null || tickListeners.isEmpty()) {
            return;
        }
        var ctx = BotContextManager.getInstance().getOrCreate(bot);
        for (var listener : tickListeners) {
            try {
                listener.onTick(ctx);
            } catch (Throwable t) {
                // 故障隔离：单个监听器的异常不能中断其余监听器与假人 Tick。
                LOGGER.error("sf-core tick listener {} failed for bot {}", listener, bot.accountName(), t);
            }
        }
    }

    /**
     * 假人 Tick 回调接口，供后续插件订阅。
     *
     * <p>在每个假人的 Tick 中被调用，入参为该假人的 {@link BotContext}，
     * 可通过 {@link BotContext#getAttachment(Class)} 读取本插件挂载的组件状态。</p>
     */
    @FunctionalInterface
    public interface BotTickCallback {
        /**
         * 假人 Tick 时触发。
         *
         * @param ctx 触发 Tick 的假人上下文，永不为 null
         */
        void onTick(BotContext ctx);
    }
}
