package com.example.grokbot.tool.executor;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.sandbox.LocalSandboxRuntime;
import com.example.grokbot.sandbox.domain.SandboxProperties;
import com.example.grokbot.sandbox.repository.DocumentSandboxInstanceRepository;
import com.example.grokbot.tool.TestProviders;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tool calls must share one sandbox workspace; otherwise files written by one tool disappear. */
class SandboxSupportTest {

    @TempDir
    Path tempDir;

    @Test
    void reusesOneDefaultSandboxAcrossToolCalls() {
        LocalSandboxRuntime runtime = new LocalSandboxRuntime(
                new DocumentSandboxInstanceRepository(new InMemoryDocumentStore()),
                new SandboxProperties(tempDir.resolve("sandboxes").toString(), Duration.ofSeconds(10),
                        8192, false, List.of()),
                Optional.empty(), Optional.of(Clock.systemUTC()));
        ToolExecutionContext context = new ToolExecutionContext("user-1", "bot-1", null, null, null,
                null, Map.of());

        String first = SandboxSupport.sandboxId(TestProviders.provider(runtime), context).block();
        String second = SandboxSupport.sandboxId(TestProviders.provider(runtime), context).block();

        assertThat(first).isNotBlank();
        assertThat(second).isEqualTo(first);
    }
}
