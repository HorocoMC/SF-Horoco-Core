package com.soulfiremc.sfcore.api.context;

import com.soulfiremc.server.api.event.bot.BotConnectionRemovedEvent;
import com.soulfiremc.server.api.event.bot.BotDisconnectedEvent;
import com.soulfiremc.server.bot.BotConnection;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 假人上下文单例管理器。
 *
 * <p>维护 {@code BotConnection -> BotContext} 映射，使每个在线 Bot 有独立上下文。SoulFire
 * 2.10.10 在 {@code BotDisconnectedEvent} 和 {@code BotConnectionRemovedEvent} 中触发移除；
 * Tick 路径还会检查真实 API {@link BotConnection#isDisconnecting()} 作为兜底。每个移除操作都会
 * 关闭 Context、运行所有 attachment 清理钩子，并释放其对 BotConnection 的强引用。</p>
 *
 * <p><strong>Thread-safe：</strong>内部使用 {@link ConcurrentHashMap}；同一 Bot 的创建/清理通过
 * {@code compute} 和并发 map 的原子 remove 协调。Bot 断开与创建竞争时，创建方会二次检查状态，
 * 避免离线 Bot 的 Context 留在映射中。</p>
 */
public final class BotContextManager {
    private static final BotContextManager INSTANCE = new BotContextManager();

    /** Bot 连接到其隔离 Context 的全局并发映射。 */
    private final ConcurrentMap<BotConnection, BotContext> contexts = new ConcurrentHashMap<>();

    private BotContextManager() {
    }

    /**
     * 获取唯一的全局管理器实例。
     *
     * @return 单例
     */
    public static BotContextManager getInstance() {
        return INSTANCE;
    }

    /**
     * 获取指定 Bot 的 Context；若当前没有活动 Context 则创建。
     *
     * <p>在插入前后都会读取 SoulFire 的 {@link BotConnection#isDisconnecting()} 状态，
     * 避免与断线事件并发时留下新的孤儿 Context。</p>
     *
     * @param bot Bot 连接，不能为 null
     * @return 该 Bot 的活动 Context
     * @throws NullPointerException     若 {@code bot} 为 null
     * @throws IllegalStateException   若 Bot 已进入断线流程
     */
    public BotContext getOrCreate(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        if (bot.isDisconnecting()) {
            remove(bot);
            throw new IllegalStateException("Cannot create a BotContext for a disconnecting bot");
        }

        var context = contexts.compute(bot, (connection, current) ->
            current == null || current.isClosed() ? new BotContext(connection) : current);

        // disconnect 可能刚好发生在初次检查与 compute 之间。
        if (bot.isDisconnecting()) {
            remove(bot);
            throw new IllegalStateException("Bot disconnected while its BotContext was being created");
        }
        return context;
    }

    /**
     * 查询指定 Bot 的活动 Context，不会创建新实例。
     *
     * @param bot Bot 连接，不能为 null
     * @return 活动 Context；不存在或正在关闭时为空
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public Optional<BotContext> get(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        var context = contexts.get(bot);
        return context == null || context.isClosed() ? Optional.empty() : Optional.of(context);
    }

    /**
     * 从全局映射移除指定 Bot 的 Context，并同步执行其清理流程。
     *
     * <p>幂等：SoulFire 会先后发出 disconnected 与 removed 事件，重复调用只会关闭一次。</p>
     *
     * @param bot Bot 连接，不能为 null
     * @return 被移除的 Context（此时已关闭）；不存在时为空
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public Optional<BotContext> remove(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        var context = contexts.remove(bot);
        if (context == null) {
            return Optional.empty();
        }
        context.close();
        return Optional.of(context);
    }

    /**
     * SoulFire 2.10.10 Bot 断线事件的生命周期入口。可以安全重复调用。
     *
     * @param event 断线事件；null 或缺少连接时安全忽略
     */
    public void onBotDisconnected(BotDisconnectedEvent event) {
        if (event != null && event.connection() != null) {
            remove(event.connection());
        }
    }

    /**
     * SoulFire 已从 InstanceManager 移除 Bot 时的二次清理入口。
     *
     * @param event 连接移除事件；null 或缺少连接时安全忽略
     */
    public void onBotRemoved(BotConnectionRemovedEvent event) {
        if (event != null && event.connection() != null) {
            remove(event.connection());
        }
    }

    /**
     * 返回所有活动 Context 的不可变快照。
     *
     * <p><strong>Thread-safe：</strong>底层 ConcurrentHashMap 的弱一致迭代不会抛并发修改异常；
     * 返回值与后续 map 修改相互独立。</p>
     *
     * @return 活动上下文的不可变快照
     */
    public List<BotContext> allContexts() {
        return contexts.values().stream().filter(context -> !context.isClosed()).toList();
    }

    /**
     * 返回映射中当前活动 Context 的数量。
     *
     * @return Context 数量
     */
    public int size() {
        return (int) contexts.values().stream().filter(context -> !context.isClosed()).count();
    }

    /**
     * 移除并关闭当前可见的全部 Context。
     *
     * <p>主要供测试和插件停止流程使用；运行时每个 Bot 应通过 SoulFire 生命周期事件单独移除。</p>
     */
    public void clear() {
        contexts.forEach((bot, context) -> {
            if (contexts.remove(bot, context)) {
                context.close();
            }
        });
    }
}
