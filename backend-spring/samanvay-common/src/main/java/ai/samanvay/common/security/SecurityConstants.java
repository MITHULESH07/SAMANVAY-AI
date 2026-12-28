package ai.samanvay.common.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Shared constants and helpers for HTTP security headers, cookies, and internal service auth.
 */
public final class SecurityConstants {

    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";
    public static final String INTERNAL_TOKEN_HEADER = "X-Internal-Service-Token";
    public static final String REFRESH_COOKIE_NAME = "samanvay_rt";

    public static final String DEFAULT_JWT_ISSUER = "samanvay-ai";
    public static final String DEFAULT_JWT_AUDIENCE = "samanvay-api";
    public static final long DEFAULT_ACCESS_TOKEN_TTL_SECONDS = 900L; // 15 minutes
    public static final long DEFAULT_REFRESH_TOKEN_TTL_SECONDS = 7L * 24 * 3600; // 7 days

    public static final String ATTR_AUTH_PRINCIPAL = "samanvayAuthPrincipal";
    public static final String ATTR_INTERNAL_CALL = "samanvayInternalCall";

    private SecurityConstants() {}

    public static String extractBearerToken(String authorizationHeader) {
        if (authorizationHeader == null) return null;
        if (authorizationHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authorizationHeader.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) return false;
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }

    public static boolean isValidInternalToken(String expectedToken, String providedToken) {
        if (expectedToken == null || expectedToken.isBlank() || providedToken == null || providedToken.isBlank()) {
            return false;
        }
        return constantTimeEquals(expectedToken, providedToken);
    }

    /**
     * Masks sensitive values so they never leak into logs or audit metadata.
     */
    public static String maskIdentifier(String value) {
        if (value == null || value.isBlank()) return "";
        String v = value.trim();
        int at = v.indexOf('@');
        if (at > 1) {
            return v.charAt(0) + "***" + v.substring(at);
        }
        if (v.length() <= 4) return "****";
        return v.substring(0, 2) + "***" + v.substring(v.length() - 2);
    }
}
