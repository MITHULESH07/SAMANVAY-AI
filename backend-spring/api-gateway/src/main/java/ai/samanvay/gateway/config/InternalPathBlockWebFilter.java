package ai.samanvay.gateway.config;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;

/**
 * Early WebFlux WebFilter that executes BEFORE both Gateway routes AND static SPA RouterFunctions.
 * Guarantees that /internal/**, /mcp/**, and non-health /actuator/** ALWAYS return explicit
 * JSON 403 Forbidden instead of falling back to SPA index.html (HTTP 200).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class InternalPathBlockWebFilter implements WebFilter {

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getURI().getPath();
        if (isBlockedPath(path)) {
            ServerHttpResponse response = exchange.getResponse();
            response.setStatusCode(HttpStatus.FORBIDDEN);
            response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
            response.getHeaders().set("X-Content-Type-Options", "nosniff");
            response.getHeaders().set("X-Frame-Options", "DENY");
            response.getHeaders().set("Cache-Control", "no-store");
            String body = "{\"success\":false,\"error\":{\"code\":\"FORBIDDEN\",\"message\":\"This endpoint is internal and not accessible through the API Gateway.\"}}";
            DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
            return response.writeWith(Mono.just(buffer));
        }
        return chain.filter(exchange);
    }

    private boolean isBlockedPath(String path) {
        return path.equals("/internal")
                || path.startsWith("/internal/")
                || path.equals("/mcp")
                || path.startsWith("/mcp/")
                || (path.startsWith("/actuator/") && !path.equals("/actuator/health"));
    }
}
