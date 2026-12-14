package com.soulfiremc.sfcore.api.context;

import com.soulfiremc.server.bot.BotConnection;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 假人上下文单例管理器。
 *
 * <p>维护 {@code BotConnection -> BotContext} 的全局映射，保证每个假人连接
 * 在其生命周期内始终对应同一个 {@link BotContext} 实例（上下文隔离的根基）。</p>
 *
 * <p>线程安全：内部使用 {@link ConcurrentHashMap}。
 * {@link #getOrCreate(BotConnection)} 使用 {@code computeIfAbsent} 保证
 * 同一个连接并发调用时只会创建一个上下文。</p>
 *
 * <p>生命周期：假人被移除时（{@code BotConnectionRemovedEvent}），
 * {@code CorePlugin} 会调用 {@link #remove(BotConnection)} 清理映射，
 * 防止已断线假人的上下文长期驻留造成内存泄漏。</p>
 */
public final class BotContextManager {
    /** 全局唯一实例（急切初始化，类加载时创建）。 */
    private static final BotContextManager INSTANCE = new BotContextManager();

    /** 假人连接 -> 上下文映射。 */
    private final ConcurrentMap<BotConnection, BotContext> contexts = new ConcurrentHashMap<>();

    /** 私有构造，强制单例。 */
    private BotContextManager() {
    }

    /**
     * 获取单例实例。
     *
     * @return 全局唯一的 {@code BotContextManager}
     */
    public static BotContextManager getInstance() {
        return INSTANCE;
    }

    /**
     * 获取指定假人的上下文；若不存在则新建并注册后返回。
     * 同一个连接多次调用返回同一个实例。
     *
     * @param bot 假人连接，不能为 null
     * @return 该假人的上下文，永不为 null
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public BotContext getOrCreate(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return contexts.computeIfAbsent(bot, BotContext::new);
    }

    /**
     * 仅查询指定假人的上下文，不创建。
     *
     * @param bot 假人连接，不能为 null
     * @return 已存在的上下文；若不存在返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public Optional<BotContext> get(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return Optional.ofNullable(contexts.get(bot));
    }

    /**
     * 移除指定假人的上下文（假人断线/被移除时调用）。
     *
     * @param bot 假人连接，不能为 null
     * @return 被移除的上下文；若不存在返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public Optional<BotContext> remove(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return Optional.ofNullable(contexts.remove(bot));
    }

    /**
     * 返回当前所有已注册上下文的只读快照视图。
     * 返回的是弱一致性快照，遍历期间的增删不会抛出
     * {@link java.util.ConcurrentModificationException}。
     *
     * @return 上下文集合的不可变快照
     */
    public Collection<BotContext> allContexts() {
        return List.copyOf(contexts.values());
    }

    /**
     * 返回当前已注册的上下文数量。
     *
     * @return 上下文数量
     */
    public int size() {
        return contexts.size();
    }

    /**
     * 清空全部上下文（仅供测试或插件卸载时使用）。
     */
    public void clear() {
        contexts.clear();
    }
}
