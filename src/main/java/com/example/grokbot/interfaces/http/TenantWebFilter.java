package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.infrastructure.config.AutoBotProperties;
import java.util.List;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * Resolves the tenant from {@code X-User-Id} (or the configured default) and optionally enforces
 * a bearer token. Tenant isolation is enforced in repository queries, never in prompts.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TenantWebFilter implements WebFilter {

    public static final String USER_HEADER = "X-User-Id";
    private static final List<String> PUBLIC_PATHS = List.of("/actuator", "/v1/system");

    private final AutoBotProperties properties;

    public TenantWebFilter(AutoBotProperties properties) {
        this.properties = properties;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator")) {
            return chain.filter(exchange);
        }
        String configuredToken = properties.getSecurity().getApiToken();
        if (configuredToken != null && !configuredToken.isBlank()) {
            String authorization = exchange.getRequest().getHeaders().getFirst("Authorization");
            if (authorization == null || !authorization.equals("Bearer " + configuredToken)) {
                exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                return exchange.getResponse().setComplete();
            }
        }
        String userId = exchange.getRequest().getHeaders().getFirst(USER_HEADER);
        if (userId == null || userId.isBlank()) {
            userId = properties.getSecurity().getDefaultUserId();
        }
        String tenant = userId.trim();
        return chain.filter(exchange)
                .contextWrite(context -> TenantContext.put(context, tenant));
    }
}
