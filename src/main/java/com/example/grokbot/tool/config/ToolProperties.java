package com.example.grokbot.tool.config;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tool runtime configuration ({@code grokbot.tool.*}). Defaults are safe and offline friendly:
 * no hosts are allowlisted for {@code http.fetch}, high risk tools require approval when no policy
 * bean is present and every invocation has a bounded timeout.
 */
@ConfigurationProperties(prefix = "grokbot.tool")
public class ToolProperties {

    private Duration timeout = Duration.ofSeconds(120);
    private int maxOutputChars = 100_000;
    private Http http = new Http();
    private Idempotency idempotency = new Idempotency();

    public Duration getTimeout() {
        return timeout;
    }

    public void setTimeout(Duration timeout) {
        this.timeout = timeout;
    }

    public int getMaxOutputChars() {
        return maxOutputChars;
    }

    public void setMaxOutputChars(int maxOutputChars) {
        this.maxOutputChars = maxOutputChars;
    }

    public Http getHttp() {
        return http;
    }

    public void setHttp(Http http) {
        this.http = http;
    }

    public Idempotency getIdempotency() {
        return idempotency;
    }

    public void setIdempotency(Idempotency idempotency) {
        this.idempotency = idempotency;
    }

    /** HTTP tool settings. An empty allowlist denies all outbound requests (safe default). */
    public static class Http {
        private List<String> allowedHosts = new ArrayList<>();
        private Duration timeout = Duration.ofSeconds(15);
        private int maxResponseChars = 20_000;
        private String userAgent = "grokbot-tool-runtime/1.0";

        public List<String> getAllowedHosts() {
            return allowedHosts;
        }

        public void setAllowedHosts(List<String> allowedHosts) {
            this.allowedHosts = allowedHosts;
        }

        public Duration getTimeout() {
            return timeout;
        }

        public void setTimeout(Duration timeout) {
            this.timeout = timeout;
        }

        public int getMaxResponseChars() {
            return maxResponseChars;
        }

        public void setMaxResponseChars(int maxResponseChars) {
            this.maxResponseChars = maxResponseChars;
        }

        public String getUserAgent() {
            return userAgent;
        }

        public void setUserAgent(String userAgent) {
            this.userAgent = userAgent;
        }
    }

    /** Idempotency key retention. */
    public static class Idempotency {
        private Duration ttl = Duration.ofHours(24);

        public Duration getTtl() {
            return ttl;
        }

        public void setTtl(Duration ttl) {
            this.ttl = ttl;
        }
    }
}
