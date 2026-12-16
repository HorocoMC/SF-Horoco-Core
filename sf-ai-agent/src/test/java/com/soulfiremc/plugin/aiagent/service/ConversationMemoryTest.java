package com.soulfiremc.plugin.aiagent.service;

import com.soulfiremc.plugin.aiagent.api.AiAgentResponse;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class ConversationMemoryTest {
    @Test
    void retainsOnlySixCompletedTurns() {
        var memory = new ConversationMemory();
        for (var index = 0; index < 8; index++) {
            var prompt = "question-" + index;
            var answer = "answer-" + index;
            memory.enqueue(prompt, Runnable::run, messages -> CompletableFuture.completedFuture(
                new AiAgentResponse(answer, List.of()))).join();
        }

        memory.enqueue("question-final", Runnable::run, messages -> {
            assertEquals(11, messages.size());
            assertEquals("question-3", messages.getFirst().content());
            assertEquals("question-final", messages.getLast().content());
            return CompletableFuture.completedFuture(new AiAgentResponse("answer-final", List.of()));
        }).join();
    }
}
