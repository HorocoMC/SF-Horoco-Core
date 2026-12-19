package com.soulfiremc.plugin.swarm.command;

import com.soulfiremc.plugin.swarm.api.SwarmAPI;
import com.soulfiremc.plugin.swarm.api.SwarmTreeSnapshot;
import com.soulfiremc.plugin.swarm.state.FormationShape;
import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;
import com.soulfiremc.plugin.swarm.state.SwarmTierDefinition;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import com.soulfiremc.sfcore.api.command.CommandSource;
import com.soulfiremc.sfcore.api.command.TypedSubCommand;
import com.soulfiremc.sfcore.api.context.BotContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Global in-game #swarm control command. */
public final class SwarmCommand implements TypedSubCommand {
    private static final int DEFAULT_GENERAL_COUNT = 2;

    @Override
    public String getName() {
        return "swarm";
    }

    @Override
    public String getDescription() {
        return "Configure N-tier Bot formations, parent assignments, subtree charge, and status.";
    }

    @Override
    public boolean canExecute(CommandSource source) {
        return source == CommandSource.IN_GAME_CHAT || source == CommandSource.CLIENT_CONSOLE;
    }

    @Override
    public boolean executeOnceForClientConsole() {
        return true;
    }

    @Override
    public void execute(BotContext context, CommandInvocation invocation) {
        var args = invocation.positionalArguments();
        if (args.isEmpty()) {
            reply(context, usage());
            return;
        }

        switch (args.getFirst().toLowerCase(Locale.ROOT)) {
            case "start" -> start(context, args);
            case "launch" -> launch(context, args);
            case "tier" -> tier(context, args);
            case "assign" -> assign(context, args);
            case "attack" -> attack(context, args);
            case "charge" -> charge(context, args);
            case "surround" -> surround(context, args);
            case "unit" -> unit(context, args);
            case "reform" -> reform(context, args);
            case "lock" -> lock(context, args);
            case "unlock" -> unlock(context, args);
            case "stop" -> stop(context, args);
            case "status" -> status(context, args);
            case "debug" -> debug(context, args);
            case "shape", "formation" -> setShape(context, args);
            default -> reply(context, usage());
        }
    }

    private static void start(BotContext context, List<String> args) {
        if (args.size() < 2 || args.size() > 4) {
            reply(context, "Usage: #swarm start <commander> [square|line|column|wedge] [generals]");
            return;
        }
        var shape = FormationShape.SQUARE;
        if (args.size() >= 3) {
            var parsedShape = FormationShape.parse(args.get(2));
            if (parsedShape.isEmpty()) {
                reply(context, "Unknown formation. Choose square, line, column, or wedge.");
                return;
            }
            shape = parsedShape.orElseThrow();
        }
        var generalCount = DEFAULT_GENERAL_COUNT;
        if (args.size() == 4) {
            try {
                generalCount = Integer.parseInt(args.get(3));
            } catch (NumberFormatException invalidCount) {
                reply(context, "General count must be an integer from 1 to "
                    + com.soulfiremc.plugin.swarm.formation.SwarmRosterAllocator.MAX_GENERALS + ".");
                return;
            }
        }

        try {
            SwarmAPI.start(args.get(1), shape, generalCount);
        } catch (IllegalArgumentException | IllegalStateException invalidConfiguration) {
            reply(context, invalidConfiguration.getMessage());
            return;
        }
        reply(context, "Swarm launched: commander=" + args.get(1).strip()
            + ", shape=" + format(shape) + ", Tier 1 leaders=" + generalCount
            + ", Tier 2 accepts the remaining Bots.");
    }

    private static void launch(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm launch");
            return;
        }
        try {
            SwarmAPI.launch();
        } catch (IllegalStateException invalidConfiguration) {
            reply(context, invalidConfiguration.getMessage());
            return;
        }
        reply(context, "Swarm launched with its configured tier tree.");
    }

    /** Configures a count with an integer/all token, or pins a comma-separated named roster. */
    private static void tier(BotContext context, List<String> args) {
        if (args.size() != 4) {
            reply(context, "Usage: #swarm tier <1.." + SwarmTierDefinition.MAX_TIER
                + "> <title> <count|all|bot1,bot2,...>");
            return;
        }
        final int tier;
        try {
            tier = Integer.parseInt(args.get(1));
        } catch (NumberFormatException invalidTier) {
            reply(context, "Tier must be an integer from 1 to " + SwarmTierDefinition.MAX_TIER + ".");
            return;
        }
        var rosterValue = args.get(3);
        try {
            var targetSize = parseTierCount(rosterValue);
            if (targetSize > 0) {
                SwarmAPI.configureTier(tier, args.get(2), targetSize);
                reply(context, "Tier " + tier + " (" + args.get(2) + ") target roster set to "
                    + (targetSize == SwarmTierDefinition.UNBOUNDED ? "all remaining Bots" : targetSize) + ".");
                return;
            }
            var roster = parseRoster(rosterValue);
            SwarmAPI.configureTierRoster(tier, args.get(2), roster);
            reply(context, "Tier " + tier + " (" + args.get(2) + ") now prefers "
                + String.join(", ", roster) + ".");
        } catch (IllegalArgumentException | IllegalStateException invalidTierConfig) {
            reply(context, invalidTierConfig.getMessage());
        }
    }

    private static int parseTierCount(String value) {
        if (value.equalsIgnoreCase("all") || value.equals("*")) {
            return SwarmTierDefinition.UNBOUNDED;
        }
        try {
            var parsed = Integer.parseInt(value);
            if (parsed < 1) {
                throw new IllegalArgumentException("Tier roster count must be at least one.");
            }
            return parsed;
        } catch (NumberFormatException notCount) {
            return 0;
        }
    }

    private static List<String> parseRoster(String value) {
        var names = new ArrayList<String>();
        var start = 0;
        for (var index = 0; index <= value.length(); index++) {
            if (index != value.length() && value.charAt(index) != ',') {
                continue;
            }
            var name = value.substring(start, index).strip();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("Named tier rosters must not contain blank Bot names.");
            }
            names.add(name);
            start = index + 1;
        }
        return List.copyOf(names);
    }

    private static void assign(BotContext context, List<String> args) {
        if (args.size() != 3) {
            reply(context, "Usage: #swarm assign <bot> <parent|auto>");
            return;
        }
        try {
            if (args.get(2).equalsIgnoreCase("auto")) {
                if (SwarmAPI.clearParentOverride(args.get(1))) {
                    reply(context, "Parent override removed for " + args.get(1) + "; automatic tier parenting restored.");
                } else {
                    reply(context, args.get(1) + " already uses automatic parenting.");
                }
                return;
            }
            SwarmAPI.assignParent(args.get(1), args.get(2));
        } catch (IllegalArgumentException | IllegalStateException invalidParent) {
            reply(context, invalidParent.getMessage());
            return;
        }
        reply(context, "Assigned " + args.get(1) + " under " + args.get(2) + ". The tree will recompile on its next change check.");
    }

    private static void attack(BotContext context, List<String> args) {
        runCharge(context, args, "attack");
    }

    private static void charge(BotContext context, List<String> args) {
        runCharge(context, args, "charge");
    }

    private static void runCharge(BotContext context, List<String> args, String commandName) {
        if (args.size() != 2 && args.size() != 3) {
            reply(context, "Usage: #swarm " + commandName + " <target-player> [subtree-root]");
            return;
        }
        var root = args.size() == 3 ? args.get(2) : defaultRoot(context);
        try {
            var queued = SwarmAPI.chargeSubtree(root, args.get(1));
            reply(context, "Charge queued for " + queued + " Bots in the subtree rooted at " + root + ".");
        } catch (IllegalArgumentException | IllegalStateException invalidCharge) {
            reply(context, invalidCharge.getMessage());
        }
    }

    private static void surround(BotContext context, List<String> args) {
        if (args.size() != 2 && args.size() != 3) {
            reply(context, "Usage: #swarm surround <entity-name> [subtree-root]");
            return;
        }
        var root = args.size() == 3 ? args.get(2) : defaultRoot(context);
        try {
            var queued = SwarmAPI.surroundSubtree(root, args.get(1));
            reply(context, "Non-attacking surround queued for " + queued + " Bots under " + root + ".");
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            reply(context, invalid.getMessage());
        }
    }

    private static void unit(BotContext context, List<String> args) {
        if (args.size() < 3 || args.size() > 4) {
            reply(context, "Usage: #swarm unit <subtree-root> <reform|charge|surround> [target]");
            return;
        }
        var root = args.get(1);
        var action = args.get(2).toLowerCase(Locale.ROOT);
        try {
            final int queued;
            if (action.equals("reform") && args.size() == 3) {
                queued = SwarmAPI.reformSubtree(root);
            } else if (action.equals("charge") && args.size() == 4) {
                queued = SwarmAPI.chargeSubtree(root, args.get(3));
            } else if (action.equals("surround") && args.size() == 4) {
                queued = SwarmAPI.surroundSubtree(root, args.get(3));
            } else {
                reply(context, "Usage: #swarm unit <subtree-root> <reform|charge|surround> [target]");
                return;
            }
            reply(context, "Unit " + action + " queued for " + queued + " Bots under " + root + ".");
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            reply(context, invalid.getMessage());
        }
    }

    private static void reform(BotContext context, List<String> args) {
        if (args.size() != 1 && args.size() != 2) {
            reply(context, "Usage: #swarm reform [subtree-root]");
            return;
        }
        var root = args.size() == 2 ? args.get(1) : defaultRoot(context);
        try {
            var queued = SwarmAPI.reformSubtree(root);
            reply(context, "Reform queued for " + queued + " Bots in the subtree rooted at " + root + ".");
        } catch (IllegalArgumentException | IllegalStateException invalidReform) {
            reply(context, invalidReform.getMessage());
        }
    }

    private static String defaultRoot(BotContext context) {
        var configuration = com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig.getInstance().treeConfiguration();
        return context.getBotName().equalsIgnoreCase(configuration.commanderName())
            ? configuration.commanderName()
            : context.getBotName();
    }

    private static void lock(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm lock");
            return;
        }
        if (!SwarmGlobalConfig.getInstance().lockFormationHeading()) {
            reply(context, "Start the swarm before locking its formation heading.");
            return;
        }
        reply(context, "Formation heading locked. Use #swarm unlock to resume automatic turning.");
    }

    private static void unlock(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm unlock");
            return;
        }
        if (SwarmGlobalConfig.getInstance().unlockFormationHeading()) {
            reply(context, "Formation heading unlocked; automatic turn intent is active.");
        } else {
            reply(context, "Formation heading is already unlocked.");
        }
    }

    private static void stop(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm stop");
            return;
        }
        SwarmAPI.stop();
        reply(context, "Swarm stop queued; formation leases and swarm-launched charges will release on each Bot tick.");
    }

    private static void debug(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm debug");
            return;
        }
        var state = context.getAttachmentOrNull(com.soulfiremc.plugin.swarm.state.SwarmState.class);
        var minecraft = context.connection().minecraft();
        var player = minecraft == null ? null : minecraft.player;
        if (state == null || player == null) {
            reply(context, "Swarm state or player unavailable.");
            return;
        }
        var parent = state.hasAnchor()
            ? String.format(Locale.ROOT, "(%.2f, %.2f, %.2f)", state.anchorX(), state.anchorY(), state.anchorZ())
            : "unavailable";
        var target = state.hasTarget()
            ? String.format(Locale.ROOT, "(%.2f, %.2f)", state.targetX(), state.targetZ()) : "unavailable";
        var distance = state.hasTarget()
            ? String.format(Locale.ROOT, "%.2f", Math.hypot(state.targetX() - player.getX(), state.targetZ() - player.getZ()))
            : "unavailable";
        var status = !state.hasAnchor() || !state.hasTarget() ? "waiting for snapshot/target"
            : state.inPosition() ? "in position" : "moving";
        reply(context, String.format(Locale.ROOT,
            "role=%s parent=%s %s slot=%s position=(%.2f, %.2f) distance=%s state=%s",
            state.role(), state.parentName(), parent, target, player.getX(), player.getZ(), distance, status));
    }

    private static void status(BotContext context, List<String> args) {
        if (args.size() != 1) {
            reply(context, "Usage: #swarm status");
            return;
        }
        SwarmTreeSnapshot snapshot = SwarmAPI.treeSnapshot();
        if (!snapshot.active()) {
            reply(context, "Swarm inactive; last compiled Bots=" + snapshot.members().size()
                + ", tree generation=" + snapshot.treeGeneration() + ".");
            return;
        }
        var globalConfig = SwarmGlobalConfig.getInstance();
        var message = new StringBuilder(192)
            .append("Swarm active: commander=").append(snapshot.commanderName())
            .append(", shape=").append(format(snapshot.formationShape()))
            .append(", turn=").append(turnStatusLabel(globalConfig))
            .append(", Bots=").append(snapshot.members().size()).append(", tiers=");
        for (var index = 0; index < snapshot.tiers().size(); index++) {
            if (index > 0) {
                message.append('/');
            }
            var tier = snapshot.tiers().get(index);
            message.append(tier.tier()).append(':').append(tier.title()).append('=')
                .append(tier.onlineMemberCount());
        }
        reply(context, message.append('.').toString());
    }

    private static String turnStatusLabel(SwarmGlobalConfig globalConfig) {
        return switch (globalConfig.turnStatus()) {
            case IDLE -> "[待机]";
            case MANUAL_LOCKED -> "[手动锁向]";
            case STOPPED_LOCKED -> "[停步锁向]";
            case RETREAT_LOCKED -> "[后撤锁向]";
            case INSPECTION_HOLD -> "[视察锁向]";
            case TURN_CONFIRMING -> "[视察防抖中: " + globalConfig.turnIntentTicks()
                + "/" + SwarmGlobalConfig.TURN_INTENT_CONFIRMATION_TICKS + "]";
            case CONFIRMED_TURN -> "[确认转向跟随]";
            case EMERGENCY_TURN -> "[紧急调头]";
            case CRUISE_FOLLOW -> "[巡航跟随]";
        };
    }

    private static void setShape(BotContext context, List<String> args) {
        if (args.size() != 2) {
            reply(context, "Usage: #swarm shape <square|line|column|wedge>");
            return;
        }
        var parsedShape = FormationShape.parse(args.get(1));
        if (parsedShape.isEmpty()) {
            reply(context, "Unknown formation. Choose square, line, column, or wedge.");
            return;
        }
        try {
            SwarmAPI.setShape(parsedShape.orElseThrow());
        } catch (IllegalStateException inactive) {
            reply(context, inactive.getMessage());
            return;
        }
        reply(context, "Swarm shape set to " + format(parsedShape.orElseThrow()) + ".");
    }

    private static String format(FormationShape shape) {
        return shape.name().toLowerCase(Locale.ROOT);
    }

    private static void reply(BotContext context, String message) {
        if (context == null || context.isClosed() || message == null || message.isBlank()) {
            return;
        }
        try {
            context.sendCommandOutput(message);
        } catch (IllegalStateException closedDuringReply) {
            // The in-game chat Bot may disconnect after the command was queued.
        }
    }

    private static String usage() {
        return "Usage: #swarm start <commander> [shape] [generals] | launch | tier <n> <title> <count|all|bot,...>"
            + " | assign <bot> <parent|auto> | attack|charge|surround <target> [root] | reform [root]"
            + " | unit <root> <reform|charge|surround> [target] | shape <shape> | lock | unlock | status | debug | stop";
    }
}
