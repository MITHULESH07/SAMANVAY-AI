package ai.samanvay.gateway.config;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecretValidation;
import ai.samanvay.common.security.SecurityConstants;
import ai.samanvay.common.security.TransportSecurityValidation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * Gateway security layer:
 * 1. Applies strict HTTP security headers to all responses.
 * 2. Strips client-supplied internal identity headers to prevent spoofing.
 * 3. Blocks external access to /internal/**, /mcp/**, and non-health /actuator/** endpoints.
 * 4. Validates Bearer JWT on protected API routes (defense-in-depth alongside downstream services).
 */
@Component
public class SecurityHeadersAndAuthFilter implements GlobalFilter, Ordered {

    private static final Logger log = LoggerFactory.getLogger(SecurityHeadersAndAuthFilter.class);

    private static final Set<String> PUBLIC_EXACT_PATHS = Set.of(
            "/api/health",
            "/api/auth/register",
            "/api/auth/login",
            "/api/auth/refresh",
            "/api/auth/logout",
            "/api/admin/auth/login",
            "/api/services",
            "/api/tools",
            "/api/schemes",
            "/api/documents/templates",
            "/api/voice/health",
            "/api/rag/search",
            "/api/rag/documents"
    );

    private final JwtTokenUtil jwtTokenUtil;

    @Autowired
    public SecurityHeadersAndAuthFilter(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String jwtSecret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String jwtIssuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long accessTtlSeconds,
            @Value("${CORS_ALLOWED_ORIGINS:http://localhost:5173,http://127.0.0.1:5173,http://localhost:3001,http://127.0.0.1:3001}") String corsAllowedOrigins,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolved = SecretValidation.resolveJwtSecret(jwtSecret, profiles, "api-gateway", log::warn);
        TransportSecurityValidation.validateAndNormalizeCorsOrigins(corsAllowedOrigins, profiles, "api-gateway");
        this.jwtTokenUtil = new JwtTokenUtil(resolved, jwtIssuer, accessTtlSeconds);
    }

    public SecurityHeadersAndAuthFilter(String jwtSecret, String jwtIssuer, long accessTtlSeconds, Environment env) {
        this(jwtSecret, jwtIssuer, accessTtlSeconds, "https://app.samanvay.invalid", env);
    }

    public SecurityHeadersAndAuthFilter(String jwtSecret, String jwtIssuer, long accessTtlSeconds) {
        this(jwtSecret, jwtIssuer, accessTtlSeconds, null);
    }

    @Override
    public int getOrder() {
        return -100;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        ServerHttpResponse response = exchange.getResponse();
        String path = request.getURI().getPath();
        HttpMethod method = request.getMethod();

        addSecurityHeaders(response, path);

        // Allow CORS preflight requests
        if (HttpMethod.OPTIONS.equals(method)) {
            return chain.filter(exchange);
        }

        // Never expose internal, MCP JSON-RPC, or actuator endpoints publicly through the Gateway
        if (isBlockedExternalPath(path)) {
            return writeJsonError(response, HttpStatus.FORBIDDEN, "FORBIDDEN",
                    "This endpoint is internal and not accessible through the API Gateway.");
        }

        // Always strip untrusted client-supplied identity/internal headers
        ServerHttpRequest sanitized = request.mutate()
                .headers(headers -> {
                    headers.remove(SecurityConstants.INTERNAL_TOKEN_HEADER);
                    headers.remove("X-User-Id");
                    headers.remove("X-User-Roles");
                    headers.remove("X-User-Email");
                    headers.remove("X-Admin-Token");
                })
                .build();

        // Allow non-API static SPA assets and explicit public API routes
        if (!path.startsWith("/api/") || isPublicPath(path, method)) {
            return chain.filter(exchange.mutate().request(sanitized).build());
        }

        // Extract JWT strictly from Authorization Bearer header (no query-string tokens)
        String token = SecurityConstants.extractBearerToken(request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION));

        AuthPrincipal principal = jwtTokenUtil.verifyAccessToken(token);
        if (principal == null) {
            return writeJsonError(response, HttpStatus.UNAUTHORIZED, "UNAUTHORIZED",
                    "Valid authentication token required.");
        }

        // Enforce coarse-grained role boundary at Gateway for /api/admin/**
        if (path.startsWith("/api/admin/") && !path.equals("/api/admin/auth/me") && !path.equals("/api/admin/auth/logout")) {
            if (!principal.isAdmin() && !principal.isOperator()) {
                return writeJsonError(response, HttpStatus.FORBIDDEN, "FORBIDDEN",
                        "Administrative or operator privileges required.");
            }
        }

        // Forward original Authorization header so downstream services independently verify the JWT
        return chain.filter(exchange.mutate().request(sanitized).build());
    }

    private void addSecurityHeaders(ServerHttpResponse response, String path) {
        HttpHeaders h = response.getHeaders();
        setHeaderIfAbsent(h, "X-Content-Type-Options", "nosniff");
        setHeaderIfAbsent(h, "X-Frame-Options", "DENY");
        setHeaderIfAbsent(h, "Referrer-Policy", "strict-origin-when-cross-origin");
        setHeaderIfAbsent(h, "Permissions-Policy", "camera=(), geolocation=(), microphone=(self)");
        if (path.startsWith("/api/")) {
            setHeaderIfAbsent(h, "Cache-Control", "no-store");
            setHeaderIfAbsent(h, "Pragma", "no-cache");
        }
    }

    private void setHeaderIfAbsent(HttpHeaders headers, String name, String value) {
        if (!headers.containsKey(name)) {
            headers.set(name, value);
        }
    }

    private boolean isBlockedExternalPath(String path) {
        return path.startsWith("/internal/")
                || path.equals("/internal")
                || path.startsWith("/mcp/")
                || path.equals("/mcp")
                || (path.startsWith("/actuator/") && !path.equals("/actuator/health"));
    }

    private boolean isPublicPath(String path, HttpMethod method) {
        if (PUBLIC_EXACT_PATHS.contains(path)) {
            // Only GET /api/rag/documents is public; POST/DELETE require auth
            if (path.equals("/api/rag/documents")) {
                return HttpMethod.GET.equals(method);
            }
            return true;
        }
        // Public download of non-sensitive knowledge base PDFs
        return HttpMethod.GET.equals(method) && path.startsWith("/api/rag/documents/") && path.endsWith("/file");
    }

    private Mono<Void> writeJsonError(ServerHttpResponse response, HttpStatus status, String code, String message) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String body = "{\"success\":false,\"error\":{\"code\":\"" + code + "\",\"message\":\"" + message + "\"}}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }
}
