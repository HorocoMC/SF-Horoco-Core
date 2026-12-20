package com.soulfiremc.plugin.aiagent;

import com.soulfiremc.plugin.aiagent.api.AiAgentAPI;
import com.soulfiremc.plugin.aiagent.command.AiCommand;
import com.soulfiremc.plugin.aiagent.command.AiConfigCommand;
import com.soulfiremc.plugin.aiagent.config.AiAgentService;
import com.soulfiremc.server.api.ExternalPlugin;
import com.soulfiremc.server.api.PluginInfo;
import com.soulfiremc.server.api.ServerContext;
import com.soulfiremc.server.api.event.bot.ChatMessageReceiveEvent;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.command.ISubCommand;
import net.lenni0451.lambdaevents.EventHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** AI agent plugin entry point; companion plugin APIs are linked only after presence checks. */
public final class AiAgentPlugin extends ExternalPlugin {
    private static final Logger LOGGER = LoggerFactory.getLogger(AiAgentPlugin.class);

    private volatile AiAgentService service;
    private volatile ISubCommand[] commands = new ISubCommand[0];

    public AiAgentPlugin() {
        super(new PluginInfo(
            "sf-ai-agent",
            "1.2.2-Beta",
            "Asynchronous, provider-configurable AI agent with safe Bot, Elytra, and swarm actions.",
            "SoulFire",
            "AGPL-3.0-only",
            "https://github.com/HorocoMC/SoulFire-Core"
        ));
    }

    @Override
    public synchronized void onEnable(ServerContext context) {
        service = null;
        commands = new ISubCommand[0];
        if (!CoreAPI.isAvailable()) {
            LOGGER.warn("sf-core API is unavailable; sf-ai-agent is standing by without creating a service or registering commands");
            return;
        }
        var created = new AiAgentService();
        ISubCommand[] registeredCommands = {
            new AiCommand(created),
            new AiConfigCommand(created)
        };
        var registered = 0;
        var installed = false;
        try {
            AiAgentAPI.install(created);
            installed = true;
            for (var command : registeredCommands) {
                CoreAPI.registerCommand(command);
                registered++;
            }
            service = created;
            commands = registeredCommands;
            LOGGER.info("sf-ai-agent enabled with #ai and #aiconfig; game-chat trigger is opt-in");
        } catch (RuntimeException | Error failure) {
            try {
                if (CoreAPI.isAvailable()) {
                    for (var index = 0; index < registered; index++) {
                        CoreAPI.unregisterCommand(registeredCommands[index].getName());
                    }
                }
                if (installed) {
                    AiAgentAPI.uninstall(created);
                }
            } catch (RuntimeException | LinkageError cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            created.close();
            if (!CoreAPI.isAvailable()) {
                LOGGER.warn("sf-core became unavailable during sf-ai-agent startup; remaining in standby", failure);
                return;
            }
            throw failure;
        }
    }

    @Override
    public synchronized void onDisable() {
        var current = service;
        service = null;
        var registeredCommands = commands;
        commands = new ISubCommand[0];
        if (CoreAPI.isEnabled()) {
            for (var command : registeredCommands) {
                CoreAPI.unregisterCommand(command.getName());
            }
        }
        if (current != null) {
            AiAgentAPI.uninstall(current);
            current.close();
        }
        LOGGER.info("sf-ai-agent disabled");
    }

    @EventHandler
    public void onChatMessage(ChatMessageReceiveEvent event) {
        var current = service;
        if (current == null || event == null || event.connection() == null || event.message() == null) {
            return;
        }
        try {
            current.onIncomingChat(event.connection(), event.parseToPlainText());
        } catch (RuntimeException failure) {
            LOGGER.debug("Ignored malformed or unavailable chat event for sf-ai-agent", failure);
        }
    }
}
