package com.soulfiremc.plugin.aiagent.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertTrue;

final class AiAgentServiceLifecycleTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void closingServiceTerminatesItsRequestExecutor() {
        var executor = Executors.newVirtualThreadPerTaskExecutor();
        var service = new AiAgentService(
            new AiAgentConfigStore(temporaryDirectory.resolve("sf-ai-agent.json")), executor);

        service.close();

        assertTrue(executor.isShutdown());
        assertTrue(executor.isTerminated());
    }
}
