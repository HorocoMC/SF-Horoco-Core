package com.soulfiremc.plugin.aiagent.command;

import com.soulfiremc.sfcore.api.command.CommandArgument;
import com.soulfiremc.sfcore.api.command.CommandInvocation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class AiCommandTest {
    @Test
    void recognizesThinkAsACommandOptionAndKeepsItOneTurnOnly() {
        var invocation = invocation("--think", "move", "carefully");

        assertTrue(AiCommand.isThinkingRequested(invocation));
        assertFalse(AiCommand.isThinkingRequested(invocation("move", "carefully")));
        assertFalse(AiCommand.isThinkingRequested(invocation("--think=off", "move")));
    }

    @Test
    void rejectsUnsupportedThinkOptionValues() {
        assertThrows(IllegalArgumentException.class,
            () -> AiCommand.isThinkingRequested(invocation("--think=maybe", "move")));
    }

    private static CommandInvocation invocation(String... tokens) {
        var arguments = new java.util.ArrayList<CommandArgument>(tokens.length);
        for (var token : tokens) {
            arguments.add(CommandArgument.parse(token));
        }
        return new CommandInvocation("#", "ai", List.copyOf(arguments));
    }
}
