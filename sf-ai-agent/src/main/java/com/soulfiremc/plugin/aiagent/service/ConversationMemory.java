package com.soulfiremc.plugin.aiagent.service;

import com.soulfiremc.plugin.aiagent.api.AiAgentResponse;
import com.soulfiremc.sfcore.api.context.DisposableAttachment;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;

/** Per-Bot serialized, thread-safe memory containing at most six user/assistant turns. */
public final class ConversationMemory implements DisposableAttachment {
    private static final int MAX_TURNS = 6;

    private final ArrayDeque<Turn> turns = new ArrayDeque<>();
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
    private long nextId;
    private long generation;
    private boolean disposed;

    public synchronized CompletableFuture<AiAgentResponse> enqueue(
        String prompt,
        Executor executor,
        Function<List<ChatMessage>, CompletableFuture<AiAgentResponse>> request
    ) {
        if (disposed) {
            return CompletableFuture.failedFuture(new IllegalStateException("conversation memory has been disposed"));
        }
        var submittedGeneration = generation;
        var result = tail.thenComposeAsync(ignored -> {
            final Turn turn;
            final List<ChatMessage> requestMessages;
            synchronized (ConversationMemory.this) {
                if (disposed) {
                    throw new CompletionException(new IllegalStateException("conversation memory has been disposed"));
                }
                if (generation != submittedGeneration) {
                    turn = null;
                    requestMessages = List.of(new ChatMessage("user", prompt));
                } else {
                    turn = new Turn(++nextId, prompt, generation);
                    turns.addLast(turn);
                    trim();
                    requestMessages = snapshotMessages();
                }
            }

            final CompletableFuture<AiAgentResponse> pending;
            try {
                pending = request.apply(requestMessages);
            } catch (Throwable failure) {
                removeTurn(turn);
                return CompletableFuture.failedFuture(failure);
            }
            return pending.thenApply(response -> {
                completeTurn(turn, response.reply());
                return response;
            }).whenComplete((response, failure) -> {
                if (failure != null) {
                    removeTurn(turn);
                }
            });
        }, executor);
        tail = result.handle((response, failure) -> null);
        return result;
    }

    public synchronized void clear() {
        turns.clear();
        generation++;
    }

    @Override
    public synchronized void dispose() {
        disposed = true;
        turns.clear();
        generation++;
    }

    private synchronized void completeTurn(Turn turn, String reply) {
        if (disposed || turn == null || turn.generation != generation) {
            return;
        }
        for (var candidate : turns) {
            if (candidate.id == turn.id) {
                candidate.assistant = reply;
                return;
            }
        }
    }

    private synchronized void removeTurn(Turn turn) {
        if (turn == null) {
            return;
        }
        turns.removeIf(candidate -> candidate.id == turn.id);
    }

    private List<ChatMessage> snapshotMessages() {
        var result = new ArrayList<ChatMessage>(MAX_TURNS * 2);
        for (var turn : turns) {
            result.add(new ChatMessage("user", turn.user));
            if (turn.assistant != null && !turn.assistant.isBlank()) {
                result.add(new ChatMessage("assistant", turn.assistant));
            }
        }
        return List.copyOf(result);
    }

    private void trim() {
        while (turns.size() > MAX_TURNS) {
            turns.removeFirst();
        }
    }

    public record ChatMessage(String role, String content) {
    }

    private static final class Turn {
        private final long id;
        private final long generation;
        private final String user;
        private String assistant;

        private Turn(long id, String user, long generation) {
            this.id = id;
            this.generation = generation;
            this.user = user;
        }
    }
}
