package com.soulfiremc.plugin.aiagent.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.soulfiremc.plugin.aiagent.service.AgentContextSnapshot;
import com.soulfiremc.plugin.aiagent.service.ConversationMemory.ChatMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Flow;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/** Reused OpenAI-compatible HTTP client with global in-flight limiting and one protocol downgrade. */
final class OpenAiCompatibleClient implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(OpenAiCompatibleClient.class);
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_RESPONSE_LENGTH = 128_000;
    private static final int RESPONSE_BUFFER_SIZE = 8_192;
    private static final int ZHIPU_MAX_TOKENS = 1_024;
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    static final Duration RESPONSE_TIMEOUT = Duration.ofSeconds(AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS);
    private static final Duration SHUTDOWN_WAIT = Duration.ofSeconds(5);
    private static final Semaphore IN_FLIGHT_REQUESTS = new Semaphore(2, true);

    private final HttpClient httpClient;
    private final AtomicBoolean closed = new AtomicBoolean();

    OpenAiCompatibleClient(ExecutorService virtualExecutor) {
        httpClient = HttpClient.newBuilder()
            .executor(virtualExecutor)
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    ProviderReply complete(
        AgentConfig config,
        AgentContextSnapshot context,
        List<ChatMessage> messages,
        boolean thinkForThisTurn
    ) {
        var acquired = false;
        try {
            IN_FLIGHT_REQUESTS.acquire();
            acquired = true;
            if (closed.get()) {
                throw new IllegalStateException("AI provider client is closed");
            }
            var response = sendOnce(config, context, messages, true, thinkForThisTurn);
            if ((response.statusCode() == 400 || response.statusCode() == 422)
                && rejectsOptionalFields(response.body())) {
                LOGGER.warn("AI provider rejected optional response_format/thinking fields; retrying once without them");
                response = sendOnce(config, context, messages, false, false);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                var statusCode = response.statusCode();
                throw new ProviderFailureException(
                    "AI provider returned HTTP status " + statusCode,
                    isRetryableStatusCode(statusCode),
                    null);
            }
            return extractAssistantMessage(response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ProviderFailureException("AI request was interrupted", false, interrupted);
        } finally {
            if (acquired) {
                IN_FLIGHT_REQUESTS.release();
            }
        }
    }

    private ProviderHttpResponse sendOnce(
        AgentConfig config,
        AgentContextSnapshot context,
        List<ChatMessage> messages,
        boolean includeOptionalFields,
        boolean thinkForThisTurn
    ) {
        if (closed.get()) {
            throw new IllegalStateException("AI provider client is closed");
        }
        var payload = buildPayload(config, context, messages, includeOptionalFields, thinkForThisTurn);
        var builder = HttpRequest.newBuilder(URI.create(config.endpoint()))
            .timeout(RESPONSE_TIMEOUT)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(payload), StandardCharsets.UTF_8));
        if (!config.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + config.apiKey());
        }
        var pendingResponse = httpClient.sendAsync(builder.build(), ignored -> new LimitedBodySubscriber());
        try {
            // sendAsync completes after this bounded subscriber consumes the entire response body;
            // the explicit wait therefore caps header + body time, not only time-to-first-byte.
            var response = pendingResponse.get(RESPONSE_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
            return new ProviderHttpResponse(
                response.statusCode(), new String(response.body(), StandardCharsets.UTF_8));
        } catch (InterruptedException interrupted) {
            pendingResponse.cancel(true);
            Thread.currentThread().interrupt();
            throw new ProviderFailureException("AI request was interrupted", false, interrupted);
        } catch (TimeoutException timeout) {
            pendingResponse.cancel(true);
            throw new ProviderFailureException(
                "AI provider response exceeded the fixed "
                    + AgentConfig.FIXED_RESPONSE_TIMEOUT_SECONDS + " second deadline",
                true,
                timeout);
        } catch (ExecutionException failure) {
            var cause = failure.getCause() == null ? failure : failure.getCause();
            throw new ProviderFailureException("AI provider request failed", isTransientTransportFailure(cause), cause);
        }
    }

    static JsonObject buildPayload(
        AgentConfig config,
        AgentContextSnapshot context,
        List<ChatMessage> messages,
        boolean includeOptionalFields,
        boolean thinkForThisTurn
    ) {
        var payload = new JsonObject();
        payload.addProperty("model", config.model());
        payload.addProperty("temperature", config.temperature());
        payload.addProperty("stream", false);
        var zhipuEndpoint = isZhipuEndpoint(config.endpoint());
        if (zhipuEndpoint) {
            payload.addProperty("max_tokens", ZHIPU_MAX_TOKENS);
        }
        if (includeOptionalFields) {
            var format = new JsonObject();
            format.addProperty("type", "json_object");
            payload.add("response_format", format);
            if (zhipuEndpoint) {
                var thinkingMode = thinkForThisTurn
                    ? "enabled"
                    : config.zhipuThinkingDisabled() ? "disabled" : null;
                if (thinkingMode != null) {
                    var thinking = new JsonObject();
                    thinking.addProperty("type", thinkingMode);
                    payload.add("thinking", thinking);
                }
            }
        }

        var jsonMessages = new JsonArray();
        addMessage(jsonMessages, "system", context.systemPrompt());
        for (var message : messages) {
            addMessage(jsonMessages, message.role(), message.content());
        }
        payload.add("messages", jsonMessages);
        return payload;
    }

    static boolean rejectsOptionalFields(String body) {
        if (body == null) {
            return false;
        }
        var lower = body.toLowerCase(Locale.ROOT);
        return lower.contains("response_format") || lower.contains("json_object") || lower.contains("thinking");
    }

    static boolean isZhipuEndpoint(String endpoint) {
        final String host;
        try {
            host = URI.create(endpoint).getHost();
        } catch (IllegalArgumentException malformed) {
            return false;
        }
        if (host == null) {
            return false;
        }
        var normalizedHost = host.toLowerCase(Locale.ROOT);
        return normalizedHost.equals("bigmodel.cn") || normalizedHost.endsWith(".bigmodel.cn");
    }

    static ProviderReply extractAssistantMessage(String responseBody) {
        if (responseBody == null || responseBody.length() > MAX_RESPONSE_LENGTH) {
            throw new IllegalStateException("AI provider response was empty or exceeded 128 KB");
        }
        final JsonElement parsed;
        try {
            parsed = JsonParser.parseString(responseBody);
        } catch (RuntimeException malformed) {
            throw new IllegalStateException("AI provider returned malformed JSON", malformed);
        }
        if (!parsed.isJsonObject()) {
            throw new IllegalStateException("AI provider response did not contain a JSON object");
        }
        var root = parsed.getAsJsonObject();
        var outputText = root.get("output_text");
        if (outputText != null && outputText.isJsonPrimitive() && outputText.getAsJsonPrimitive().isString()) {
            return new ProviderReply(outputText.getAsString(), textValue(root.get("reasoning_content")));
        }
        var choices = root.getAsJsonArray("choices");
        if (choices == null || choices.isEmpty() || !choices.get(0).isJsonObject()) {
            throw new IllegalStateException("AI provider response did not contain a chat completion");
        }
        var message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
        if (message == null) {
            throw new IllegalStateException("AI provider response did not contain an assistant message");
        }
        var content = message.get("content");
        if (content == null || content.isJsonNull()) {
            throw new IllegalStateException("AI provider returned an empty assistant message");
        }
        var contentText = textValue(content);
        if (contentText.isBlank()) {
            throw new IllegalStateException("AI provider returned an empty assistant message");
        }
        return new ProviderReply(contentText, textValue(message.get("reasoning_content")));
    }

    private static String textValue(JsonElement value) {
        if (value == null || value.isJsonNull()) {
            return "";
        }
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return value.getAsString();
        }
        if (!value.isJsonArray()) {
            return "";
        }
        var text = new StringBuilder();
        for (var part : value.getAsJsonArray()) {
            if (part.isJsonPrimitive() && part.getAsJsonPrimitive().isString()) {
                text.append(part.getAsString());
            } else if (part.isJsonObject()) {
                var itemText = part.getAsJsonObject().get("text");
                if (itemText != null && itemText.isJsonPrimitive() && itemText.getAsJsonPrimitive().isString()) {
                    text.append(itemText.getAsString());
                }
            }
        }
        return text.toString();
    }

    private static void addMessage(JsonArray messages, String role, String content) {
        var item = new JsonObject();
        item.addProperty("role", role);
        item.addProperty("content", content);
        messages.add(item);
    }

    static boolean isRetryableStatusCode(int statusCode) {
        return statusCode == 408 || statusCode == 429 || statusCode >= 500 && statusCode < 600;
    }

    private static boolean isTransientTransportFailure(Throwable failure) {
        var current = failure;
        var transportFailure = false;
        while (current != null) {
            if (current instanceof ResponseTooLargeException) {
                return false;
            }
            if (current instanceof IOException || current instanceof TimeoutException) {
                transportFailure = true;
            }
            var cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return transportFailure;
    }

    static boolean isRetryableProviderFailure(Throwable failure) {
        var current = failure;
        while (current != null) {
            if (current instanceof ProviderFailureException providerFailure) {
                return providerFailure.retryable();
            }
            var cause = current.getCause();
            if (cause == current) {
                break;
            }
            current = cause;
        }
        return false;
    }

    private static final class ResponseTooLargeException extends IOException {
        private ResponseTooLargeException(String message) {
            super(message);
        }
    }

    static final class ProviderFailureException extends IllegalStateException {
        private final boolean retryable;

        ProviderFailureException(String message, boolean retryable, Throwable cause) {
            super(message, cause);
            this.retryable = retryable;
        }

        boolean retryable() {
            return retryable;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        httpClient.shutdown();
        try {
            if (!httpClient.awaitTermination(SHUTDOWN_WAIT)) {
                httpClient.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            httpClient.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream output = new ByteArrayOutputStream(RESPONSE_BUFFER_SIZE);
        private final byte[] transferBuffer = new byte[RESPONSE_BUFFER_SIZE];
        private Flow.Subscription subscription;

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription nextSubscription) {
            if (subscription != null || body.isDone()) {
                nextSubscription.cancel();
                return;
            }
            subscription = nextSubscription;
            nextSubscription.request(1L);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) {
                return;
            }
            try {
                for (var buffer : buffers) {
                    if (buffer.remaining() > MAX_RESPONSE_LENGTH - output.size()) {
                        fail(new ResponseTooLargeException("AI provider response exceeded 128 KB"));
                        return;
                    }
                    while (buffer.hasRemaining()) {
                        var count = Math.min(buffer.remaining(), transferBuffer.length);
                        buffer.get(transferBuffer, 0, count);
                        output.write(transferBuffer, 0, count);
                    }
                }
                subscription.request(1L);
            } catch (RuntimeException failure) {
                fail(failure);
            }
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            body.complete(output.toByteArray());
        }

        private void fail(Throwable failure) {
            var currentSubscription = subscription;
            if (currentSubscription != null) {
                currentSubscription.cancel();
            }
            body.completeExceptionally(failure);
        }
    }

    private record ProviderHttpResponse(int statusCode, String body) {
    }

    record ProviderReply(String content, String reasoningContent) {
        ProviderReply {
            content = content == null ? "" : content;
            reasoningContent = reasoningContent == null ? "" : reasoningContent;
        }
    }
}
