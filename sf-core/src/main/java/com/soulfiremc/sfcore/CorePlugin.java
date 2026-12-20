package com.soulfiremc.sfcore;

import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginContext;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.server.api.event.bot.BotConnectionInitEvent;
import com.soulfiremc.server.api.event.bot.BotConnectionRemovedEvent;
import com.soulfiremc.server.api.event.bot.BotDisconnectedEvent;
import com.soulfiremc.server.api.event.bot.BotPostTickEvent;
import com.soulfiremc.server.api.event.bot.ChatMessageReceiveEvent;
import com.soulfiremc.server.api.event.lifecycle.CommandManagerInitEvent;
import com.soulfiremc.sfcore.api.command.CommandManager;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.context.BotContextManager;
import com.soulfiremc.sfcore.api.event.EventBus;
import com.soulfiremc.sfcore.command.TerminalCommandBridge;
import net.lenni0451.lambdaevents.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** SoulFire 2.10.10 plugin entry point and event bridge. */
public final class CorePlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(CorePlugin.class);

    public CorePlugin() {
        super(new PluginInfo(
            "sf-core",
            "1.2.2-Beta",
            "SoulFire core infrastructure: bot contexts, command dispatch, Tick events, and safe math.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    protected void onLoad(PluginContext context) {
        // Prepare the shared API during mod registration so it is ready before any plugin onEnable.
        CoreRuntime.initialize();
    }

    @Override
    public void onEnable(ServerContext context) {
        // Idempotent safety net; dependent plugins may already have registered against CoreAPI.
        CoreRuntime.enable();
    }

    @Override
    public void onDisable() {
        CoreRuntime.disable();
    }

    @EventHandler
    public void onCommandManagerInit(CommandManagerInitEvent event) {
        if (CoreRuntime.isEnabled()) {
            TerminalCommandBridge.register(event);
        }
    }

    @EventHandler
    public void onBotConnectionInit(BotConnectionInitEvent event) {
        if (!CoreRuntime.isEnabled() || event == null || event.connection() == null) {
            return;
        }
        try {
            BotContextManager.getInstance().getOrCreate(event.connection());
        } catch (IllegalStateException lifecycleRace) {
            LOGGER.debug("Skipped context creation during Bot startup/shutdown", lifecycleRace);
        }
    }

    @EventHandler
    public void onBotPostTick(BotPostTickEvent event) {
        if (CoreRuntime.isEnabled() && event != null && event.connection() != null) {
            EventBus.getInstance().dispatchTick(event.connection());
        }
    }

    @EventHandler
    public void onChatMessage(ChatMessageReceiveEvent event) {
        if (!CoreRuntime.isEnabled() || event == null || event.connection() == null || event.message() == null) {
            return;
        }
        var plainText = event.parseToPlainText();
        if (plainText == null || plainText.length() > CommandManager.MAX_COMMAND_LENGTH) {
            return;
        }
        CommandManager.getInstance().handleInput(event.connection(), plainText, CommandSource.IN_GAME_CHAT);
    }

    @EventHandler
    public void onBotDisconnected(BotDisconnectedEvent event) {
        BotContextManager.getInstance().onBotDisconnected(event);
    }

    @EventHandler
    public void onBotRemoved(BotConnectionRemovedEvent event) {
        BotContextManager.getInstance().onBotRemoved(event);
    }
}
