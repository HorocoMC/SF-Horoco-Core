package com.soulfiremc.sfcore;

import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.event.bot.BotConnectionInitEvent;
import com.soulfiremc.server.api.event.bot.BotConnectionRemovedEvent;
import com.soulfiremc.server.api.event.bot.BotDisconnectedEvent;
import com.soulfiremc.server.api.event.bot.BotPostTickEvent;
import com.soulfiremc.server.api.event.bot.ChatMessageReceiveEvent;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import com.soulfiremc.sfcore.api.event.EventBus;
import net.lenni0451.lambdaevents.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * sf-core 插件主体（SoulFire 外部插件）。
 *
 * <p>继承 {@link ExternalPlugin}，由 {@link CoreMod} 在 Fabric 初始化时
 * 通过 {@code SoulFireAPI.loadPlugin(new CorePlugin())} 注册到 SoulFire。
 * 本类负责把 SoulFire 的原生事件桥接为 sf-core 的内部通道：</p>
 * <ul>
 *   <li>{@link BotConnectionInitEvent} → {@link BotContextManager#getOrCreate}（上下文创建）；</li>
 *   <li>{@link BotPostTickEvent} → {@link EventBus#dispatchTick}（Tick 广播）；</li>
 *   <li>{@link ChatMessageReceiveEvent} → {@link CommandManager#handleInput}（命令总线）；</li>
 *   <li>{@link BotDisconnectedEvent} 与 {@link BotConnectionRemovedEvent} →
 *       {@link BotContextManager#remove}（断线清理与移除兜底）。</li>
 * </ul>
 *
 * <p>事件方法上的 {@code @EventHandler} 由 SoulFire 的 LambdaEvents 在插件加载时
 * 自动注册（见 {@code SoulFireAPI.loadPlugin} 的监听器注册逻辑），无需手动挂载。</p>
 */
public final class CorePlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(CorePlugin.class);

    /** 插件构造：声明插件元信息。 */
    public CorePlugin() {
        // PluginInfo 参数顺序（已对照 SoulFire 2.10.10 源码核实）：
        // (id, version, description, author, license, website)。
        super(new PluginInfo(
            "sf-core",
            "1.0.0",
            "SoulFire core infrastructure: bot context isolation, command bus, tick dispatch and safe math utilities.",
            "SoulFire",
            "MIT",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
        // Initialize the registry now so #ping is installed before the first chat event.
        CommandManager.getInstance();
        LOGGER.info("sf-core plugin loaded (built-in #ping command registered).");
    }

    /**
     * 假人连接对象创建事件：尽早建立该假人的隔离上下文。
     * 此时 BotConnection 已初始化其字段，但 Minecraft 客户端尚未连接，
     * 因此本回调只创建纯 Java 上下文，不访问 level/player 等原生对象。
     *
     * @param event 新建连接事件
     */
    @EventHandler
    public void onBotConnectionInit(BotConnectionInitEvent event) {
        if (event == null || event.connection() == null) {
            return;
        }
        BotContextManager.getInstance().getOrCreate(event.connection());
    }

    /**
     * 假人 Tick 完成事件：为该假人分发 Tick 广播。
     * 每个在线假人每 Tick 触发一次，等价于“遍历所有在线 Bot 并触发全部回调”。
     *
     * @param event Tick 事件，携带触发的假人连接
     */
    @EventHandler
    public void onBotPostTick(BotPostTickEvent event) {
        if (event == null || event.connection() == null) {
            return;
        }
        var bot = event.connection();
        // SoulFire 2.10.10 exposes isDisconnecting(), not a generic isConnected() method.
        // Keep this boundary guard even though EventBus also checks it internally.
        if (bot.isDisconnecting()) {
            BotContextManager.getInstance().remove(bot);
            return;
        }
        EventBus.getInstance().dispatchTick(bot);
    }

    /**
     * 聊天消息接收事件：把纯文本消息交给命令总线处理。
     * 只有以命令前缀（默认 {@code #}）开头的消息会被分发，其余消息直接忽略。
     *
     * @param event 聊天事件，携带假人连接与消息内容
     */
    @EventHandler
    public void onChatMessage(ChatMessageReceiveEvent event) {
        if (event == null || event.connection() == null || event.message() == null) {
            return;
        }
        var plainText = event.parseToPlainText();
        if (plainText == null || plainText.isEmpty()) {
            return;
        }
        CommandManager.getInstance().handleInput(event.connection(), plainText);
    }

    /**
     * SoulFire 通知 Bot 已与远端断开时立即清理上下文。
     *
     * <p>断线事件比连接从 InstanceManager 中移除更早发生，可及时释放 attachment 中
     * 可能持有的实体/世界资源。随后收到的 {@link BotConnectionRemovedEvent} 会安全地重复确认清理。</p>
     *
     * @param event SoulFire Bot 断线事件
     */
    @EventHandler
    public void onBotDisconnected(BotDisconnectedEvent event) {
        BotContextManager.getInstance().onBotDisconnected(event);
    }

    /**
     * 假人连接被移除事件：清理该假人的上下文，防止内存泄漏。
     *
     * @param event 移除事件，携带被移除的假人连接
     */
    @EventHandler
    public void onBotRemoved(BotConnectionRemovedEvent event) {
        BotContextManager.getInstance().onBotRemoved(event);
    }
}
