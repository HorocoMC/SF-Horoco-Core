package com.soulfiremc.sfcore.api.context;

import com.soulfiremc.server.bot.BotConnection;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 单个假人（Bot）的上下文容器。
 *
 * <p>每个 {@link BotConnection} 对应一个 {@code BotContext}。后续插件（Behavior、AI、集群编队等）
 * 可以通过 {@link #setAttachment(Class, Object)} 把任意组件挂载到某个假人上，
 * 再通过 {@link #getAttachment(Class)} 按类型取回，从而实现上下文隔离：
 * 同一个组件类可以为每个假人保存一份独立状态，互不干扰。</p>
 *
 * <p>线程安全：内部使用 {@link ConcurrentHashMap} 存储挂载组件。
 * SoulFire 中多个假人的 Tick、聊天事件可能在不同线程并发触发，
 * 因此本类的所有方法均为线程安全。</p>
 *
 * <p>注意：{@link ConcurrentHashMap} 不允许 {@code null} 键/值，
 * 因此 {@code type} 与 {@code value} 均不能为空，传入 {@code null} 会抛出
 * {@link NullPointerException}。</p>
 */
public final class BotContext {
    /** 被包装的假人连接。永不为 null。 */
    private final BotConnection connection;

    /**
     * 动态组件挂载表：以组件类型（Class）为键，以组件实例为值。
     * 使用并发哈希表，保证多假人并发环境下的无锁安全访问。
     */
    private final Map<Class<?>, Object> attachments = new ConcurrentHashMap<>();

    /**
     * 创建一个包装指定假人连接的上下文。
     *
     * @param connection 假人连接，不能为 null
     * @throws NullPointerException 若 {@code connection} 为 null
     */
    public BotContext(BotConnection connection) {
        this.connection = Objects.requireNonNull(connection, "connection must not be null");
    }

    /**
     * 获取被包装的假人连接。
     *
     * @return 假人连接，永不为 null
     */
    public BotConnection connection() {
        return connection;
    }

    /**
     * 将一个组件挂载到当前假人上下文上。若同类型组件已存在，则覆盖旧值。
     *
     * @param type  组件类型（键），不能为 null
     * @param value 组件实例（值），不能为 null
     * @param <T>   组件类型
     * @throws NullPointerException 若 {@code type} 或 {@code value} 为 null
     */
    public <T> void setAttachment(Class<T> type, T value) {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(value, "value must not be null");
        attachments.put(type, value);
    }

    /**
     * 按类型取回挂载在当前假人上下文上的组件。
     *
     * @param type 组件类型，不能为 null
     * @param <T>  组件类型
     * @return 挂载的组件实例；若未挂载则返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code type} 为 null
     */
    public <T> Optional<T> getAttachment(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        // ConcurrentHashMap.get 不会返回 null 值（因为不允许存 null），
        // 因此 Optional.ofNullable 是安全的。
        return Optional.ofNullable(type.cast(attachments.get(type)));
    }

    /**
     * 移除指定类型的组件挂载。
     *
     * @param type 组件类型，不能为 null
     * @param <T>  组件类型
     * @return 被移除的组件实例；若不存在则返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code type} 为 null
     */
    public <T> Optional<T> removeAttachment(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        return Optional.ofNullable(type.cast(attachments.remove(type)));
    }

    /**
     * 判断指定类型的组件是否已挂载。
     *
     * @param type 组件类型，不能为 null
     * @return 已挂载返回 {@code true}，否则返回 {@code false}
     * @throws NullPointerException 若 {@code type} 为 null
     */
    public boolean hasAttachment(Class<?> type) {
        Objects.requireNonNull(type, "type must not be null");
        return attachments.containsKey(type);
    }

    /**
     * 清空当前上下文上的全部组件挂载（例如假人断线重连时重置状态）。
     */
    public void clearAttachments() {
        attachments.clear();
    }

    /**
     * 返回当前挂载的组件数量。
     *
     * @return 组件数量
     */
    public int attachmentCount() {
        return attachments.size();
    }
}
