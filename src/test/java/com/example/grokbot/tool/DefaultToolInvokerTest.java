package com.example.grokbot.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.approval.ApprovalService;
import com.example.grokbot.common.enums.ApprovalDecision;
import com.example.grokbot.common.enums.RiskLevel;
import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.event.PlatformEventService;
import com.example.grokbot.infrastructure.persistence.DocumentStore;
import com.example.grokbot.infrastructure.persistence.InMemoryDocumentStore;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.domain.PolicyDecision;
import com.example.grokbot.tool.domain.ToolCategory;
import com.example.grokbot.tool.domain.ToolDefinition;
import com.example.grokbot.tool.domain.ToolExecutionContext;
import com.example.grokbot.tool.domain.ToolExecutionResult;
import com.example.grokbot.tool.domain.ToolInvocation;
import com.example.grokbot.tool.executor.ToolDefinitions;
import com.example.grokbot.tool.executor.ToolExecutorCatalog;
import com.example.grokbot.tool.idempotency.DocumentIdempotencyStore;
import com.example.grokbot.tool.idempotency.IdempotencyStore;
import com.example.grokbot.tool.invoker.DefaultToolInvoker;
import com.example.grokbot.tool.registry.DefaultToolRegistry;
import com.example.grokbot.tool.registry.DocumentToolRepository;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

class DefaultToolInvokerTest {

    private static final String TOOL_ID = "test.tool";
    private static final String USER = "user-1";

    private DocumentStore store;
    private DefaultToolRegistry registry;
    private ToolProperties properties;
    private IdempotencyStore idempotencyStore;
    private CountingExecutor executor;

    @BeforeEach
    void setUp() {
        store = new InMemoryDocumentStore();
        registry = new DefaultToolRegistry(new DocumentToolRepository(store));
        properties = new ToolProperties();
        idempotencyStore = new DocumentIdempotencyStore(store);
        executor = new CountingExecutor(TOOL_ID);
    }

    @Test
    void lowRiskToolWithoutPolicyIsAllowed() {
        register(RiskLevel.LOW);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, null)))
                .assertNext(result -> {
                    assertTrue(result.success());
                    assertEquals(1, executor.calls());
                })
                .verifyComplete();
    }

    @Test
    void highRiskToolWithoutPolicySuspendsThenResumes() {
        register(RiskLevel.HIGH);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());

        ToolExecutionResult approvalResult = invoker.invoke(invocation(TOOL_ID, null))
                .blockOptional().orElseThrow();
        assertFalse(approvalResult.success());
        assertTrue(approvalResult.error().startsWith("APPROVAL_REQUIRED"), approvalResult.error());
        assertNotNull(approvalResult.metadata().get("approvalId"));
        assertEquals(true, approvalResult.metadata().get("requiresApproval"));
        assertEquals(0, executor.calls(), "suspended tool must not execute");

        String approvalId = String.valueOf(approvalResult.metadata().get("approvalId"));
        StepVerifier.create(invoker.resume(approvalId, ApprovalDecision.ALLOW_ONCE))
                .assertNext(result -> {
                    assertTrue(result.success());
                    assertEquals(1, executor.calls());
                })
                .verifyComplete();

        StepVerifier.create(invoker.resume(approvalId, ApprovalDecision.ALLOW_ONCE))
                .expectError(NotFoundException.class)
                .verify();
    }

    @Test
    void deniedApprovalDoesNotExecute() {
        register(RiskLevel.HIGH);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());
        ToolExecutionResult approvalResult = invoker.invoke(invocation(TOOL_ID, null))
                .blockOptional().orElseThrow();
        String approvalId = String.valueOf(approvalResult.metadata().get("approvalId"));

        StepVerifier.create(invoker.resume(approvalId, ApprovalDecision.DENY))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("DENIED"), result.error());
                    assertEquals(0, executor.calls());
                })
                .verifyComplete();
    }

    @Test
    void policyDenyReturnsDeniedResultWithoutExecuting() {
        register(RiskLevel.LOW);
        ToolPolicy policy = (invocation, definition) -> Mono.just(PolicyDecision.deny("blocked by test"));
        DefaultToolInvoker invoker = invoker(TestProviders.provider(policy));

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, null)))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("DENIED"), result.error());
                    assertEquals(0, executor.calls());
                })
                .verifyComplete();
    }

    @Test
    void policyApprovalWithApprovalIdSuspendsAndResumesWithoutCreatingAnotherRequest() {
        register(RiskLevel.LOW);
        ToolPolicy policy = (invocation, definition) ->
                Mono.just(PolicyDecision.requireApproval("apr-existing", "needs review"));
        DefaultToolInvoker invoker = invoker(TestProviders.provider(policy));

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, null)))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertEquals("apr-existing", result.metadata().get("approvalId"));
                    assertEquals(0, executor.calls());
                })
                .verifyComplete();

        StepVerifier.create(invoker.resume("apr-existing", ApprovalDecision.ALLOW_ONCE))
                .assertNext(result -> {
                    assertTrue(result.success());
                    assertEquals(1, executor.calls());
                })
                .verifyComplete();
    }

    @Test
    void approvalRequiredWithoutApprovalIdFailsClosed() {
        register(RiskLevel.LOW);
        ToolPolicy policy = (invocation, definition) ->
                Mono.just(PolicyDecision.requireApproval(null, "needs review"));
        DefaultToolInvoker invoker = invoker(TestProviders.provider(policy));

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, null)))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertEquals(0, executor.calls());
                    assertFalse(result.metadata().containsKey("approvalId"));
                })
                .verifyComplete();
    }

    @Test
    void idempotencyKeyReplaysCompletedResult() {
        register(RiskLevel.LOW);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, "key-1")))
                .assertNext(result -> assertTrue(result.success()))
                .verifyComplete();
        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, "key-1")))
                .assertNext(result -> assertTrue(result.success()))
                .verifyComplete();
        assertEquals(1, executor.calls(), "second call with the same key must be replayed");
    }

    @Test
    void tenantIsRequired() {
        register(RiskLevel.LOW);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());
        ToolInvocation noTenant = new ToolInvocation(TOOL_ID, Map.of(),
                new ToolExecutionContext(null, "bot-1", null, null, null, null, Map.of()), null);

        StepVerifier.create(invoker.invoke(noTenant))
                .expectError(InvalidRequestException.class)
                .verify();
    }

    @Test
    void disabledToolIsRejected() {
        register(RiskLevel.LOW);
        DefaultToolInvoker invoker = invoker(TestProviders.empty());
        StepVerifier.create(registry.setEnabled(TOOL_ID, false))
                .assertNext(tool -> assertFalse(tool.enabled()))
                .verifyComplete();

        StepVerifier.create(invoker.invoke(invocation(TOOL_ID, null)))
                .assertNext(result -> {
                    assertFalse(result.success());
                    assertTrue(result.error().contains("disabled"), result.error());
                    assertEquals(0, executor.calls());
                })
                .verifyComplete();
    }

    private DefaultToolInvoker invoker(ObjectProvider<ToolPolicy> policy) {
        return new DefaultToolInvoker(registry, new ToolExecutorCatalog(List.of(executor)), policy,
                TestProviders.<PlatformEventService>empty(),
                TestProviders.<ApprovalService>empty(), idempotencyStore, properties);
    }

    private void register(RiskLevel risk) {
        ToolDefinition definition = ToolDefinitions.of(TOOL_ID, "Test Tool", "test tool",
                ToolCategory.CUSTOM, risk, Map.of(), List.of(), Map.of());
        StepVerifier.create(registry.register(definition)).verifyComplete();
    }

    private ToolInvocation invocation(String toolId, String idempotencyKey) {
        return new ToolInvocation(toolId, Map.of("value", 1),
                new ToolExecutionContext(USER, "bot-1", "task-1", null, "conv-1", null, Map.of()),
                idempotencyKey);
    }

    private final class CountingExecutor implements ToolExecutor {
        private final String toolId;
        private final AtomicInteger calls = new AtomicInteger();
        private ToolExecutionResult lastResult;

        private CountingExecutor(String toolId) {
            this.toolId = toolId;
        }

        @Override
        public String toolId() {
            return toolId;
        }

        @Override
        public Mono<ToolExecutionResult> execute(ToolExecutionContext context,
                Map<String, Object> arguments) {
            calls.incrementAndGet();
            lastResult = ToolExecutionResult.success(Map.of("ok", true));
            return Mono.just(lastResult);
        }

        int calls() {
            return calls.get();
        }
    }
}
