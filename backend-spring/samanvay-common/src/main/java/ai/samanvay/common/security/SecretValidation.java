package ai.samanvay.common.security;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;

/**
 * Shared production fail-fast secret validation (PR-1.1 / PRA-003).
 *
 * - Under prod/production Spring profiles: JWT_SECRET and INTERNAL_SERVICE_TOKEN MUST be
 *   explicitly provided, >= 32 bytes, non-placeholder, non-ephemeral, and have minimum
 *   character diversity (>= 8 distinct characters). Throws IllegalStateException without
 *   ever including the secret value in exception messages or logs.
 * - Under local development, QA, and test profiles: preserves existing fallback behavior
 *   so developer ergonomics and unit/integration tests remain unbroken.
 */
public final class SecretValidation {

    public static final int MIN_JWT_SECRET_BYTES = 32;
    public static final int MIN_INTERNAL_TOKEN_BYTES = 32;
    public static final int MIN_DISTINCT_CHARS = 8;

    private static final String EPHEMERAL_PREFIX = "ephemeral-dev-only-";
    private static final List<String> PLACEHOLDER_PATTERNS = List.of(
            "change_me",
            "changeme",
            "replace_me",
            "placeholder",
            "your-secret",
            "your-token",
            "your_secret",
            "your_token",
            "example-secret",
            "dev-secret",
            "test-secret"
    );

    private SecretValidation() {}

    public static boolean isProductionProfile(String[] activeProfiles) {
        if (activeProfiles == null) return false;
        for (String profile : activeProfiles) {
            if (profile != null) {
                String p = profile.trim().toLowerCase(Locale.ROOT);
                if ("prod".equals(p) || "production".equals(p)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static String resolveJwtSecret(String configuredSecret, String[] activeProfiles, String serviceName, Consumer<String> warnLogger) {
        String trimmed = configuredSecret == null ? "" : configuredSecret.trim();
        if (isProductionProfile(activeProfiles)) {
            validateStrongSecret(trimmed, "JWT_SECRET", MIN_JWT_SECRET_BYTES, serviceName);
            return trimmed;
        }
        if (trimmed.isEmpty()) {
            if (warnLogger != null) {
                warnLogger.accept("JWT_SECRET is not set on " + serviceName + "; generating ephemeral dev key (non-production profile only).");
            }
            return EPHEMERAL_PREFIX + UUID.randomUUID() + "-" + UUID.randomUUID();
        }
        return trimmed;
    }

    public static String resolveInternalServiceToken(String configuredToken, String[] activeProfiles, String serviceName, Consumer<String> warnLogger) {
        String trimmed = configuredToken == null ? "" : configuredToken.trim();
        if (isProductionProfile(activeProfiles)) {
            validateStrongSecret(trimmed, "INTERNAL_SERVICE_TOKEN", MIN_INTERNAL_TOKEN_BYTES, serviceName);
            return trimmed;
        }
        if (trimmed.isEmpty() && warnLogger != null) {
            warnLogger.accept("INTERNAL_SERVICE_TOKEN is not set on " + serviceName + "; /internal/** endpoints will reject calls unless matching token is provided.");
        }
        return trimmed;
    }

    static void validateStrongSecret(String value, String envVarName, int minBytes, String serviceName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: " + envVarName
                            + " must be explicitly configured in production profiles (minimum "
                            + minBytes + " bytes).");
        }
        String lower = value.toLowerCase(Locale.ROOT);
        if (lower.startsWith(EPHEMERAL_PREFIX)) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: " + envVarName
                            + " must not use an ephemeral development fallback in production profiles.");
        }
        for (String marker : PLACEHOLDER_PATTERNS) {
            if (lower.contains(marker)) {
                throw new IllegalStateException(
                        "SECURITY [" + serviceName + "]: " + envVarName
                                + " appears to contain a placeholder value and was rejected in production profiles.");
            }
        }
        if (value.getBytes(StandardCharsets.UTF_8).length < minBytes) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: " + envVarName
                            + " must be at least " + minBytes + " bytes long in production profiles.");
        }
        if (countDistinctChars(value) < MIN_DISTINCT_CHARS) {
            throw new IllegalStateException(
                    "SECURITY [" + serviceName + "]: " + envVarName
                            + " has insufficient entropy (minimum " + MIN_DISTINCT_CHARS
                            + " distinct characters required in production profiles).");
        }
    }

    private static int countDistinctChars(String s) {
        Set<Integer> chars = new HashSet<>();
        s.codePoints().forEach(chars::add);
        return chars.size();
    }
}
