package com.soulfiremc.plugin.aiagent.service;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.soulfiremc.plugin.aiagent.api.AiAgentActionResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Strict full-document JSON/fence parser with a closed action vocabulary and safe fallback. */
public final class ActionPlanParser {
    /** Plain-text recovery is deliberately limited to exact emergency stop commands. */
    private static final Pattern SAFE_STOP_FALLBACK = Pattern.compile(
        "^(?:ACTION[ \\t]*:[ \\t]*)?(behavior\\.stop|elytra\\.stop)$", Pattern.CASE_INSENSITIVE);
    private static final int MAX_ACTIONS = 6;
    private static final int MAX_PLAYER_NAME = 64;
    private static final int MAX_WORLD_XZ = 30_000_000;
    private static final int MAX_WORLD_Y = 30_000;

    private ActionPlanParser() {
    }

    public static ParsedResponse parse(String raw, String botName) {
        if (raw == null || raw.length() > 128_000) {
            throw new IllegalArgumentException("AI response was empty or exceeded the 128 KB response limit");
        }
        var jsonText = stripCodeFences(raw);
        final JsonElement parsed;
        try {
            parsed = JsonParser.parseString(jsonText);
        } catch (RuntimeException malformed) {
            return degradedResponse(raw);
        }
        if (!parsed.isJsonObject()) {
            return degradedResponse(raw);
        }

        var root = parsed.getAsJsonObject();
        var reply = stringField(root, "reply", "message");
        if (reply == null) {
            reply = "";
        }
        reply = reply.strip();
        if (reply.length() > 2_000) {
            reply = reply.substring(0, 1_997) + "...";
        }

        var candidates = actionCandidates(root);
        var actions = new ArrayList<ValidatedAction>();
        var rejected = new ArrayList<AiAgentActionResult>();
        var count = Math.min(candidates.size(), MAX_ACTIONS);
        for (var index = 0; index < count; index++) {
            var candidate = candidates.get(index);
            try {
                actions.add(parseAction(candidate, botName));
            } catch (IllegalArgumentException invalid) {
                rejected.add(new AiAgentActionResult(actionName(candidate), "rejected", safeDetail(invalid.getMessage())));
            }
        }
        if (candidates.size() > MAX_ACTIONS) {
            rejected.add(new AiAgentActionResult("action_limit", "rejected",
                "Only the first " + MAX_ACTIONS + " actions were considered."));
        }
        if (reply.isBlank()) {
            reply = actions.isEmpty() ? "I couldn't determine a safe action." : "Understood. I'll queue the requested action.";
        }
        return new ParsedResponse(reply, List.copyOf(actions), List.copyOf(rejected));
    }

    /**
     * Malformed or non-object responses never produce movement/attack actions. A narrow full-line
     * fallback accepts only emergency stop directives; all other text degrades to a safe no-action reply.
     */
    private static ParsedResponse degradedResponse(String text) {
        if (text != null && text.length() <= 128) {
            var matcher = SAFE_STOP_FALLBACK.matcher(text.strip());
            if (matcher.matches()) {
                var type = normalizeType(matcher.group(1));
                return new ParsedResponse(
                    "I recognized a safe stop request in the non-JSON response.",
                    List.of(empty(type)),
                    List.of(new AiAgentActionResult("response_format", "rejected",
                        "Only an exact behavior.stop or elytra.stop directive is accepted as a plain-text fallback.")));
            }
        }
        return new ParsedResponse(
            "I couldn't safely interpret the AI response, so no actions were queued.",
            List.of(),
            List.of(new AiAgentActionResult("response_format", "rejected",
                "The response was not a JSON object; no game actions were executed.")));
    }

    /** Removes reasoning tags with a bounded linear scan rather than a backtracking regex. */
    private static String stripThinkBlocks(String raw) {
        StringBuilder output = null;
        var cursor = 0;
        var searchFrom = 0;
        while (searchFrom < raw.length()) {
            var opening = indexOfIgnoreCase(raw, "<think", searchFrom);
            if (opening < 0) {
                break;
            }
            var afterName = opening + 6;
            if (afterName < raw.length()
                && (Character.isLetterOrDigit(raw.charAt(afterName)) || raw.charAt(afterName) == '_')) {
                // The rejected token contains no further '<' opener inside its word suffix; skip
                // that suffix so repeated malformed prefixes cannot make this scan quadratic.
                searchFrom = afterName + 1;
                continue;
            }
            var openingEnd = findTagEnd(raw, afterName);
            if (openingEnd < 0) {
                if (output == null) {
                    output = new StringBuilder(raw.length());
                }
                output.append(raw, cursor, opening);
                return output.toString();
            }
            var closing = findClosingThink(raw, openingEnd + 1);
            if (closing < 0) {
                if (output == null) {
                    output = new StringBuilder(raw.length());
                }
                output.append(raw, cursor, opening);
                return output.toString();
            }
            var closingEnd = findTagEnd(raw, closing + 7);
            if (closingEnd < 0) {
                if (output == null) {
                    output = new StringBuilder(raw.length());
                }
                output.append(raw, cursor, opening);
                return output.toString();
            }
            if (output == null) {
                output = new StringBuilder(raw.length());
            }
            output.append(raw, cursor, opening);
            cursor = closingEnd + 1;
            searchFrom = cursor;
        }
        if (output == null) {
            return raw;
        }
        output.append(raw, cursor, raw.length());
        return output.toString();
    }

    private static int findClosingThink(String text, int searchFrom) {
        while (searchFrom < text.length()) {
            var closing = indexOfIgnoreCase(text, "</think", searchFrom);
            if (closing < 0) {
                return -1;
            }
            var afterName = closing + 7;
            if (afterName == text.length() || Character.isWhitespace(text.charAt(afterName))
                || text.charAt(afterName) == '>') {
                return closing;
            }
            // Skip the rejected closing-name suffix to keep adversarial repeated prefixes linear.
            searchFrom = afterName + 1;
        }
        return -1;
    }

    private static int findTagEnd(String text, int searchFrom) {
        char quote = 0;
        for (var index = searchFrom; index < text.length(); index++) {
            var character = text.charAt(index);
            if (quote != 0) {
                if (character == quote) {
                    quote = 0;
                }
            } else if (character == '\'' || character == '"') {
                quote = character;
            } else if (character == '>') {
                return index;
            }
        }
        return -1;
    }

    private static int indexOfIgnoreCase(String text, String needle, int start) {
        var lastStart = text.length() - needle.length();
        for (var index = Math.max(0, start); index <= lastStart; index++) {
            if (text.regionMatches(true, index, needle, 0, needle.length())) {
                return index;
            }
        }
        return -1;
    }

    static String stripCodeFences(String raw) {
        var text = stripThinkBlocks(raw).strip();
        if (!text.startsWith("```")) {
            return text;
        }

        var openingLineEnd = text.indexOf('\n', 3);
        if (openingLineEnd < 0
            || !text.substring(3, openingLineEnd).strip().matches("[A-Za-z0-9_-]*")) {
            return text;
        }
        var closingFence = text.indexOf("```", openingLineEnd + 1);
        if (closingFence < 0 || !text.substring(closingFence + 3).isBlank()) {
            return text;
        }

        // Only a complete JSON object (optionally inside one complete Markdown fence) is an
        // action plan. Do not extract object-looking substrings from prose or discard trailing
        // text: malformed/non-JSON replies may recover only through the exact safe-stop fallback.
        return text.substring(openingLineEnd + 1, closingFence).strip();
    }

    private static List<JsonElement> actionCandidates(JsonObject root) {
        var result = new ArrayList<JsonElement>();
        var value = root.get("actions");
        if (value != null && !value.isJsonNull()) {
            if (value.isJsonArray()) {
                for (var action : value.getAsJsonArray()) {
                    result.add(action);
                }
            } else if (value.isJsonObject() || value.isJsonPrimitive()) {
                result.add(value);
            } else {
                result.add(value);
            }
            return result;
        }

        var singular = root.get("action");
        if (singular != null && !singular.isJsonNull()) {
            if (singular.isJsonObject() || singular.isJsonArray()) {
                if (singular.isJsonArray()) {
                    for (var action : singular.getAsJsonArray()) {
                        result.add(action);
                    }
                } else {
                    result.add(singular);
                }
            } else {
                // Flat format: {"action":"noop", ...action arguments...}.
                result.add(root);
            }
        }
        return result;
    }

    private static ValidatedAction parseAction(JsonElement element, String botName) {
        if (element == null || element.isJsonNull()) {
            throw new IllegalArgumentException("action entry must not be null");
        }
        var object = new JsonObject();
        if (element.isJsonObject()) {
            object = element.getAsJsonObject();
        } else if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            object.addProperty("type", element.getAsString());
        } else {
            throw new IllegalArgumentException("action entry must be an object or action name");
        }
        var params = object;
        var parameters = object.get("parameters");
        if (parameters != null) {
            if (!parameters.isJsonObject()) {
                throw new IllegalArgumentException("parameters must be an object");
            }
            params = parameters.getAsJsonObject();
        }
        var type = normalizeType(stringField(object, "type", "action", "name"));
        if (type.isEmpty()) {
            type = normalizeType(stringField(params, "type", "action", "name"));
        }
        if (type.isEmpty()) {
            throw new IllegalArgumentException("action type is required");
        }

        return switch (type) {
            case "behavior.follow" -> action(type, requiredName(params, "target", "player"), null, null, null, null,
                null, 0, 0, 0, boundedNumber(params, 2.5D, 0.5D, 64.0D, "distance"), 0, 0, false, List.of(), "");
            case "behavior.goto" -> coordinates(type, params);
            case "behavior.attack" -> action(type, requiredName(params, "target", "player"), null, null, null, null,
                null, 0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "behavior.guard" -> action(type, requiredName(params, "target", "player"), null, null, null, null,
                null, 0, 0, 0, boundedNumber(params, 6.0D, 1.0D, 64.0D, "radius", "distance"), 0, 0,
                false, List.of(), "");
            case "behavior.stop" -> empty(type);
            case "elytra.fly_to" -> coordinates(type, params);
            case "elytra.follow" -> action(type, requiredName(params, "target", "player"), null, null, null, null,
                null, 0, 0, 0, boundedNumber(params, 8.0D, 2.0D, 64.0D, "distance"), 0, 0, false, List.of(), "");
            case "elytra.stop" -> empty(type);
            case "elytra.auto_rockets" -> action(type, null, null, null, null, null, null,
                0, 0, 0, 0, 0, 0, requiredBoolean(params, "enabled"), List.of(), "");
            case "swarm.start" -> swarmStart(params, botName);
            case "swarm.launch", "swarm.stop" -> empty(type);
            case "swarm.shape" -> action(type, null, null, null, null, null, requiredShape(params),
                0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "swarm.charge" -> action(type, requiredName(params, "target", "player"),
                optionalName(params, botName, "root", "subtree"), null, null, null, null,
                0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "swarm.reform" -> action(type, null, optionalName(params, botName, "root", "subtree"), null,
                null, null, null, 0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "swarm.tier" -> swarmTier(params);
            case "swarm.assign_parent" -> action(type, null, null, requiredName(params, "bot", "name", "child"),
                requiredName(params, "parent"), null, null, 0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "swarm.clear_parent" -> action(type, null, null, requiredName(params, "bot", "name", "child"),
                null, null, null, 0, 0, 0, 0, 0, 0, false, List.of(), "");
            case "noop" -> action(type, null, null, null, null, null, null,
                0, 0, 0, 0, 0, 0, false, List.of(), optionalName(params, "No game action requested.", "reason"));
            default -> throw new IllegalArgumentException("unsupported action type '" + type + "'");
        };
    }

    private static ValidatedAction coordinates(String type, JsonObject params) {
        var x = requiredNumber(params, "x");
        var y = requiredNumber(params, "y");
        var z = requiredNumber(params, "z");
        if (Math.abs(x) > MAX_WORLD_XZ || Math.abs(z) > MAX_WORLD_XZ || y < -2_048.0D || y > MAX_WORLD_Y) {
            throw new IllegalArgumentException("coordinates are outside supported Minecraft world bounds");
        }
        return action(type, null, null, null, null, null, null, x, y, z, 0, 0, 0, false, List.of(), "");
    }

    private static ValidatedAction swarmStart(JsonObject params, String botName) {
        var shape = optionalName(params, "square", "shape").toLowerCase(Locale.ROOT);
        requireShape(shape);
        var commander = optionalName(params, botName, "commander", "name");
        validateName(commander, "commander");
        var count = optionalInteger(params, 2, "count", "generals");
        if (count < 1 || count > 32) {
            throw new IllegalArgumentException("swarm general count must be between 1 and 32");
        }
        return action("swarm.start", null, null, commander, null, null, shape,
            0, 0, 0, 0, count, 0, false, List.of(), "");
    }

    private static ValidatedAction swarmTier(JsonObject params) {
        var tier = optionalInteger(params, -1, "tier");
        if (tier < 1 || tier > 32) {
            throw new IllegalArgumentException("swarm tier must be between 1 and 32");
        }
        var title = requiredName(params, "title");
        if (title.length() > 48) {
            throw new IllegalArgumentException("swarm tier title must be at most 48 characters");
        }
        var rosterElement = params.get("roster");
        if (rosterElement != null && !rosterElement.isJsonNull()) {
            if (!rosterElement.isJsonArray()) {
                throw new IllegalArgumentException("roster must be a JSON array of Bot names");
            }
            var rosterArray = rosterElement.getAsJsonArray();
            if (rosterArray.isEmpty() || rosterArray.size() > 128) {
                throw new IllegalArgumentException("roster must contain between 1 and 128 Bot names");
            }
            var roster = new ArrayList<String>();
            for (var name : rosterArray) {
                if (!name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()) {
                    throw new IllegalArgumentException("roster entries must be strings");
                }
                var checked = name.getAsString().strip();
                validateName(checked, "roster name");
                roster.add(checked);
            }
            if (params.has("count") || params.has("targetSize")) {
                throw new IllegalArgumentException("choose either a named roster or a count, not both");
            }
            return action("swarm.tier", null, null, null, null, title, null,
                0, 0, 0, 0, roster.size(), tier, false, roster, "");
        }
        var count = optionalInteger(params, -1, "count", "targetSize");
        if (count == Integer.MAX_VALUE) {
            return action("swarm.tier", null, null, null, null, title, null,
                0, 0, 0, 0, count, tier, false, List.of(), "");
        }
        if (count < 1 || count > 10_000) {
            throw new IllegalArgumentException("swarm tier count must be 1..10000 or 'all'");
        }
        return action("swarm.tier", null, null, null, null, title, null,
            0, 0, 0, 0, count, tier, false, List.of(), "");
    }

    private static String requiredShape(JsonObject params) {
        var shape = requiredName(params, "shape").toLowerCase(Locale.ROOT);
        requireShape(shape);
        return shape;
    }

    private static void requireShape(String shape) {
        if (!shape.equals("square") && !shape.equals("line") && !shape.equals("column") && !shape.equals("wedge")) {
            throw new IllegalArgumentException("shape must be square, line, column, or wedge");
        }
    }

    private static String requiredName(JsonObject object, String... keys) {
        var value = stringField(object, keys);
        if (value == null) {
            throw new IllegalArgumentException(keys[0] + " is required");
        }
        var checked = value.strip();
        validateName(checked, keys[0]);
        return checked;
    }

    private static String optionalName(JsonObject object, String fallback, String... keys) {
        var value = stringField(object, keys);
        if (value == null || value.isBlank()) {
            return fallback;
        }
        var checked = value.strip();
        validateName(checked, keys[0]);
        return checked;
    }

    private static void validateName(String value, String field) {
        if (value == null || value.isBlank() || value.length() > MAX_PLAYER_NAME) {
            throw new IllegalArgumentException(field + " must contain 1.." + MAX_PLAYER_NAME + " characters");
        }
        for (var index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                throw new IllegalArgumentException(field + " must not contain control characters");
            }
        }
    }

    private static double requiredNumber(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || value.isJsonNull()) {
            throw new IllegalArgumentException(key + " is required");
        }
        var number = numberValue(value, key);
        if (!Double.isFinite(number)) {
            throw new IllegalArgumentException(key + " must be a finite number");
        }
        return number;
    }

    private static double boundedNumber(JsonObject object, double fallback, double min, double max, String... keys) {
        var value = firstValue(object, keys);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        var number = numberValue(value, keys[0]);
        if (!Double.isFinite(number) || number < min || number > max) {
            throw new IllegalArgumentException(keys[0] + " must be between " + min + " and " + max);
        }
        return number;
    }

    private static double numberValue(JsonElement value, String name) {
        if (!value.isJsonPrimitive()) {
            throw new IllegalArgumentException(name + " must be a number");
        }
        var primitive = value.getAsJsonPrimitive();
        if (!primitive.isNumber() && !primitive.isString()) {
            throw new IllegalArgumentException(name + " must be a number");
        }
        try {
            return Double.parseDouble(primitive.getAsString());
        } catch (NumberFormatException malformed) {
            throw new IllegalArgumentException(name + " must be a number", malformed);
        }
    }

    private static int optionalInteger(JsonObject object, int fallback, String... keys) {
        var value = firstValue(object, keys);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            var text = value.getAsString().strip();
            if (text.equalsIgnoreCase("all") || text.equals("*")) {
                return Integer.MAX_VALUE;
            }
        }
        var number = numberValue(value, keys[0]);
        if (!Double.isFinite(number) || number != Math.rint(number)
            || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(keys[0] + " must be an integer");
        }
        return (int) number;
    }

    private static boolean requiredBoolean(JsonObject object, String key) {
        var value = object.get(key);
        if (value == null || value.isJsonNull()) {
            throw new IllegalArgumentException(key + " is required");
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
            return value.getAsBoolean();
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            var text = value.getAsString();
            if (text.equalsIgnoreCase("true") || text.equalsIgnoreCase("false")) {
                return Boolean.parseBoolean(text);
            }
        }
        throw new IllegalArgumentException(key + " must be true or false");
    }

    private static String stringField(JsonObject object, String... keys) {
        var value = firstValue(object, keys);
        if (value == null || value.isJsonNull()) {
            return null;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            return null;
        }
        return value.getAsString();
    }

    private static JsonElement firstValue(JsonObject object, String... keys) {
        for (var key : keys) {
            var value = object.get(key);
            if (value != null && !value.isJsonNull()) {
                return value;
            }
        }
        return null;
    }

    private static String normalizeType(String raw) {
        if (raw == null) {
            return "";
        }
        var type = raw.strip().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (type.startsWith("action.")) {
            type = type.substring("action.".length());
        }
        if (type.startsWith("behavior_")) {
            type = "behavior." + type.substring("behavior_".length());
        } else if (type.startsWith("elytra_")) {
            type = "elytra." + type.substring("elytra_".length());
        } else if (type.startsWith("swarm_")) {
            type = "swarm." + type.substring("swarm_".length());
        }
        return switch (type) {
            case "follow" -> "behavior.follow";
            case "goto", "go_to" -> "behavior.goto";
            case "attack" -> "behavior.attack";
            case "guard" -> "behavior.guard";
            case "stop", "stop_behavior" -> "behavior.stop";
            case "fly_to" -> "elytra.fly_to";
            case "fly_follow" -> "elytra.follow";
            case "fly_stop" -> "elytra.stop";
            case "auto_rockets" -> "elytra.auto_rockets";
            case "set_shape", "formation" -> "swarm.shape";
            case "configure_tier" -> "swarm.tier";
            case "assign" -> "swarm.assign_parent";
            case "clear_parent" -> "swarm.clear_parent";
            case "charge_subtree", "attack_subtree" -> "swarm.charge";
            case "reform_subtree" -> "swarm.reform";
            default -> type;
        };
    }

    private static String actionName(JsonElement candidate) {
        if (candidate != null && candidate.isJsonObject()) {
            var value = stringField(candidate.getAsJsonObject(), "type", "action", "name");
            if (value != null && !value.isBlank()) {
                return value.strip();
            }
        }
        if (candidate != null && candidate.isJsonPrimitive() && candidate.getAsJsonPrimitive().isString()) {
            return candidate.getAsString();
        }
        return "unknown";
    }

    private static String safeDetail(String detail) {
        if (detail == null || detail.isBlank()) {
            return "Action was rejected by validation.";
        }
        return detail.length() > 240 ? detail.substring(0, 237) + "..." : detail;
    }

    private static ValidatedAction empty(String type) {
        return action(type, null, null, null, null, null, null, 0, 0, 0, 0, 0, 0, false, List.of(), "");
    }

    private static ValidatedAction action(
        String type,
        String target,
        String root,
        String name,
        String parent,
        String title,
        String shape,
        double x,
        double y,
        double z,
        double distance,
        int count,
        int tier,
        boolean enabled,
        List<String> roster,
        String reason
    ) {
        return new ValidatedAction(type, target, root, name, parent, title, shape,
            x, y, z, distance, count, tier, enabled, roster, reason);
    }

    public record ParsedResponse(String reply, List<ValidatedAction> actions, List<AiAgentActionResult> rejectedActions) {
    }
}
