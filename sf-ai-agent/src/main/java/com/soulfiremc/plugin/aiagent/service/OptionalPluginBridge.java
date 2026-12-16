package com.soulfiremc.plugin.aiagent.service;

import com.soulfiremc.server.bot.BotConnection;
import com.soulfiremc.sfcore.api.CoreAPI;
import com.soulfiremc.sfcore.api.context.BotContext;
import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Late-bound companion-plugin integration. Optional API classes appear only as class-name strings,
 * so loading sf-ai-agent never links against behavior, Elytra, or swarm when any is absent.
 */
final class OptionalPluginBridge {
    private static final String BEHAVIOR_API = "com.soulfiremc.plugin.behavior.api.BehaviorAPI";
    private static final String BEHAVIOR_STATE = "com.soulfiremc.plugin.behavior.state.BehaviorState";
    private static final String ELYTRA_API = "com.soulfiremc.plugin.elytra.api.ElytraAPI";
    private static final String ELYTRA_STATE = "com.soulfiremc.plugin.elytra.state.ElytraState";
    private static final String SWARM_API = "com.soulfiremc.plugin.swarm.api.SwarmAPI";
    private static final String SWARM_SHAPE = "com.soulfiremc.plugin.swarm.state.FormationShape";

    private OptionalPluginBridge() {
    }

    static boolean isInstalled(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    static String behaviorContext(BotContext context) {
        if (!isInstalled("sf-behavior")) {
            return "not installed";
        }
        try {
            var state = attachment(context, BEHAVIOR_STATE);
            if (state == null) {
                return "installed; no behavior state initialized (idle)";
            }
            var mode = stringValue(call(state, "mode"));
            var target = stringValue(call(state, "targetName"));
            var summary = new StringBuilder("mode=").append(mode);
            if (!target.isBlank()) {
                summary.append(", target=").append(target);
            }
            if ("GOTO".equalsIgnoreCase(mode)) {
                summary.append(String.format(Locale.ROOT, ", destination=(%.1f, %.1f, %.1f)",
                    numberValue(call(state, "gotoX")), numberValue(call(state, "gotoY")), numberValue(call(state, "gotoZ"))));
            } else if ("FOLLOW".equalsIgnoreCase(mode)) {
                summary.append(String.format(Locale.ROOT, ", stopDistance=%.1f", numberValue(call(state, "followStopDistance"))));
            } else if ("GUARD".equalsIgnoreCase(mode)) {
                summary.append(String.format(Locale.ROOT, ", radius=%.1f", numberValue(call(state, "guardRadius"))));
            }
            return summary.toString();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return "installed; state unavailable";
        }
    }

    static String elytraContext(BotContext context) {
        if (!isInstalled("sf-elytra")) {
            return "not installed";
        }
        try {
            var state = attachment(context, ELYTRA_STATE);
            if (state == null) {
                return "installed; no Elytra state initialized (stopped)";
            }
            var summary = new StringBuilder("mode=").append(stringValue(call(state, "mode")))
                .append(", autoRockets=").append(call(state, "autoRockets"));
            var targetName = stringValue(call(state, "targetName"));
            if (!targetName.isBlank()) {
                summary.append(", target=").append(targetName);
            } else if (!"STOPPED".equalsIgnoreCase(stringValue(call(state, "mode")))) {
                summary.append(String.format(Locale.ROOT, ", destination=(%.1f, %.1f, %.1f)",
                    numberValue(call(state, "targetX")), numberValue(call(state, "targetY")), numberValue(call(state, "targetZ"))));
            }
            return summary.toString();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return "installed; state unavailable";
        }
    }

    static String swarmContext() {
        if (!isInstalled("sf-swarm")) {
            return "not installed";
        }
        try {
            var tree = invokeStatic(SWARM_API, "treeSnapshot", new Class<?>[0]);
            var summary = new StringBuilder()
                .append("active=").append(call(tree, "active"))
                .append(", commander=").append(stringValue(call(tree, "commanderName")))
                .append(", shape=").append(call(tree, "formationShape"));
            var tiers = call(tree, "tiers");
            if (tiers instanceof Iterable<?> iterable) {
                var tierIndex = 0;
                summary.append(", tiers=[");
                for (var tier : iterable) {
                    if (tierIndex++ > 0) {
                        summary.append("; ");
                    }
                    if (tierIndex > 12) {
                        summary.append("…");
                        break;
                    }
                    summary.append(call(tier, "tier")).append(':').append(stringValue(call(tier, "title")))
                        .append(" ").append(call(tier, "onlineMemberCount"))
                        .append('/').append(call(tier, "configuredTargetSize"));
                }
                summary.append(']');
            }
            return summary.toString();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return "installed; swarm snapshot unavailable";
        }
    }

    static void dispatchBotAction(BotContext context, ValidatedAction action) throws ReflectiveOperationException {
        if (context.isClosed()) {
            throw new IllegalStateException("Bot context closed before the action could be dispatched");
        }
        var bot = context.connection();
        if (bot.isDisconnecting()) {
            throw new IllegalStateException("Bot is disconnecting");
        }
        switch (action.type()) {
            case "behavior.follow" -> {
                requireInstalled("sf-behavior");
                invokeStatic(BEHAVIOR_API, "startFollow",
                    new Class<?>[]{BotConnection.class, String.class, double.class}, bot, action.target(), action.distance());
            }
            case "behavior.goto" -> {
                requireInstalled("sf-behavior");
                invokeStatic(BEHAVIOR_API, "startGoto",
                    new Class<?>[]{BotConnection.class, double.class, double.class, double.class},
                    bot, action.x(), action.y(), action.z());
            }
            case "behavior.attack" -> {
                requireInstalled("sf-behavior");
                refuseManagedTarget(action.target());
                invokeStatic(BEHAVIOR_API, "startAttack",
                    new Class<?>[]{BotConnection.class, String.class}, bot, action.target());
            }
            case "behavior.guard" -> {
                requireInstalled("sf-behavior");
                invokeStatic(BEHAVIOR_API, "startGuard",
                    new Class<?>[]{BotConnection.class, String.class, double.class}, bot, action.target(), action.distance());
            }
            case "behavior.stop" -> {
                requireInstalled("sf-behavior");
                invokeStatic(BEHAVIOR_API, "stopBehavior", new Class<?>[]{BotConnection.class}, bot);
            }
            case "elytra.fly_to" -> {
                requireInstalled("sf-elytra");
                enqueueElytraChange(context, "startFlyTo", new Class<?>[]{double.class, double.class, double.class},
                    action.x(), action.y(), action.z());
            }
            case "elytra.follow" -> {
                requireInstalled("sf-elytra");
                enqueueElytraChange(context, "startFlyFollow", new Class<?>[]{String.class, double.class},
                    action.target(), action.distance());
            }
            case "elytra.stop" -> {
                requireInstalled("sf-elytra");
                enqueueElytraChange(context, "requestStop", new Class<?>[0]);
            }
            case "elytra.auto_rockets" -> {
                requireInstalled("sf-elytra");
                enqueueElytraChange(context, "setAutoRockets", new Class<?>[]{boolean.class}, action.enabled());
            }
            default -> throw new IllegalArgumentException("Not a Bot-local action: " + action.type());
        }
    }

    static String dispatchSwarmAction(ValidatedAction action) throws ReflectiveOperationException {
        requireInstalled("sf-swarm");
        return switch (action.type()) {
            case "swarm.start" -> {
                var shape = shapeValue(action.shape());
                invokeStatic(SWARM_API, "start", new Class<?>[]{String.class, shape.getClass(), int.class},
                    action.name(), shape, action.count());
                yield "Swarm start configured for " + action.name() + ".";
            }
            case "swarm.launch" -> {
                invokeStatic(SWARM_API, "launch", new Class<?>[0]);
                yield "Configured swarm launched.";
            }
            case "swarm.shape" -> {
                var shape = shapeValue(action.shape());
                invokeStatic(SWARM_API, "setShape", new Class<?>[]{shape.getClass()}, shape);
                yield "Formation shape set to " + action.shape() + ".";
            }
            case "swarm.stop" -> {
                invokeStatic(SWARM_API, "stop", new Class<?>[0]);
                yield "Swarm stop requested.";
            }
            case "swarm.charge" -> {
                refuseManagedTarget(action.target());
                var queued = invokeStatic(SWARM_API, "chargeSubtree",
                    new Class<?>[]{String.class, String.class}, action.root(), action.target());
                yield "Charge queued for " + queued + " Bots.";
            }
            case "swarm.reform" -> {
                var queued = invokeStatic(SWARM_API, "reformSubtree", new Class<?>[]{String.class}, action.root());
                yield "Reform queued for " + queued + " Bots.";
            }
            case "swarm.tier" -> {
                if (action.roster().isEmpty()) {
                    invokeStatic(SWARM_API, "configureTier",
                        new Class<?>[]{int.class, String.class, int.class}, action.tier(), action.title(), action.count());
                    yield "Tier " + action.tier() + " target set to " + action.count() + ".";
                }
                invokeStatic(SWARM_API, "configureTierRoster",
                    new Class<?>[]{int.class, String.class, List.class}, action.tier(), action.title(), action.roster());
                yield "Tier " + action.tier() + " roster configured.";
            }
            case "swarm.assign_parent" -> {
                invokeStatic(SWARM_API, "assignParent", new Class<?>[]{String.class, String.class},
                    action.name(), action.parent());
                yield "Parent assignment queued for " + action.name() + ".";
            }
            case "swarm.clear_parent" -> {
                var changed = invokeStatic(SWARM_API, "clearParentOverride", new Class<?>[]{String.class}, action.name());
                yield Boolean.TRUE.equals(changed)
                    ? "Automatic parenting restored for " + action.name() + "."
                    : action.name() + " already uses automatic parenting.";
            }
            default -> throw new IllegalArgumentException("Not a swarm action: " + action.type());
        };
    }

    private static void enqueueElytraChange(
        BotContext context,
        String stateMethod,
        Class<?>[] argumentTypes,
        Object... arguments
    ) throws ReflectiveOperationException {
        var api = loadClass(ELYTRA_API);
        Method enqueue = api.getMethod("enqueueChange", BotContext.class, Consumer.class);
        Consumer<Object> mutation = state -> {
            try {
                invoke(state, stateMethod, argumentTypes, arguments);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException("Elytra state mutation failed", unwrap(failure));
            }
        };
        var accepted = enqueue.invoke(null, context, mutation);
        if (!Boolean.TRUE.equals(accepted)) {
            throw new IllegalStateException("Elytra action was not accepted by the Bot task queue");
        }
    }

    private static Object shapeValue(String shape) throws ReflectiveOperationException {
        var shapeType = loadClass(SWARM_SHAPE);
        var parse = shapeType.getMethod("parse", String.class).invoke(null, shape);
        if (!(parse instanceof Optional<?> optional) || optional.isEmpty()) {
            throw new IllegalArgumentException("Unsupported swarm shape: " + shape);
        }
        return optional.orElseThrow();
    }

    private static Object attachment(BotContext context, String className) throws ReflectiveOperationException {
        var type = loadClass(className);
        return context.getAttachmentOrNull(type);
    }

    private static void refuseManagedTarget(String target) {
        if (CoreAPI.botContextManager().isBotNameOnline(target)) {
            throw new IllegalArgumentException("Refusing to attack a managed SoulFire Bot: " + target);
        }
    }

    private static void requireInstalled(String modId) {
        if (!isInstalled(modId)) {
            throw new IllegalStateException("Optional plugin " + modId + " is not installed");
        }
    }

    private static Object invokeStatic(String className, String methodName, Class<?>[] argumentTypes, Object... arguments)
        throws ReflectiveOperationException {
        return invokeMethod(loadClass(className), methodName, argumentTypes, null, arguments);
    }

    private static Object invoke(Object target, String methodName, Class<?>[] argumentTypes, Object... arguments)
        throws ReflectiveOperationException {
        return invokeMethod(target.getClass(), methodName, argumentTypes, target, arguments);
    }

    private static Object invokeMethod(
        Class<?> owner,
        String methodName,
        Class<?>[] argumentTypes,
        Object target,
        Object[] arguments
    ) throws ReflectiveOperationException {
        try {
            return owner.getMethod(methodName, argumentTypes).invoke(target, arguments);
        } catch (InvocationTargetException failure) {
            var cause = failure.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            if (cause instanceof Error error) {
                throw error;
            }
            throw new InvocationTargetException(cause == null ? failure : cause);
        }
    }

    private static Class<?> loadClass(String className) throws ClassNotFoundException {
        return Class.forName(className, true, OptionalPluginBridge.class.getClassLoader());
    }

    private static Object call(Object target, String methodName) throws ReflectiveOperationException {
        return invoke(target, methodName, new Class<?>[0]);
    }

    private static String stringValue(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static double numberValue(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        return Double.parseDouble(String.valueOf(value));
    }

    private static Throwable unwrap(ReflectiveOperationException failure) {
        if (failure instanceof InvocationTargetException invocation && invocation.getCause() != null) {
            return invocation.getCause();
        }
        return failure;
    }

    static boolean isBotAction(String type) {
        return type.startsWith("behavior.") || type.startsWith("elytra.");
    }

    static boolean isSwarmAction(String type) {
        return type.startsWith("swarm.");
    }

    static boolean actionPluginInstalled(String type) {
        if (type.startsWith("behavior.")) {
            return isInstalled("sf-behavior");
        }
        if (type.startsWith("elytra.")) {
            return isInstalled("sf-elytra");
        }
        if (type.startsWith("swarm.")) {
            return isInstalled("sf-swarm");
        }
        return "noop".equals(type);
    }
}
