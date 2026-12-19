package com.soulfiremc.sfcore.api.context;

import com.soulfiremc.server.bot.BotConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 单个假人（Bot）的线程安全上下文容器。
 *
 * <p>每个 {@link BotConnection} 在在线生命周期内对应一个上下文。Behavior、AI、集群编队等
 * 插件可用 {@link #setAttachment(Class, Object)} 挂载本 Bot 专属状态；同一 attachment 类型
 * 在其他 Bot 上有独立实例，因此状态不会串线。</p>
 *
 * <p><strong>Thread-safe：</strong>attachment 表使用 {@link ConcurrentHashMap}；生命周期转换和
 * attachment 增删由内部锁串行化。返回的 attachment 对象本身的线程安全性由其实现者负责。
 * Bot 断开时，管理器会调用 {@link #close()}，执行 attachment 清理钩子、清空引用并释放
 * 本上下文对 {@link BotConnection} 的强引用。</p>
 */
public final class BotContext implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(BotContext.class);

    /** 仅用于 attachment 修改与关闭的短临界区；绝不在持锁时运行用户清理代码。 */
    private final Object lifecycleLock = new Object();

    /** 类型 -> attachment 实例。并发读取使用 CHM；写入另外经过生命周期锁保护。 */
    private final Map<Class<?>, Object> attachments = new ConcurrentHashMap<>();

    /** 只保留轻量名字，Bot 下线后仍可安全记录日志。 */
    private final String botName;

    /** Per-Bot action leases, advanced once before each registered Tick listener runs. */
    private final BotResourceLock resourceLock = new BotResourceLock();

    /** Per-Bot tick clock used to stagger expensive checks across the active Bot roster. */
    private final TickScheduler tickScheduler;

    /** Cross-plugin inventory click pacing and serialized multi-tick menu transactions. */
    private final GlobalInventoryLimiter inventoryLimiter = new GlobalInventoryLimiter();

    /** External command/network work is serialized onto this Bot's tick thread. */
    private final BotTaskQueue taskQueue = new BotTaskQueue();

    /** Per-thread output route active only while a command is synchronously executing. */
    private final ThreadLocal<Consumer<String>> commandOutput = new ThreadLocal<>();

    /** 关闭后置空，避免被外部暂存的 Context 间接持有 Minecraft / LocalPlayer / ClientLevel。 */
    private volatile BotConnection connection;

    /** 生命周期关闭标记，volatile 供 Tick 与断线线程快速读取。 */
    private volatile boolean closed;

    /**
     * 创建指定假人的上下文。
     *
     * @param connection 所属 Bot 连接，不能为 null
     * @throws NullPointerException 若连接为 null
     */
    public BotContext(BotConnection connection) {
        var checkedConnection = Objects.requireNonNull(connection, "connection must not be null");
        this.connection = checkedConnection;
        this.botName = Objects.requireNonNullElse(checkedConnection.accountName(), "<unknown>");
        this.tickScheduler = new TickScheduler(botName);
    }

    /** Lightweight constructor for package-local lifecycle and queue tests; not used by production code. */
    BotContext(String botName) {
        this.connection = null;
        this.botName = Objects.requireNonNullElse(botName, "<unknown>");
        this.tickScheduler = new TickScheduler(this.botName);
    }

    /**
     * 获取所属 Bot 连接。
     *
     * @return 活动上下文的连接
     * @throws IllegalStateException 上下文关闭后不再持有连接
     */
    public BotConnection connection() {
        var current = connection;
        if (current == null) {
            throw new IllegalStateException("BotContext for " + botName + " is closed");
        }
        return current;
    }

    /**
     * 获取 Bot 的账号名称快照。此字符串在 Context 关闭后仍可读取。
     *
     * @return Bot 名称；若 SoulFire 未提供名称则为 {@code <unknown>}
     */
    public String getBotName() {
        return botName;
    }

    /**
     * 获取 Bot 名称的轻量别名。
     *
     * @return Bot 名称快照
     */
    public String botName() {
        return botName;
    }

    /** Returns the per-Bot action-resource arbiter. */
    public BotResourceLock resourceLock() {
        return resourceLock;
    }

    /** Returns the per-Bot tick clock used to stagger high-cost periodic checks. */
    public TickScheduler tickScheduler() {
        return tickScheduler;
    }

    /** Returns the shared four-tick container-click limiter for all companion plugins. */
    public GlobalInventoryLimiter inventoryLimiter() {
        return inventoryLimiter;
    }

    /** Reserves the next globally paced container-click slot for this Bot. */
    boolean canPerformInventoryClick() {
        return !closed && inventoryLimiter.canPerformInventoryClick();
    }

    /** Returns the queue used to serialize external work onto the Bot tick thread. */
    public BotTaskQueue taskQueue() {
        return taskQueue;
    }

    /** Enqueues external work for the next Bot tick. */
    public boolean enqueueTask(Consumer<BotContext> task) {
        return !closed && taskQueue.enqueue(task);
    }

    /**
     * Returns the command-output route active on the current thread, or {@code null} when a command
     * is not being executed on behalf of an external console caller. Async commands should capture
     * this value before leaving the current call stack.
     */
    public Consumer<String> commandOutput() {
        return commandOutput.get();
    }

    /** Runs one command with an output route and restores any enclosing route afterwards. */
    public void runWithCommandOutput(Consumer<String> output, Runnable action) {
        Objects.requireNonNull(output, "output must not be null");
        Objects.requireNonNull(action, "action must not be null");
        var previous = commandOutput.get();
        commandOutput.set(output);
        try {
            action.run();
        } finally {
            if (previous == null) {
                commandOutput.remove();
            } else {
                commandOutput.set(previous);
            }
        }
    }

    /** Sends a command reply to the active external caller, or to this Bot's game chat otherwise. */
    public void sendCommandOutput(String message) {
        Objects.requireNonNull(message, "message must not be null");
        var output = commandOutput.get();
        if (output != null) {
            output.accept(message);
        } else {
            connection().sendChatMessage(message);
        }
    }

    /**
     * 检查此上下文是否已经开始关闭。
     *
     * @return 已关闭返回 {@code true}
     */
    public boolean isClosed() {
        return closed;
    }

    /**
     * 把组件挂载到此 Bot 上；若同类型组件已存在则替换并清理旧实例。
     *
     * <p><strong>Thread-safe：</strong>方法与关闭过程串行化。Attachment 不得在 Context 间共享；
     * 被替换的旧实例若实现清理协议，会在本方法返回前收到清理回调。</p>
     *
     * @param type  组件类型，不能为 null
     * @param value 组件实例，不能为 null
     * @param <T>   组件类型
     * @throws NullPointerException     若类型或组件为 null
     * @throws IllegalStateException    若此上下文已关闭
     * @throws ClassCastException       若通过原始类型调用时实例与类键不匹配
     */
    public <T> void setAttachment(Class<T> type, T value) {
        Objects.requireNonNull(type, "type must not be null");
        var checkedValue = type.cast(Objects.requireNonNull(value, "value must not be null"));
        Object replaced;
        synchronized (lifecycleLock) {
            ensureOpen();
            replaced = attachments.put(type, checkedValue);
            if (replaced == checkedValue || isStillAttachedByIdentity(replaced)) {
                replaced = null;
            }
        }
        if (replaced != null) {
            detach(replaced);
        }
    }

    /**
     * 按类型读取 attachment。
     *
     * <p><strong>Thread-safe：</strong>Map 查找安全；若 Bot 同时下线，调用方可能拿到刚被清理的
     * attachment，需以其自身生命周期状态为准。成功结果会包装为 Optional；每 Tick 请优先使用
     * {@link #getAttachmentOrNull(Class)} 避免 Optional 分配。</p>
     *
     * @param type 组件类型，不能为 null
     * @param <T>  组件类型
     * @return 组件实例；不存在或 Context 已关闭时返回空
     * @throws NullPointerException 若类型为 null
     */
    public <T> Optional<T> getAttachment(Class<T> type) {
        return Optional.ofNullable(getAttachmentOrNull(type));
    }

    /**
     * 获取 attachment 的零 Optional 分配版本，适用于每 Tick 热路径。
     *
     * <p><strong>Thread-safe：</strong>底层读取来自 ConcurrentHashMap。Context 关闭后返回 null。</p>
     *
     * @param type 组件类型，不能为 null
     * @param <T> 组件类型
     * @return attachment 实例；不存在或 Context 已关闭时返回 null
     */
    public <T> T getAttachmentOrNull(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        if (closed) {
            return null;
        }
        return type.cast(attachments.get(type));
    }

    /**
     * 移除指定 attachment，并执行它的清理钩子（若存在）。
     *
     * <p><strong>Thread-safe：</strong>与其它修改及 close 操作串行化。</p>
     *
     * @param type 组件类型，不能为 null
     * @param <T>  组件类型
     * @return 被移除的实例；不存在时为空
     * @throws NullPointerException 若类型为 null
     */
    public <T> Optional<T> removeAttachment(Class<T> type) {
        Objects.requireNonNull(type, "type must not be null");
        Object removed;
        boolean shouldDetach;
        synchronized (lifecycleLock) {
            removed = attachments.remove(type);
            shouldDetach = removed != null && !isStillAttachedByIdentity(removed);
        }
        if (shouldDetach) {
            detach(removed);
        }
        return Optional.ofNullable(type.cast(removed));
    }

    /**
     * 检查指定类型的 attachment 是否存在。
     *
     * @param type 组件类型，不能为 null
     * @return 存在且上下文未关闭时返回 {@code true}
     * @throws NullPointerException 若类型为 null
     */
    public boolean hasAttachment(Class<?> type) {
        Objects.requireNonNull(type, "type must not be null");
        return !closed && attachments.containsKey(type);
    }

    /**
     * 移除并清理所有 attachment，但保持 Context 处于活动状态。
     *
     * <p><strong>Thread-safe：</strong>清空操作与 attachment 写入串行化；用户清理钩子在锁外运行。</p>
     */
    public void clearAttachments() {
        Object[] snapshot;
        synchronized (lifecycleLock) {
            snapshot = attachments.values().toArray();
            attachments.clear();
        }
        detachAll(snapshot);
    }

    /**
     * 返回当前挂载的 attachment 数量。
     *
     * @return 若上下文已关闭则为 0
     */
    public int attachmentCount() {
        return closed ? 0 : attachments.size();
    }

    /**
     * 关闭上下文、清理全部 attachment，并释放对 BotConnection 的引用。
     *
     * <p><strong>Thread-safe, idempotent：</strong>并发或重复调用只会执行一次清理。每个不同对象
     * identity 最多调用一次清理钩子；{@link BotContextAttachment}、{@link DisposableAttachment}
     * 或 {@link AutoCloseable} 附件会被释放。单个钩子失败会记录日志并继续清理其余 attachment。</p>
     */
    @Override
    public void close() {
        Object[] snapshot;
        synchronized (lifecycleLock) {
            if (closed) {
                return;
            }
            closed = true;
            snapshot = attachments.values().toArray();
            attachments.clear();
        }
        taskQueue.close();
        inventoryLimiter.close();
        try {
            detachAll(snapshot);
        } finally {
            resourceLock.clear();
            // 即使某个插件清理钩子失败，也确保被外部暂存的 Context 不再钉住 Minecraft 实例。
            connection = null;
        }
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("BotContext for " + botName + " is closed");
        }
    }

    /** 调用方持有 lifecycleLock 时按 identity 判断实例是否仍挂在其他类型键下。 */
    private boolean isStillAttachedByIdentity(Object candidate) {
        if (candidate == null) {
            return false;
        }
        for (var attachment : attachments.values()) {
            if (attachment == candidate) {
                return true;
            }
        }
        return false;
    }

    /** 以 identity 去重；同一对象不能因为注册在多个类型键下而被 close 多次。 */
    private void detachAll(Object[] snapshot) {
        var seen = new IdentityHashMap<Object, Boolean>(snapshot.length);
        for (var attachment : snapshot) {
            if (attachment != null && seen.put(attachment, Boolean.TRUE) == null) {
                detach(attachment);
            }
        }
    }

    /** 调用单个 attachment 的优先生命周期钩子；隔离其异常。 */
    private void detach(Object attachment) {
        try {
            switch (attachment) {
                case BotContextAttachment lifecycle -> lifecycle.onDetach(this);
                case DisposableAttachment disposable -> disposable.dispose();
                case AutoCloseable closeable -> closeable.close();
                default -> {
                    // 普通 POJO 无需额外清理。
                }
            }
        } catch (Throwable throwable) {
            LOGGER.error("Failed to clean attachment {} for bot {}", attachment.getClass().getName(), botName, throwable);
        }
    }
}
