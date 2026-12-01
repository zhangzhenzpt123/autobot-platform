package com.example.grokbot.tool.bootstrap;

import com.example.grokbot.tool.ToolExecutor;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.executor.ToolDefinitionProvider;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

/**
 * Publishes the {@link com.example.grokbot.tool.domain.ToolDefinition} of every built-in executor
 * at startup. Metadata registration is awaited on the startup thread so the HTTP API already lists
 * the tools when the application is ready; execution itself always stays reactive.
 */
@Component
@Order(10)
public class BuiltinToolRegistrar implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(BuiltinToolRegistrar.class);

    private final ToolRegistry registry;
    private final List<ToolExecutor> executors;

    public BuiltinToolRegistrar(ToolRegistry registry, List<ToolExecutor> executors) {
        this.registry = registry;
        this.executors = executors;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<ToolDefinitionProvider> providers = executors.stream()
                .filter(ToolDefinitionProvider.class::isInstance)
                .map(ToolDefinitionProvider.class::cast)
                .toList();
        if (providers.isEmpty()) {
            log.warn("No built-in tool definition providers found");
            return;
        }
        try {
            var future = Flux.fromIterable(providers)
                    .concatMap(provider -> registry.register(provider.definition())
                            .thenReturn(provider.definition().toolId()))
                    .collectList()
                    .subscribeOn(Schedulers.boundedElastic())
                    .toFuture();
            List<String> registered = future.get();
            log.info("Registered {} built-in tools: {}", registered.size(), registered);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            log.warn("Built-in tool registration interrupted: {}", error.toString());
        } catch (Exception error) {
            log.warn("Built-in tool registration failed: {}", error.toString());
        }
    }
}
