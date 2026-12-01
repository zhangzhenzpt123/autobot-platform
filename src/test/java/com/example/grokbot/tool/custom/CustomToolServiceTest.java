package com.example.grokbot.tool.custom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.grokbot.common.error.InvalidRequestException;
import com.example.grokbot.tool.ToolRegistry;
import com.example.grokbot.tool.config.ToolProperties;
import com.example.grokbot.tool.executor.ToolExecutorCatalog;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class CustomToolServiceTest {

    private CustomToolStore store;
    private ToolRegistry registry;
    private ToolExecutorCatalog catalog;
    private CustomToolService service;

    @BeforeEach
    void setUp() {
        store = mock(CustomToolStore.class);
        registry = mock(ToolRegistry.class);
        catalog = mock(ToolExecutorCatalog.class);
        when(registry.register(any())).thenReturn(Mono.empty());
        when(registry.unregister(any())).thenReturn(Mono.empty());
        service = new CustomToolService(store, registry, catalog, new ToolProperties());
    }

    @Test
    void installsAndRegistersHttpTool() {
        CustomToolDefinition tool = service.install(command("weather", "GET",
                "https://api.example.com/weather?city={{city}}"));

        assertThat(tool).isNotNull();
        assertThat(tool.toolId()).isEqualTo("custom.weather");
        assertThat(tool.risk()).isEqualTo(com.example.grokbot.common.enums.RiskLevel.HIGH);
        assertThat(service.list()).hasSize(1);
        verify(registry).register(any());
        verify(catalog).register(any());
        verify(store, atLeastOnce()).save(any());
    }

    @Test
    void validatesNameMethodAndUrl() {
        assertThatThrownBy(() -> service.install(command("bad-method", "TRACE",
                "https://api.example.com")))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("method");
        assertThatThrownBy(() -> service.install(command("bad-url", "GET", "ftp://x/y")))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("http");

        service.install(command("weather", "GET", "https://api.example.com"));
        assertThatThrownBy(() -> service.install(command("weather", "GET",
                "https://api.example.com/other")))
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void disablesRegistersAndRemoves() {
        CustomToolDefinition tool = service.install(command("weather", "GET",
                "https://api.example.com/weather"));

        service.setEnabled(tool.id(), false);
        verify(registry).unregister(tool.toolId());

        service.setEnabled(tool.id(), true);
        verify(registry, atLeastOnce()).register(any());

        service.remove(tool.id());
        assertThat(service.list()).isEmpty();
        verify(store, atLeastOnce()).save(any());
    }

    private CustomToolService.InstallCommand command(String name, String method, String url) {
        return new CustomToolService.InstallCommand(name, "demo", method, url,
                Map.of("X-Tenant", "{{tenant}}"), "{\"q\":\"{{city}}\"}",
                Map.of("type", "object", "properties", Map.of("city", Map.of("type", "string"))),
                "HIGH", true);
    }
}
