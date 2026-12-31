package ai.samanvay.orchestrator.auth;

import ai.samanvay.common.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Central JWT access token & BCrypt password hashing service for orchestrator-service.
 * Delegates all crypto to shared {@link JwtTokenUtil} and {@link PasswordHasher}.
 */
@Service
public class CitizenJwtService {

    private static final Logger log = LoggerFactory.getLogger(CitizenJwtService.class);

    private final JwtTokenUtil jwtTokenUtil;
    private final long refreshTtlSeconds;
    private final boolean cookieSecure;

    @Autowired
    public CitizenJwtService(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:}}") String secret,
            @Value("${samanvay.jwt.issuer:${JWT_ISSUER:samanvay-ai}}") String issuer,
            @Value("${samanvay.jwt.access-ttl-seconds:${JWT_ACCESS_TTL_SECONDS:900}}") long accessTtlSeconds,
            @Value("${samanvay.jwt.refresh-ttl-seconds:${JWT_REFRESH_TTL_SECONDS:604800}}") long refreshTtlSeconds,
            @Value("${samanvay.jwt.cookie-secure:${COOKIE_SECURE:false}}") boolean cookieSecure,
            ObjectMapper objectMapper,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolved = SecretValidation.resolveJwtSecret(secret, profiles, "orchestrator-service", log::warn);
        this.jwtTokenUtil = new JwtTokenUtil(resolved, issuer, accessTtlSeconds, objectMapper);
        this.refreshTtlSeconds = refreshTtlSeconds > 0 ? refreshTtlSeconds : SecurityConstants.DEFAULT_REFRESH_TOKEN_TTL_SECONDS;
        this.cookieSecure = TransportSecurityValidation.validateCookieSecure(
                cookieSecure, profiles, "orchestrator-service");
    }

    public CitizenJwtService(String secret, String issuer, long accessTtlSeconds,
                             long refreshTtlSeconds, boolean cookieSecure, ObjectMapper objectMapper) {
        this(secret, issuer, accessTtlSeconds, refreshTtlSeconds, cookieSecure, objectMapper, null);
    }

    public String generateAccessToken(String userId, String email, String fullName, Collection<String> roles) {
        return jwtTokenUtil.generateAccessToken(userId, email, fullName, roles);
    }

    /** Backward-compatible convenience overload. */
    public String generateToken(String citizenId, String name, String email) {
        return generateAccessToken(citizenId, email, name, Set.of(Role.CITIZEN.name()));
    }

    public AuthPrincipal verifyAccessToken(String token) {
        return jwtTokenUtil.verifyAccessToken(token);
    }

    public Map<String, Object> verifyToken(String token) {
        AuthPrincipal p = verifyAccessToken(token);
        if (p == null) return null;
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", p.userId());
        claims.put("citizenId", p.userId());
        claims.put("name", p.fullName());
        claims.put("email", p.email());
        claims.put("roles", new ArrayList<>(p.roles()));
        claims.put("role", p.primaryRole());
        claims.put("jti", p.jti());
        claims.put("iss", p.issuer());
        claims.put("exp", p.expiresAtEpochSeconds());
        return claims;
    }

    public String hashPassword(String rawPassword) {
        return PasswordHasher.hashBcrypt(rawPassword);
    }

    public boolean verifyPassword(String rawPassword, String storedHash, String legacySalt) {
        return PasswordHasher.verify(rawPassword, storedHash, legacySalt);
    }

    public boolean needsRehashToBcrypt(String storedHash) {
        return !PasswordHasher.isBcryptHash(storedHash);
    }

    public String generateRefreshToken() {
        return PasswordHasher.generateOpaqueToken(48);
    }

    public String hashRefreshToken(String rawRefreshToken) {
        return PasswordHasher.sha256Hex(rawRefreshToken);
    }

    public long getTtlSeconds() {
        return jwtTokenUtil.getAccessTtlSeconds();
    }

    public long getRefreshTtlSeconds() {
        return refreshTtlSeconds;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public String getIssuer() {
        return jwtTokenUtil.getIssuer();
    }
}
