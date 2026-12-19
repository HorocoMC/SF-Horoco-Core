package com.soulfiremc.sfcore.api.context;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BotContextCommandOutputTest {
    @Test
    void commandOutputIsScopedAndNestedRoutesAreRestored() {
        try (var context = new BotContext("ConsoleTestBot")) {
            var outerMessages = new ArrayList<String>();
            var innerMessages = new ArrayList<String>();
            java.util.function.Consumer<String> outer = outerMessages::add;
            java.util.function.Consumer<String> inner = innerMessages::add;

            assertNull(context.commandOutput());
            context.runWithCommandOutput(outer, () -> {
                assertSame(outer, context.commandOutput());
                context.sendCommandOutput("outer before");
                context.runWithCommandOutput(inner, () -> {
                    assertSame(inner, context.commandOutput());
                    context.sendCommandOutput("inner");
                });
                assertSame(outer, context.commandOutput());
                context.sendCommandOutput("outer after");
            });

            assertEquals(List.of("outer before", "outer after"), outerMessages);
            assertEquals(List.of("inner"), innerMessages);
            assertNull(context.commandOutput());
        }
    }

    @Test
    void commandOutputIsRestoredWhenTheCommandFails() {
        try (var context = new BotContext("ConsoleTestBot")) {
            assertThrows(IllegalStateException.class, () -> context.runWithCommandOutput(
                ignored -> { },
                () -> {
                    throw new IllegalStateException("expected test failure");
                }));
            assertNull(context.commandOutput());
        }
    }
}
