package com.soulfiremc.plugin.aiagent.service;

import com.soulfiremc.plugin.aiagent.api.AiAgentActionResult;
import com.soulfiremc.sfcore.api.context.BotContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/** Executes validated actions only via the owning Bot queue or the optional plugins' safe APIs. */
public final class ActionDispatcher {
    private static final Logger LOGGER = LoggerFactory.getLogger(ActionDispatcher.class);

    private ActionDispatcher() {
    }

    public static CompletableFuture<List<AiAgentActionResult>> dispatch(
        List<ValidatedAction> actions,
        List<AiAgentActionResult> rejected,
        BotContext context,
        Executor virtualExecutor
    ) {
        return dispatch(actions, rejected, context, virtualExecutor, () -> true);
    }

    public static CompletableFuture<List<AiAgentActionResult>> dispatch(
        List<ValidatedAction> actions,
        List<AiAgentActionResult> rejected,
        BotContext context,
        Executor virtualExecutor,
        BooleanSupplier serviceActive
    ) {
        var actionList = actions == null ? List.<ValidatedAction>of() : actions;
        var rejectedList = rejected == null ? List.<AiAgentActionResult>of() : rejected;
        var finalManeuverIndex = finalManeuverActionIndex(actionList);
        var pending = new ArrayList<CompletableFuture<AiAgentActionResult>>(actionList.size());
        for (var index = 0; index < actionList.size(); index++) {
            var action = actionList.get(index);
            if (action == null) {
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    "unknown", "rejected", "Null validated action was not dispatched.")));
                continue;
            }
            if (isManeuverAction(action.type()) && index != finalManeuverIndex) {
                var finalAction = actionList.get(finalManeuverIndex);
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    action.type(),
                    "rejected",
                    "Superseded by the final maneuver action '" + finalAction.type()
                        + "' in this AI response; this action was not dispatched.")));
                continue;
            }
            if (!serviceActive.getAsBoolean() || context == null || context.isClosed()) {
                var detail = context == null || context.isClosed()
                    ? "Bot context closed before action dispatch."
                    : "AI service closed before action dispatch.";
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    action.type(), "rejected", detail)));
                continue;
            }
            if ("noop".equals(action.type())) {
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    action.type(), "noop", action.reason().isBlank() ? "No game state changed." : action.reason())));
                continue;
            }
            if (!OptionalPluginBridge.actionPluginInstalled(action.type())) {
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    action.type(), "unavailable", "The required optional plugin is not installed.")));
                continue;
            }
            if (OptionalPluginBridge.isBotAction(action.type())) {
                pending.add(queueBotAction(action, context, serviceActive));
            } else if (OptionalPluginBridge.isSwarmAction(action.type())) {
                pending.add(CompletableFuture.supplyAsync(() -> !serviceActive.getAsBoolean() || context.isClosed()
                    ? new AiAgentActionResult(action.type(), "rejected", "AI service or Bot context closed before swarm dispatch.")
                    : dispatchSwarm(action), virtualExecutor));
            } else {
                pending.add(CompletableFuture.completedFuture(new AiAgentActionResult(
                    action.type(), "rejected", "No dispatcher is registered for this action.")));
            }
        }

        var combined = CompletableFuture.allOf(pending.toArray(CompletableFuture<?>[]::new));
        return combined.thenApply(ignored -> {
            var result = new ArrayList<AiAgentActionResult>(rejectedList.size() + pending.size());
            result.addAll(rejectedList);
            for (var future : pending) {
                result.add(future.join());
            }
            return List.copyOf(result);
        });
    }

    /** Returns the last valid movement-mode action in a single AI response, or -1 when there is none. */
    static int finalManeuverActionIndex(List<ValidatedAction> actions) {
        if (actions == null) {
            return -1;
        }
        var selected = -1;
        for (var index = 0; index < actions.size(); index++) {
            var action = actions.get(index);
            if (action != null && isManeuverAction(action.type())) {
                selected = index;
            }
        }
        return selected;
    }

    static boolean isManeuverAction(String type) {
        if (type == null) {
            return false;
        }
        return switch (type) {
            case "behavior.follow", "behavior.goto", "behavior.attack", "behavior.guard", "behavior.stop",
                "elytra.fly_to", "elytra.follow", "elytra.stop",
                "swarm.start", "swarm.launch", "swarm.stop", "swarm.charge", "swarm.reform" -> true;
            default -> false;
        };
    }

    private static CompletableFuture<AiAgentActionResult> queueBotAction(
        ValidatedAction action,
        BotContext context,
        BooleanSupplier serviceActive
    ) {
        if (!serviceActive.getAsBoolean() || context.isClosed()) {
            return CompletableFuture.completedFuture(new AiAgentActionResult(
                action.type(), "rejected", "AI service or Bot context is closed."));
        }
        var accepted = context.enqueueTask(tickContext -> {
            if (!serviceActive.getAsBoolean() || tickContext.isClosed()) {
                return;
            }
            try {
                OptionalPluginBridge.dispatchBotAction(tickContext, action);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                LOGGER.warn("Could not dispatch AI action {} for Bot {}", action.type(), tickContext.getBotName(), failure);
            }
        });
        return CompletableFuture.completedFuture(new AiAgentActionResult(
            action.type(), accepted ? "queued" : "rejected",
            accepted ? "Queued on the Bot tick task queue." : "Bot task queue is closed."));
    }

    private static AiAgentActionResult dispatchSwarm(ValidatedAction action) {
        try {
            var detail = OptionalPluginBridge.dispatchSwarmAction(action);
            return new AiAgentActionResult(action.type(), "queued", detail);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            var cause = failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure;
            LOGGER.warn("Could not dispatch AI swarm action {}", action.type(), cause);
            var detail = cause.getMessage();
            if (detail == null || detail.isBlank()) {
                detail = "The swarm API rejected the action.";
            }
            return new AiAgentActionResult(action.type(), "rejected", truncate(detail));
        }
    }

    private static String truncate(String value) {
        return value.length() > 240 ? value.substring(0, 237) + "..." : value;
    }
}
