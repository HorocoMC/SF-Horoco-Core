package com.soulfiremc.plugin.aiagent.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class OpenAiCompatibleClientTest {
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
    void rejectsOversizedProviderResponses() {
        assertThrows(IllegalStateException.class,
            () -> OpenAiCompatibleClient.extractAssistantMessage(" ".repeat(128_001)));
    }
}
