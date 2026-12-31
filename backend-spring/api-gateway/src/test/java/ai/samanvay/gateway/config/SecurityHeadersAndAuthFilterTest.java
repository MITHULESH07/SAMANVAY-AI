package ai.samanvay.gateway.config;

import ai.samanvay.common.security.JwtTokenUtil;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7.7 regression tests confirming API Gateway rejects query-string JWT tokens
 * on SSE routes and accepts standard Authorization: Bearer tokens.
 */
class SecurityHeadersAndAuthFilterTest {

    private static final String SECRET =
            "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==";
    private static final String ISSUER = "samanvay-ai";
    private static final long TTL_SECONDS = 900L;

    @Test
    void rejectsQueryStringJwtOnSseEventsEndpoint() {
        SecurityHeadersAndAuthFilter filter = new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS);
        JwtTokenUtil jwt = new JwtTokenUtil(SECRET, ISSUER, TTL_SECONDS);
        String validToken = jwt.generateAccessToken("CIT-GW-TEST", "cit@test.local", "Citizen", Set.of("CITIZEN"));

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/orchestrate/REQ-123/events?token=" + validToken).build()
        );
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertFalse(chainCalled.get(), "Gateway must not forward request authenticated only via query-string JWT");
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
    }

    @Test
    void acceptsBearerJwtOnSseEventsEndpoint() {
        SecurityHeadersAndAuthFilter filter = new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS);
        JwtTokenUtil jwt = new JwtTokenUtil(SECRET, ISSUER, TTL_SECONDS);
        String validToken = jwt.generateAccessToken("CIT-GW-TEST", "cit@test.local", "Citizen", Set.of("CITIZEN"));

        MockServerWebExchange exchange = MockServerWebExchange.from(
                MockServerHttpRequest.get("/api/orchestrate/REQ-123/events")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + validToken)
                        .build()
        );
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        GatewayFilterChain chain = ex -> {
            chainCalled.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertTrue(chainCalled.get(), "Gateway must allow SSE request with valid Bearer JWT");
    }

    @Test
    void prodProfileRejectsMissingOrWeakJwtSecretAtStartup() {
        org.springframework.mock.env.MockEnvironment prodEnv = new org.springframework.mock.env.MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class,
                () -> new SecurityHeadersAndAuthFilter("", ISSUER, TTL_SECONDS, prodEnv));
        assertThrows(IllegalStateException.class,
                () -> new SecurityHeadersAndAuthFilter("short-weak", ISSUER, TTL_SECONDS, prodEnv));
        assertDoesNotThrow(() -> new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS, prodEnv));
    }

    @Test
    void prodProfileRejectsInsecureCorsOriginsAtStartup() {
        org.springframework.mock.env.MockEnvironment prodEnv = new org.springframework.mock.env.MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        assertThrows(IllegalStateException.class,
                () -> new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS, "http://localhost:5173", prodEnv));
        assertThrows(IllegalStateException.class,
                () -> new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS, "*", prodEnv));
        assertThrows(IllegalStateException.class,
                () -> new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS, "http://app.samanvay.in", prodEnv));
        assertDoesNotThrow(
                () -> new SecurityHeadersAndAuthFilter(SECRET, ISSUER, TTL_SECONDS, "https://app.samanvay.in", prodEnv));
    }
}
