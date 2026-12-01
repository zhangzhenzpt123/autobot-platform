package com.example.grokbot.tool.mcp;

import com.example.grokbot.common.enums.RiskLevel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * MCP integration configuration ({@code grokbot.tool.mcp.*}). It is disabled by default: no MCP
 * client is created and no process/network is touched unless an operator declares servers.
 */
@ConfigurationProperties(prefix = "grokbot.tool.mcp")
public class McpProperties {

    private boolean enabled = false;
    /** Allow users to install MCP servers from the console/API (independent of config servers). */
    private boolean userInstallEnabled = true;
    /**
     * Whether user-installed servers may spawn local processes. Disabled by default: stdio
     * installation is equivalent to remote code execution on the host, so it must be opted in.
     */
    private boolean allowStdioInstall = false;
    /** Where user-installed MCP server definitions are persisted. */
    private String installFile = "./data/mcp-servers.json";
    private List<Server> servers = new ArrayList<>();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean isUserInstallEnabled() {
        return userInstallEnabled;
    }

    public void setUserInstallEnabled(boolean userInstallEnabled) {
        this.userInstallEnabled = userInstallEnabled;
    }

    public boolean isAllowStdioInstall() {
        return allowStdioInstall;
    }

    public void setAllowStdioInstall(boolean allowStdioInstall) {
        this.allowStdioInstall = allowStdioInstall;
    }

    public String getInstallFile() {
        return installFile;
    }

    public void setInstallFile(String installFile) {
        this.installFile = installFile;
    }

    public List<Server> getServers() {
        return servers;
    }

    public void setServers(List<Server> servers) {
        this.servers = servers;
    }

    /** One MCP server: stdio (command/args/env), sse (url) or http (Streamable HTTP url). */
    public static class Server {
        private String name;
        /** {@code stdio} (default) or {@code sse}. */
        private String transport = "stdio";
        private String command;
        private List<String> args = new ArrayList<>();
        private Map<String, String> env = new LinkedHashMap<>();
        private String url;
        private Duration requestTimeout = Duration.ofSeconds(30);
        private RiskLevel risk = RiskLevel.MEDIUM;
        private boolean enabled = true;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getTransport() {
            return transport;
        }

        public void setTransport(String transport) {
            this.transport = transport;
        }

        public String getCommand() {
            return command;
        }

        public void setCommand(String command) {
            this.command = command;
        }

        public List<String> getArgs() {
            return args;
        }

        public void setArgs(List<String> args) {
            this.args = args;
        }

        public Map<String, String> getEnv() {
            return env;
        }

        public void setEnv(Map<String, String> env) {
            this.env = env;
        }

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public Duration getRequestTimeout() {
            return requestTimeout;
        }

        public void setRequestTimeout(Duration requestTimeout) {
            this.requestTimeout = requestTimeout;
        }

        public RiskLevel getRisk() {
            return risk;
        }

        public void setRisk(RiskLevel risk) {
            this.risk = risk;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }
}
