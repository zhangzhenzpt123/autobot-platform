package com.example.grokbot.tool.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.grokbot.common.error.InvalidRequestException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

class McpServerServiceTest {

    private McpServerStore store;
    private McpToolSyncService sync;
    private McpProperties properties;
    private McpServerService service;

    @BeforeEach
    void setUp() {
        store = mock(McpServerStore.class);
        sync = mock(McpToolSyncService.class);
        properties = new McpProperties();
        service = new McpServerService(store, sync, properties);
        when(sync.syncServer(any())).thenReturn(Mono.just(3));
    }

    @Test
    void installsSseServerAndRegistersDiscoveredTools() {
        InstalledMcpServer server = service.install(command("files", "sse",
                "https://example.com/sse", null)).block();

        assertThat(server).isNotNull();
        assertThat(server.status()).isEqualTo("READY");
        assertThat(server.toolCount()).isEqualTo(3);
        assertThat(server.name()).isEqualTo("files");
        assertThat(server.url()).isEqualTo("https://example.com/sse");
        assertThat(service.list()).hasSize(1);
        verify(store, atLeastOnce()).save(any());
        verify(sync).syncServer(any());
    }

    @Test
    void rejectsDuplicateNameInvalidUrlAndStdioByDefault() {
        service.install(command("files", "sse", "https://example.com/sse", null)).block();

        assertThatThrownBy(() -> service.install(command("files", "sse",
                "https://other.example.com/sse", null)).block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("already installed");

        assertThatThrownBy(() -> service.install(command("bad-url", "sse",
                "ftp://example.com/sse", null)).block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("http");

        assertThatThrownBy(() -> service.install(command("local", "stdio", null, "node"))
                .block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("stdio");
    }

    @Test
    void removeDisconnectsServerAndDeletesCatalogEntry() {
        InstalledMcpServer installed = service.install(command("files", "sse",
                "https://example.com/sse", null)).block();
        assertThat(installed).isNotNull();

        service.remove(installed.id()).block();

        verify(sync).unregisterServer("files");
        assertThat(service.list()).isEmpty();
    }

    @Test
    void failedConnectionIsRecordedWithoutThrowing() {
        when(sync.syncServer(any())).thenReturn(Mono.error(new IllegalStateException("boom")));

        InstalledMcpServer server = service.install(command("broken", "sse",
                "https://example.com/sse", null)).block();

        assertThat(server).isNotNull();
        assertThat(server.status()).isEqualTo("ERROR");
        assertThat(server.lastError()).contains("boom");
        assertThat(server.toolCount()).isZero();
        verify(store, atLeastOnce()).save(any());
    }

    @Test
    void userInstallCanBeDisabled() {
        properties.setUserInstallEnabled(false);

        assertThatThrownBy(() -> service.install(command("files", "sse",
                "https://example.com/sse", null)).block())
                .isInstanceOf(InvalidRequestException.class)
                .hasMessageContaining("disabled");
        verify(sync, never()).syncServer(any());
    }

    private McpServerService.InstallCommand command(String name, String transport, String url,
            String command) {
        return new McpServerService.InstallCommand(name, transport, url, command, List.of(),
                Map.of(), "MEDIUM", true);
    }
}
