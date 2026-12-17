package com.soulfiremc.plugin.aiagent.config;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigSnapshot;
import com.soulfiremc.plugin.aiagent.api.AiAgentConfigUpdate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Loads, validates, masks, and atomically persists config/sf-ai-agent.json. */
final class AiAgentConfigStore {
    private static final Logger LOGGER = LoggerFactory.getLogger(AiAgentConfigStore.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Pattern PROVIDER_ID = Pattern.compile("[a-zA-Z0-9][a-zA-Z0-9._-]{0,63}");
    private static final int MAX_WHITELIST_SIZE = 100;

    private final Path path;
    private volatile AgentConfig current;

    public AiAgentConfigStore() {
        this(Path.of("config", "sf-ai-agent.json"));
    }

    public AiAgentConfigStore(Path path) {
        this.path = path.toAbsolutePath().normalize();
        this.current = load();
    }

    public Path path() {
        return path;
    }

    AgentConfig current() {
        return current;
    }

    public AiAgentConfigSnapshot snapshot() {
        return current.maskedSnapshot();
    }

    /** Validates and saves the complete patch before publishing it to concurrent readers. */
    public synchronized AiAgentConfigSnapshot update(AiAgentConfigUpdate patch) {
        if (patch == null) {
            throw new IllegalArgumentException("configuration update must not be null");
        }
        if (patch.timeoutSeconds() != null
            && patch.timeoutSeconds() != AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("AI response timeout is fixed at "
                + AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS + " seconds");
        }
        var old = current;
        var next = new AgentConfig(
            patch.provider() == null ? old.provider() : patch.provider().strip(),
            patch.endpoint() == null ? old.endpoint() : patch.endpoint().strip(),
            patch.model() == null ? old.model() : patch.model().strip(),
            patch.apiKey() == null ? old.apiKey() : patch.apiKey().strip(),
            patch.temperature() == null ? old.temperature() : patch.temperature(),
            patch.timeoutSeconds() == null ? old.timeoutSeconds() : patch.timeoutSeconds(),
            patch.chatTriggerEnabled() == null ? old.chatTriggerEnabled() : patch.chatTriggerEnabled(),
            patch.senderWhitelist() == null ? old.senderWhitelist() : patch.senderWhitelist(),
            patch.wakeWord() == null ? old.wakeWord() : patch.wakeWord().strip(),
            patch.cooldownSeconds() == null ? old.cooldownSeconds() : patch.cooldownSeconds(),
            patch.zhipuThinkingDisabled() == null ? old.zhipuThinkingDisabled() : patch.zhipuThinkingDisabled()
        );
        validate(next);
        persistOrThrow(next);
        current = next;
        return next.maskedSnapshot();
    }

    /** Applies a named OpenAI-compatible endpoint preset while retaining the user's API key. */
    public synchronized AiAgentConfigSnapshot applyPreset(String name) {
        if (name == null) {
            throw new IllegalArgumentException("provider preset must not be null");
        }
        var normalized = name.strip().toLowerCase(Locale.ROOT);
        var preset = switch (normalized) {
            case "openai" -> new ProviderPreset("openai", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini", null);
            case "openrouter" -> new ProviderPreset(
                "openrouter", "https://openrouter.ai/api/v1/chat/completions", "openai/gpt-4o-mini", null);
            case "groq" -> new ProviderPreset(
                "groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile", null);
            case "ollama" -> new ProviderPreset(
                "ollama", "http://localhost:11434/v1/chat/completions", "llama3.2", null);
            case "zhipu" -> new ProviderPreset(
                "zhipu", "https://open.bigmodel.cn/api/paas/v4/chat/completions", "glm-4.7-flash", 0.1D);
            default -> throw new IllegalArgumentException("Unknown provider preset. Choose openai, openrouter, groq, ollama, or zhipu.");
        };
        var old = current;
        var next = new AgentConfig(
            preset.provider(), preset.endpoint(), preset.model(), old.apiKey(),
            preset.temperature() == null ? old.temperature() : preset.temperature(),
            old.timeoutSeconds(), old.chatTriggerEnabled(), old.senderWhitelist(), old.wakeWord(), old.cooldownSeconds(),
            old.zhipuThinkingDisabled());
        validate(next);
        persistOrThrow(next);
        current = next;
        return next.maskedSnapshot();
    }

    private AgentConfig load() {
        if (!Files.exists(path)) {
            var defaults = AgentConfig.defaults();
            try {
                persist(defaults);
            } catch (IOException | RuntimeException failure) {
                LOGGER.warn("Could not write default AI-agent config to {}", path, failure);
            }
            return defaults;
        }

        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            var parsed = JsonParser.parseReader(reader);
            if (!parsed.isJsonObject()) {
                throw new IllegalArgumentException("config root must be a JSON object");
            }
            var root = parsed.getAsJsonObject();
            var defaults = AgentConfig.defaults();
            var loaded = new AgentConfig(
                stringValue(root, "provider", defaults.provider()),
                stringValue(root, "endpoint", defaults.endpoint()),
                stringValue(root, "model", defaults.model()),
                stringValue(root, "apiKey", defaults.apiKey()),
                doubleValue(root, "temperature", defaults.temperature()),
                intValue(root, "timeoutSeconds", defaults.timeoutSeconds()),
                booleanValue(root, "chatTriggerEnabled", defaults.chatTriggerEnabled()),
                stringList(root, "senderWhitelist", defaults.senderWhitelist()),
                stringValue(root, "wakeWord", defaults.wakeWord()),
                intValue(root, "cooldownSeconds", defaults.cooldownSeconds()),
                booleanValue(root, "zhipuThinkingDisabled", defaults.zhipuThinkingDisabled())
            );
            validate(loaded);
            return loaded;
        } catch (IOException | RuntimeException failure) {
            LOGGER.warn("Could not read AI-agent config at {}; restoring safe defaults", path, failure);
            var defaults = AgentConfig.defaults();
            try {
                persist(defaults);
            } catch (IOException | RuntimeException saveFailure) {
                LOGGER.warn("Could not persist default AI-agent config to {}", path, saveFailure);
            }
            return defaults;
        }
    }

    private void persistOrThrow(AgentConfig config) {
        try {
            persist(config);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not save AI-agent config to " + path, failure);
        }
    }

    private void persist(AgentConfig config) throws IOException {
        var root = new JsonObject();
        root.addProperty("provider", config.provider());
        root.addProperty("endpoint", config.endpoint());
        root.addProperty("model", config.model());
        root.addProperty("apiKey", config.apiKey());
        root.addProperty("temperature", config.temperature());
        root.addProperty("timeoutSeconds", config.timeoutSeconds());
        root.addProperty("chatTriggerEnabled", config.chatTriggerEnabled());
        var whitelist = new JsonArray();
        for (var sender : config.senderWhitelist()) {
            whitelist.add(sender);
        }
        root.add("senderWhitelist", whitelist);
        root.addProperty("wakeWord", config.wakeWord());
        root.addProperty("cooldownSeconds", config.cooldownSeconds());
        root.addProperty("zhipuThinkingDisabled", config.zhipuThinkingDisabled());

        var parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        var temporary = createPrivateTemporaryFile(parent == null ? Path.of(".") : parent);
        try {
            Files.writeString(temporary, GSON.toJson(root), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private Path createPrivateTemporaryFile(Path parent) throws IOException {
        try {
            return Files.createTempFile(parent, "sf-ai-agent-", ".json.tmp",
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } catch (UnsupportedOperationException unsupported) {
            return Files.createTempFile(parent, "sf-ai-agent-", ".json.tmp");
        }
    }

    private static void validate(AgentConfig config) {
        if (config.provider().isBlank() || config.provider().length() > 64
            || !PROVIDER_ID.matcher(config.provider()).matches()) {
            throw new IllegalArgumentException("provider must be a 1..64 character identifier");
        }
        validateEndpoint(config.endpoint());
        validateText(config.model(), 128, "model");
        if (config.apiKey().length() > 1_024 || hasControlCharacters(config.apiKey())) {
            throw new IllegalArgumentException("API key must be at most 1024 characters and contain no control characters");
        }
        if (!Double.isFinite(config.temperature()) || config.temperature() < 0.0D || config.temperature() > 2.0D) {
            throw new IllegalArgumentException("temperature must be between 0 and 2");
        }
        if (config.timeoutSeconds() != AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("response timeout must be fixed at "
                + AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS + " seconds");
        }
        if (config.senderWhitelist().size() > MAX_WHITELIST_SIZE) {
            throw new IllegalArgumentException("sender whitelist may contain at most " + MAX_WHITELIST_SIZE + " names");
        }
        var seen = new HashSet<String>();
        for (var sender : config.senderWhitelist()) {
            validateText(sender, 64, "whitelist sender");
            if (sender.equals("*") || !seen.add(sender.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("sender whitelist must contain unique player names, not '*'");
            }
        }
        validateText(config.wakeWord(), 32, "wake word");
        for (var index = 0; index < config.wakeWord().length(); index++) {
            if (Character.isWhitespace(config.wakeWord().charAt(index))) {
                throw new IllegalArgumentException("wake word must not contain whitespace");
            }
        }
        if (config.cooldownSeconds() < 1 || config.cooldownSeconds() > 3_600) {
            throw new IllegalArgumentException("cooldown must be between 1 and 3600 seconds");
        }
    }

    private static void validateEndpoint(String endpoint) {
        validateText(endpoint, 2_048, "endpoint");
        final URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (IllegalArgumentException malformed) {
            throw new IllegalArgumentException("endpoint must be a valid absolute HTTP(S) URL", malformed);
        }
        var scheme = uri.getScheme();
        if (!uri.isAbsolute() || uri.getHost() == null
            || !("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
            || uri.getUserInfo() != null || uri.getFragment() != null || uri.getRawQuery() != null) {
            throw new IllegalArgumentException("endpoint must be an absolute HTTP(S) URL without credentials, query, or fragment");
        }
    }

    private static void validateText(String value, int maxLength, String field) {
        if (value == null || value.isBlank() || value.length() > maxLength || hasControlCharacters(value)) {
            throw new IllegalArgumentException(field + " must contain 1.." + maxLength + " printable characters");
        }
    }

    private static boolean hasControlCharacters(String value) {
        for (var index = 0; index < value.length(); index++) {
            if (Character.isISOControl(value.charAt(index))) {
                return true;
            }
        }
        return false;
    }

    private static String stringValue(JsonObject root, String key, String fallback) {
        var value = root.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(key + " must be a string");
        }
        return value.getAsString();
    }

    private static double doubleValue(JsonObject root, String key, double fallback) {
        var value = root.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " must be a number");
        }
        return value.getAsDouble();
    }

    private static int intValue(JsonObject root, String key, int fallback) {
        var value = root.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        var number = value.getAsDouble();
        if (!Double.isFinite(number) || number != Math.rint(number)
            || number < Integer.MIN_VALUE || number > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(key + " must be an integer");
        }
        return (int) number;
    }

    private static boolean booleanValue(JsonObject root, String key, boolean fallback) {
        var value = root.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException(key + " must be a boolean");
        }
        return value.getAsBoolean();
    }

    private static List<String> stringList(JsonObject root, String key, List<String> fallback) {
        var value = root.get(key);
        if (value == null || value.isJsonNull()) {
            return fallback;
        }
        if (!value.isJsonArray()) {
            throw new IllegalArgumentException(key + " must be a JSON array");
        }
        var result = new ArrayList<String>();
        for (JsonElement element : value.getAsJsonArray()) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(key + " entries must be strings");
            }
            result.add(element.getAsString());
        }
        return List.copyOf(result);
    }

    private record ProviderPreset(String provider, String endpoint, String model, Double temperature) {
    }
}
