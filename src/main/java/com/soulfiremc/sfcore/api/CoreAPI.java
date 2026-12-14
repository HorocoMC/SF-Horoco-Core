package com.soulfiremc.sfcore.api;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import com.soulfiremc.sfcore.api.event.EventBus;

import java.util.Objects;
import java.util.Optional;

/**
 * sf-core 统一外观（Facade）类。
 *
 * <p>后续插件（Behavior、AI、集群编队等）只需依赖本类即可使用 sf-core 的全部能力，
 * 无需直接持有 {@link BotContextManager}、{@link CommandManager}、{@link EventBus}
 * 单例：</p>
 * <ul>
 *   <li>上下文隔离：{@link #getBotContext(BotConnection)}；</li>
 *   <li>命令总线：{@link #registerCommand(ISubCommand)}、{@link #handleInput(BotConnection, String)}；</li>
 *   <li>Tick 广播：{@link #registerTickListener(EventBus.BotTickCallback)}。</li>
 * </ul>
 *
 * <p>本类全部为静态方法，线程安全（底层单例均为并发安全实现）。</p>
 */
public final class CoreAPI {
    /** 外观类，禁止实例化。 */
    private CoreAPI() {
    }

    /**
     * 获取指定假人的上下文；若不存在则新建并注册后返回。
     *
     * @param bot 假人连接，不能为 null
     * @return 该假人的活动上下文
     * @throws NullPointerException   若 {@code bot} 为 null
     * @throws IllegalStateException 若 Bot 已进入断线流程
     */
    public static BotContext getBotContext(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return BotContextManager.getInstance().getOrCreate(bot);
    }

    /**
     * 主动移除指定 Bot 的上下文并执行其 attachment 清理钩子。
     *
     * <p><strong>Thread-safe：</strong>可与 Bot Tick、命令和 SoulFire 断线事件并发调用；实际清理
     * 幂等地由 {@link BotContext#close()} 完成。</p>
     *
     * @param bot Bot 连接，不能为 null
     * @return 被移除且已关闭的 Context；不存在时为空
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public static Optional<BotContext> removeBotContext(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return BotContextManager.getInstance().remove(bot);
    }

    /**
     * 仅查询指定假人的上下文，不创建。
     *
     * @param bot 假人连接，不能为 null
     * @return 已存在的上下文；若不存在返回 {@link Optional#empty()}
     * @throws NullPointerException 若 {@code bot} 为 null
     */
    public static Optional<BotContext> findBotContext(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return BotContextManager.getInstance().get(bot);
    }

    /**
     * 注册一个聊天子命令（如 {@code #follow}）。
     *
     * @param cmd 子命令实现，不能为 null
     * @throws NullPointerException 若 {@code cmd} 为 null
     */
    public static void registerCommand(ISubCommand cmd) {
        CommandManager.getInstance().registerCommand(cmd);
    }

    /**
     * 注销指定名称的子命令。
     *
     * @param name 命令名（不区分大小写），不能为 null
     * @return 被注销的命令；若不存在返回 {@link Optional#empty()}
     */
    public static Optional<ISubCommand> unregisterCommand(String name) {
        return CommandManager.getInstance().unregisterCommand(name);
    }

    /**
     * 处理假人收到的一段原始聊天消息（命令前缀判定、参数切分与分发）。
     *
     * @param bot        收到消息的假人连接，可为 null
     * @param rawMessage 原始聊天文本，可为 null
     * @return 若消息被识别为命令并分发返回 {@code true}，否则返回 {@code false}
     */
    public static boolean handleInput(BotConnection bot, String rawMessage) {
        return CommandManager.getInstance().handleInput(bot, rawMessage);
    }

    /**
     * 注册一个假人 Tick 回调（每个在线假人每 Tick 触发一次）。
     *
     * @param callback 回调实现，不能为 null
     * @throws NullPointerException 若 {@code callback} 为 null
     */
    public static void registerTickListener(EventBus.BotTickCallback callback) {
        EventBus.getInstance().registerTickListener(callback);
    }

    /**
     * 注销一个假人 Tick 回调。
     *
     * @param callback 回调实现，不能为 null
     * @return 若该回调曾被注册并已移除返回 {@code true}，否则返回 {@code false}
     */
    public static boolean unregisterTickListener(EventBus.BotTickCallback callback) {
        return EventBus.getInstance().unregisterTickListener(callback);
    }

    /**
     * 获取命令管理器单例（高级用法；一般插件使用本类的静态方法即可）。
     *
     * @return {@link CommandManager} 单例
     */
    public static CommandManager commandManager() {
        return CommandManager.getInstance();
    }

    /**
     * 获取 Tick 事件总线单例（高级用法）。
     *
     * @return {@link EventBus} 单例
     */
    public static EventBus eventBus() {
        return EventBus.getInstance();
    }

    /**
     * 获取上下文管理器单例（高级用法）。
     *
     * @return {@link BotContextManager} 单例
     */
    public static BotContextManager botContextManager() {
        return BotContextManager.getInstance();
    }
}
