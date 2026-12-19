package com.soulfiremc.plugin.swarm.api;

import com.soulfiremc.plugin.behavior.api.BehaviorAPI;
import com.soulfiremc.plugin.behavior.controller.MovementHelper;
import com.soulfiremc.plugin.swarm.formation.SwarmCoordinator;
import com.soulfiremc.plugin.swarm.formation.SwarmTreeCompiler;
import com.soulfiremc.plugin.swarm.state.FormationShape;
import com.soulfiremc.plugin.swarm.state.SwarmGlobalConfig;
import com.soulfiremc.plugin.swarm.state.SwarmState;
import com.soulfiremc.plugin.swarm.state.SwarmTierDefinition;
import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import com.soulfiremc.sfcore.api.context.ActionPriority;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;

/** Public control facade and immutable N-tier tree/status API for the sf-swarm plugin. */
public final class SwarmAPI {
    private SwarmAPI() {
    }

    /** Starts or replaces the compatible two-tier default formation. Safe from any caller thread. */
    public static synchronized void start(String commanderName, FormationShape shape, int generalCount) {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().start(commanderName, shape, generalCount);
    }

    /** Re-launches the last configured commander, tiers, shape, and parent overrides. */
    public static synchronized void launch() {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().launch();
    }

    /** Changes a configured tier title and automatic roster target. */
    public static void configureTier(int tier, String title, int targetSize) {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().configureTier(tier, title, targetSize);
    }

    /** Pins a stable named roster to one tier, with online/offline failover during compilation. */
    public static void configureTierRoster(int tier, String title, List<String> botNames) {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().configureTierRoster(tier, title, botNames);
    }

    /** Stores a validated explicit parent override. */
    public static void assignParent(String botName, String parentName) {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().assignParent(botName, parentName);
    }

    /** Removes a child Bot's explicit parent and restores deterministic automatic assignment. */
    public static boolean clearParentOverride(String botName) {
        requireCoreEnabled();
        return SwarmGlobalConfig.getInstance().clearParentOverride(botName);
    }

    /** Changes the active global formation shape while retaining its commander and tier roster. */
    public static void setFormationShape(FormationShape shape) {
        requireCoreEnabled();
        SwarmGlobalConfig.getInstance().setFormationShape(shape);
    }

    /** Alias matching the #swarm shape command. */
    public static void setShape(FormationShape shape) {
        setFormationShape(shape);
    }

    /** Stops formation and swarm-launched charge actions, serialized onto each Bot tick queue. */
    public static synchronized void stop() {
        var config = SwarmGlobalConfig.getInstance();
        config.stop();
        var session = config.formationSession();
        if (!CoreAPI.isEnabled()) {
            return;
        }
        enqueueForAllBots(context -> {
            synchronized (SwarmAPI.class) {
                // A delayed stop from an older run must not tear down a newly launched formation.
                if (!config.isActive() && config.formationSession() == session) {
                    stopBotSwarmControl(context);
                }
            }
        });
    }

    /** Starts an attack for a Bot subtree; a commander root selects the whole tree. */
    public static int attackSubtree(String rootName, String targetName) {
        return chargeSubtree(rootName, targetName);
    }

    /** Charges a Bot subtree toward a player using sf-behavior's serialized attack state. */
    public static synchronized int chargeSubtree(String rootName, String targetName) {
        requireCoreEnabled();
        var checkedTarget = requireName(targetName, "target name");
        var checkedRoot = requireName(rootName, "subtree root");
        if (CoreAPI.botContextManager().isBotNameOnline(checkedTarget)) {
            throw new IllegalArgumentException("Refusing to attack a managed SoulFire Bot: " + checkedTarget + ".");
        }
        var tree = requireCurrentTree();
        var rootKey = normalize(checkedRoot);
        if (!rootKey.equals(tree.commanderKey()) && !tree.membersByNormalizedName().containsKey(rootKey)) {
            throw new IllegalArgumentException("The subtree root must be the commander or an online assigned Bot.");
        }
        var selected = selectedSubtree(tree, rootKey);
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("No online Bots are assigned below " + checkedRoot + ".");
        }
        var memberCount = selected.size();
        var config = SwarmGlobalConfig.getInstance();
        var session = config.formationSession();
        Consumer<BotContext> action = context -> {
            synchronized (SwarmAPI.class) {
                if (!config.isActive() || config.formationSession() != session) {
                    return;
                }
                var slotIndex = selected.indexOf(normalize(context.getBotName()));
                if (slotIndex < 0) {
                    return;
                }
                var state = getState(context);
                state.beginFormationSession(session);
                SwarmCoordinator.releaseFormation(context, state);
                state.startSwarmCharge(checkedTarget, slotIndex, memberCount);
                BehaviorAPI.getState(context).startAttack(checkedTarget);
            }
        };
        return enqueueSelected(selected, action);
    }

    /** Queue a non-attacking named-entity ring drill for the selected subtree. */
    public static synchronized int surroundSubtree(String rootName, String targetName) {
        requireCoreEnabled();
        var checkedTarget = requireName(targetName, "target name");
        var checkedRoot = requireName(rootName, "subtree root");
        var tree = requireCurrentTree();
        var rootKey = normalize(checkedRoot);
        if (!rootKey.equals(tree.commanderKey()) && !tree.membersByNormalizedName().containsKey(rootKey)) {
            throw new IllegalArgumentException("The subtree root must be the commander or an online assigned Bot.");
        }
        var selected = selectedSubtree(tree, rootKey);
        if (selected.isEmpty()) {
            throw new IllegalArgumentException("No online Bots are assigned below " + checkedRoot + ".");
        }
        var config = SwarmGlobalConfig.getInstance();
        var session = config.formationSession();
        Consumer<BotContext> action = context -> {
            synchronized (SwarmAPI.class) {
                if (!config.isActive() || config.formationSession() != session) {
                    return;
                }
                var index = selected.indexOf(normalize(context.getBotName()));
                if (index < 0) {
                    return;
                }
                var state = getState(context);
                SwarmCoordinator.stopSwarmCommand(context, state);
                SwarmCoordinator.releaseFormation(context, state);
                var behaviorState = BehaviorAPI.getState(context);
                behaviorState.stopBehavior();
                MovementHelper.clearInputIfOwned(context, behaviorState, ActionPriority.COMBAT_FOLLOW,
                    "sf-behavior:movement");
                state.beginFormationSession(session);
                state.startSwarmSurround(checkedTarget, index, selected.size());
            }
        };
        return enqueueSelected(selected, action);
    }

    /** Stops current behavior in a subtree and lets its compiled formation take control again. */
    public static synchronized int reformSubtree(String rootName) {
        requireCoreEnabled();
        var checkedRoot = requireName(rootName, "subtree root");
        var tree = requireCurrentTree();
        var rootKey = normalize(checkedRoot);
        if (!rootKey.equals(tree.commanderKey()) && !tree.membersByNormalizedName().containsKey(rootKey)) {
            throw new IllegalArgumentException("The subtree root must be the commander or an online assigned Bot.");
        }
        var selected = selectedSubtree(tree, rootKey);
        var config = SwarmGlobalConfig.getInstance();
        var session = config.formationSession();
        Consumer<BotContext> action = context -> {
            synchronized (SwarmAPI.class) {
                if (!config.isActive() || config.formationSession() != session) {
                    return;
                }
                var swarmState = context.getAttachmentOrNull(SwarmState.class);
                if (swarmState != null) {
                    SwarmCoordinator.stopSwarmCommand(context, swarmState);
                    SwarmCoordinator.releaseFormation(context, swarmState);
                    swarmState.clearAnchor();
                    swarmState.clearTarget();
                }
                var behaviorState = BehaviorAPI.getState(context);
                behaviorState.stopBehavior();
                // Clear only the behavior-owned lease, never overwrite flight or survival input.
                MovementHelper.clearInputIfOwned(context, behaviorState, ActionPriority.COMBAT_FOLLOW,
                    "sf-behavior:movement");
            }
        };
        return enqueueSelected(selected, action);
    }

    /** Returns the old compact role snapshot for source compatibility. */
    public static SwarmStatusSnapshot snapshot() {
        return SwarmGlobalConfig.getInstance().snapshot();
    }

    /** Returns an immutable N-tier tree, parent map, layout, and position snapshot. */
    public static SwarmTreeSnapshot treeSnapshot() {
        return SwarmGlobalConfig.getInstance().treeSnapshot();
    }

    /** Returns a Bot's attached swarm state, creating it on first access. */
    public static SwarmState getState(BotConnection bot) {
        Objects.requireNonNull(bot, "bot must not be null");
        return getState(CoreAPI.getBotContext(bot));
    }

    /** Returns a BotContext's attached swarm state, creating it on first access. */
    public static SwarmState getState(BotContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.isClosed()) {
            throw new IllegalStateException("Cannot access SwarmState for a closed BotContext");
        }
        synchronized (context) {
            var state = context.getAttachmentOrNull(SwarmState.class);
            if (state == null || state.isDisposed()) {
                state = new SwarmState();
                context.setAttachment(SwarmState.class, state);
            }
            return state;
        }
    }

    private static SwarmTreeCompiler.CompiledTree requireCurrentTree() {
        var config = SwarmGlobalConfig.getInstance();
        if (!config.isActive()) {
            throw new IllegalStateException("Start or launch the swarm before issuing subtree commands");
        }
        var tree = config.compiledTree();
        if (!config.isCompiledTreeCurrent(tree)) {
            throw new IllegalStateException("The online roster is changing; retry the subtree command shortly");
        }
        return tree;
    }

    private static List<String> selectedSubtree(SwarmTreeCompiler.CompiledTree tree, String rootKey) {
        var result = new ArrayList<String>();
        for (var member : tree.members()) {
            if (isInSubtree(member, rootKey, tree)) {
                result.add(member.normalizedName());
            }
        }
        return result;
    }

    private static boolean isInSubtree(
        SwarmTreeCompiler.CompiledMember member,
        String rootKey,
        SwarmTreeCompiler.CompiledTree tree
    ) {
        if (member.normalizedName().equals(rootKey)) {
            return true;
        }
        var parentKey = member.normalizedParentName();
        for (var depth = 0; depth <= SwarmTierDefinition.MAX_TIER; depth++) {
            if (parentKey.equals(rootKey)) {
                return true;
            }
            if (parentKey.equals(tree.commanderKey())) {
                return rootKey.equals(tree.commanderKey());
            }
            var parent = tree.membersByNormalizedName().get(parentKey);
            if (parent == null) {
                return false;
            }
            parentKey = parent.normalizedParentName();
        }
        return false;
    }

    private static int enqueueSelected(List<String> selectedNames, Consumer<BotContext> action) {
        var selected = new HashSet<>(selectedNames);
        var queued = 0;
        for (var context : CoreAPI.botContextManager().allContexts()) {
            if (context == null || context.isClosed()
                || !selected.contains(normalize(context.getBotName()))) {
                continue;
            }
            if (context.enqueueTask(action)) {
                queued++;
            }
        }
        return queued;
    }

    private static void enqueueForAllBots(Consumer<BotContext> action) {
        if (!CoreAPI.isEnabled()) {
            return;
        }
        for (var context : CoreAPI.botContextManager().allContexts()) {
            if (context != null && !context.isClosed()) {
                context.enqueueTask(action);
            }
        }
    }

    private static void stopBotSwarmControl(BotContext context) {
        var state = context.getAttachmentOrNull(SwarmState.class);
        if (state == null) {
            return;
        }
        SwarmCoordinator.stopSwarmCommand(context, state);
        SwarmCoordinator.releaseFormation(context, state);
        state.clearAssignment(Long.MIN_VALUE);
        state.clearAnchor();
        state.clearTarget();
    }

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    private static String requireName(String name, String description) {
        Objects.requireNonNull(name, description + " must not be null");
        var checked = name.strip();
        if (checked.isEmpty() || checked.length() > SwarmTierDefinition.MAX_NAME_LENGTH) {
            throw new IllegalArgumentException(description + " must contain 1.."
                + SwarmTierDefinition.MAX_NAME_LENGTH + " characters");
        }
        for (var index = 0; index < checked.length(); index++) {
            if (Character.isISOControl(checked.charAt(index))) {
                throw new IllegalArgumentException(description + " must not contain control characters");
            }
        }
        return checked;
    }

    private static void requireCoreEnabled() {
        if (!CoreAPI.isEnabled()) {
            throw new IllegalStateException("sf-core must be enabled before sf-swarm can be controlled");
        }
    }
}
