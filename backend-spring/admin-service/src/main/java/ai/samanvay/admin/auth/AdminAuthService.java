package ai.samanvay.admin.auth;

import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.security.JwtTokenUtil;
import ai.samanvay.common.security.SecretValidation;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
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

    @Autowired
    public AdminAuthService(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String jwtSecret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String jwtIssuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long accessTtlSeconds,
            @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}") String orchestratorUrl,
            ObjectMapper objectMapper,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolved = SecretValidation.resolveJwtSecret(jwtSecret, profiles, "admin-service", log::warn);
        this.jwtTokenUtil = new JwtTokenUtil(resolved, jwtIssuer, accessTtlSeconds, objectMapper);
        this.orchestratorClient = RestClient.builder().baseUrl(orchestratorUrl).build();
    }

    public AdminAuthService(String jwtSecret, String jwtIssuer, long accessTtlSeconds,
                            String orchestratorUrl, ObjectMapper objectMapper) {
        this(jwtSecret, jwtIssuer, accessTtlSeconds, orchestratorUrl, objectMapper, null);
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
