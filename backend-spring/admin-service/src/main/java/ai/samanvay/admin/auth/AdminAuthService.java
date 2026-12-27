package ai.samanvay.admin.auth;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.Map;
import java.util.UUID;

/**
 * Stateless JWT authentication service for admin-service.
 * Delegates credential verification to orchestrator-service's PostgreSQL-backed /api/auth/login
 * so there is a single source of truth for users, BCrypt passwords, roles, lockouts, and audit logs.
 */
@Service
public class AdminAuthService {

    private static final Logger log = LoggerFactory.getLogger(AdminAuthService.class);

    private final JwtTokenUtil jwtTokenUtil;
    private final RestClient orchestratorClient;

    public AdminAuthService(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String jwtSecret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String jwtIssuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long accessTtlSeconds,
            @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}") String orchestratorUrl,
            ObjectMapper objectMapper) {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            log.warn("JWT_SECRET is not set on admin-service; generating ephemeral dev key.");
            jwtSecret = "ephemeral-dev-only-" + UUID.randomUUID() + "-" + UUID.randomUUID();
        }
        this.jwtTokenUtil = new JwtTokenUtil(jwtSecret, jwtIssuer, accessTtlSeconds, objectMapper);
        this.orchestratorClient = RestClient.builder().baseUrl(orchestratorUrl).build();
    }

    public AuthPrincipal verify(String token) {
        return jwtTokenUtil.verifyAccessToken(token);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> delegateLogin(String identifier, String password) {
        try {
            return orchestratorClient.post()
                    .uri("/api/auth/login")
                    .body(Map.of("identifier", identifier, "password", password))
                    .retrieve()
                    .body(Map.class);
        } catch (HttpClientErrorException e) {
            return null;
        }
    }
}
