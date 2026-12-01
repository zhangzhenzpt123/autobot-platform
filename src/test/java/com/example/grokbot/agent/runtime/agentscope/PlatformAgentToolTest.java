package com.example.grokbot.agent.runtime.agentscope;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.agent.support.TestFixtures;
import com.example.grokbot.tool.ToolInvoker;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.tool.ToolCallParam;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class PlatformAgentToolTest {

    @Test
    void exposesSanitizedSchemaAndDelegatesToInvoker() {
        TestFixtures.FakeToolInvoker invoker = new TestFixtures.FakeToolInvoker();
        PlatformAgentTool tool = new PlatformAgentTool(TestFixtures.tool("fs.read"), invoker,
                TestFixtures.context("read a file"));

        assertEquals("fs_read", tool.getName());
        assertEquals("object", tool.getParameters().get("type"));
        assertTrue(tool.getDescription().contains("fs.read"));

        ToolResultBlock result = tool.callAsync(ToolCallParam.builder()
                        .toolUseBlock(new ToolUseBlock("call-1", "fs_read", Map.of()))
                        .input(Map.of("path", "/tmp/a.txt"))
                        .build())
                .block(Duration.ofSeconds(5));

        assertEquals(ToolResultState.SUCCESS, result.getState());
        assertEquals("call-1", result.getId());
        assertEquals("fs_read", result.getName());
        assertEquals("content of /tmp/a.txt", ((TextBlock) result.getOutput().get(0)).getText());
        assertEquals(1, invoker.invocations.size());
        assertEquals("fs.read", invoker.invocations.get(0).toolId());
        assertEquals("user-1", invoker.invocations.get(0).context().userId());
    }

    @Test
    void emptySchemaIsWrappedIntoAnObjectSchema() {
        com.example.grokbot.tool.domain.ToolDefinition bare =
                new com.example.grokbot.tool.domain.ToolDefinition("shell.exec", "shell.exec",
                        "Runs a command", null, null, Map.of(), null, java.util.List.of(), true,
                        Map.of(), java.time.Instant.now(), java.time.Instant.now());
        PlatformAgentTool tool = new PlatformAgentTool(bare, new TestFixtures.FakeToolInvoker(),
                TestFixtures.context("goal"));

        assertEquals("object", tool.getParameters().get("type"));
        assertTrue(tool.getParameters().containsKey("properties"));
    }

    @Test
    void toolFailureBecomesErrorResultBlock() {
        ToolInvoker failing = new ToolInvoker() {
            @Override
            public Mono<ToolExecutionResult> invoke(ToolInvocation invocation) {
                return Mono.just(ToolExecutionResult.failure("sandbox unavailable"));
            }

            @Override
            public Mono<ToolExecutionResult> resume(String approvalId,
                    com.example.grokbot.common.enums.ApprovalDecision decision) {
                return Mono.empty();
            }
        };
        PlatformAgentTool tool = new PlatformAgentTool(TestFixtures.tool("fs.read"), failing,
                TestFixtures.context("goal"));

        ToolResultBlock result = tool.callAsync(ToolCallParam.builder()
                        .toolUseBlock(new ToolUseBlock("call-2", "fs_read", Map.of()))
                        .input(Map.of())
                        .build())
                .block(Duration.ofSeconds(5));

        assertEquals(ToolResultState.ERROR, result.getState());
        assertTrue(((TextBlock) result.getOutput().get(0)).getText().contains("sandbox"));
    }

    @Test
    void invokerExceptionBecomesErrorResultBlock() {
        ToolInvoker failing = new ToolInvoker() {
            @Override
            public Mono<ToolExecutionResult> invoke(ToolInvocation invocation) {
                return Mono.error(new IllegalStateException("boom"));
            }

            @Override
            public Mono<ToolExecutionResult> resume(String approvalId,
                    com.example.grokbot.common.enums.ApprovalDecision decision) {
                return Mono.empty();
            }
        };
        PlatformAgentTool tool = new PlatformAgentTool(TestFixtures.tool("fs.read"), failing,
                TestFixtures.context("goal"));

        ToolResultBlock result = tool.callAsync(ToolCallParam.builder()
                        .toolUseBlock(new ToolUseBlock("call-3", "fs_read", Map.of()))
                        .input(Map.of())
                        .build())
                .block(Duration.ofSeconds(5));

        assertEquals(ToolResultState.ERROR, result.getState());
    }
}
