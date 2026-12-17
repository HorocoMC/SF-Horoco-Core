package com.soulfiremc.plugin.aiagent.config;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Flow;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class OpenAiCompatibleClientTest {
    @Test
    void usesBoundedFiveSecondConnectAndFifteenSecondResponseDeadlines() {
        assertEquals(Duration.ofSeconds(5), OpenAiCompatibleClient.CONNECT_TIMEOUT);
        assertEquals(Duration.ofSeconds(15), OpenAiCompatibleClient.RESPONSE_TIMEOUT);
    }

    @Test
    void boundedSubscriberConsumesTheWholeBodyAndRejectsOversizedResponses() {
        var body = new OpenAiCompatibleClient.LimitedBodySubscriber();
        body.onSubscribe(noOpSubscription());
        body.onNext(List.of(ByteBuffer.wrap("bounded response".getBytes(StandardCharsets.UTF_8))));
        body.onComplete();
        assertArrayEquals(
            "bounded response".getBytes(StandardCharsets.UTF_8),
            body.getBody().toCompletableFuture().join());

        var oversized = new OpenAiCompatibleClient.LimitedBodySubscriber();
        oversized.onSubscribe(noOpSubscription());
        oversized.onNext(List.of(ByteBuffer.allocate(128_001)));
        assertThrows(CompletionException.class, () -> oversized.getBody().toCompletableFuture().join());
    }

    @Test
    void extractsAssistantContentAndReasoningFromChatCompletion() {
        var reply = OpenAiCompatibleClient.extractAssistantMessage("""
            {"choices":[{"message":{
              "role":"assistant",
              "content":"{\\"reply\\":\\"Ready.\\",\\"actions\\":[]}",
              "reasoning_content":"Check the current Bot state first."
            }}]}
            """);

        assertEquals("{\"reply\":\"Ready.\",\"actions\":[]}", reply.content());
        assertEquals("Check the current Bot state first.", reply.reasoningContent());
    }

    @Test
    void extractsResponsesStyleTextAndReasoning() {
        var reply = OpenAiCompatibleClient.extractAssistantMessage("""
            {"output_text":"{\\"reply\\":\\"Done.\\",\\"actions\\":[]}",
             "reasoning_content":"No change was needed."}
            """);

        assertEquals("{\"reply\":\"Done.\",\"actions\":[]}", reply.content());
        assertEquals("No change was needed.", reply.reasoningContent());
    }

    @Test
    void concatenatesTextPartsFromAssistantContentArrays() {
        var reply = OpenAiCompatibleClient.extractAssistantMessage("""
            {"choices":[{"message":{
              "content":[{"type":"text","text":"{\\"reply\\":"},{"text":"\\"Done.\\",\\"actions\\":[]}"}]
            }}]}
            """);

        assertEquals("{\"reply\":\"Done.\",\"actions\":[]}", reply.content());
        assertEquals("", reply.reasoningContent());
    }

    @Test
    void onlyTransientHttpStatusesEnterNetworkBackoff() {
        assertTrue(OpenAiCompatibleClient.isRetryableStatusCode(408));
        assertTrue(OpenAiCompatibleClient.isRetryableStatusCode(429));
        assertTrue(OpenAiCompatibleClient.isRetryableStatusCode(503));
        assertFalse(OpenAiCompatibleClient.isRetryableStatusCode(400));
        assertFalse(OpenAiCompatibleClient.isRetryableStatusCode(401));
    }

    @Test
    void retryabilitySurvivesCompletionWrappersButNotPermanentProviderFailures() {
        var transientFailure = new OpenAiCompatibleClient.ProviderFailureException("unavailable", true, null);
        var permanentFailure = new OpenAiCompatibleClient.ProviderFailureException("unauthorized", false, null);

        assertTrue(OpenAiCompatibleClient.isRetryableProviderFailure(
            new java.util.concurrent.CompletionException(transientFailure)));
        assertFalse(OpenAiCompatibleClient.isRetryableProviderFailure(permanentFailure));
        assertFalse(OpenAiCompatibleClient.isRetryableProviderFailure(
            new IllegalArgumentException("bad config")));
    }

    @Test
    void rejectsOversizedProviderResponses() {
        assertThrows(IllegalStateException.class,
            () -> OpenAiCompatibleClient.extractAssistantMessage(" ".repeat(128_001)));
    }

    private static Flow.Subscription noOpSubscription() {
        return new Flow.Subscription() {
            @Override
            public void request(long count) {
            }

            @Override
            public void cancel() {
            }
        };
    }
}
