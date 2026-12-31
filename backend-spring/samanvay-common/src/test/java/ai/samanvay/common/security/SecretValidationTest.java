package ai.samanvay.common.security;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PR-1.1 / PRA-003 unit tests for shared production fail-fast secret validation.
 */
class SecretValidationTest {

    private static final String[] PROD = {"prod"};
    private static final String[] PRODUCTION = {"production"};
    private static final String[] DEV = {"dev"};
    private static final String[] QA = {"qa"};

    private static final String VALID_SECRET = "kJ8mP2xQ9vL4nR7wT1yU6zB3cF5hG0jD8sA2eM4qN7pX9=";

    @Test
    void prodRejectsMissingBlankWeakPlaceholderAndEphemeralJwtSecret() {
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret(null, PROD, "orchestrator-service", null));
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret("   ", PRODUCTION, "api-gateway", null));

        String shortSecret = "short-key-123";
        IllegalStateException shortEx = assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret(shortSecret, PROD, "admin-service", null));
        assertFalse(shortEx.getMessage().contains(shortSecret), "Exception must never expose secret value");

        String placeholder = "CHANGE_ME_TO_A_CRYPTOGRAPHICALLY_RANDOM_SECRET_AT_LEAST_32_BYTES";
        IllegalStateException phEx = assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret(placeholder, PROD, "rag-service", null));
        assertFalse(phEx.getMessage().contains(placeholder), "Exception must never expose secret value");

        String ephemeral = "ephemeral-dev-only-12345678-1234-1234-1234-1234567890ab";
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret(ephemeral, PROD, "aadhaar-service", null));

        String repeated = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        IllegalStateException repEx = assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret(repeated, PROD, "pan-service", null));
        assertFalse(repEx.getMessage().contains(repeated), "Exception must never expose secret value");
    }

    @Test
    void prodRejectsMissingAndWeakInternalServiceToken() {
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveInternalServiceToken(null, PROD, "orchestrator-service", null));
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveInternalServiceToken("", PRODUCTION, "gov-connector-service", null));
        String weak = "too-short-token";
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveInternalServiceToken(weak, PROD, "voice-service", null));
        assertFalse(ex.getMessage().contains(weak), "Exception must never expose token value");
    }

    @Test
    void prodAcceptsStrongRandomSecrets() {
        assertEquals(VALID_SECRET, SecretValidation.resolveJwtSecret(VALID_SECRET, PROD, "orchestrator-service", null));
        assertEquals(VALID_SECRET, SecretValidation.resolveInternalServiceToken(VALID_SECRET, PRODUCTION, "api-gateway", null));
    }

    @Test
    void devAndQaPreserveFallbackBehavior() {
        String devJwt = SecretValidation.resolveJwtSecret("", DEV, "orchestrator-service", null);
        assertTrue(devJwt.startsWith("ephemeral-dev-only-"));
        assertTrue(devJwt.length() >= 32);

        assertEquals(VALID_SECRET, SecretValidation.resolveJwtSecret(VALID_SECRET, QA, "orchestrator-service", null));
        assertEquals("", SecretValidation.resolveInternalServiceToken("", DEV, "document-service", null));
    }

    @Test
    void multipleActiveProfilesContainingProdEnforceStrictValidation() {
        assertTrue(SecretValidation.isProductionProfile(new String[]{"dev", "prod"}));
        assertTrue(SecretValidation.isProductionProfile(new String[]{"qa", "PRODUCTION"}));
        assertFalse(SecretValidation.isProductionProfile(new String[]{"dev", "qa"}));

        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveJwtSecret("", new String[]{"dev", "prod"}, "admin-service", null));
        assertThrows(IllegalStateException.class,
                () -> SecretValidation.resolveInternalServiceToken("short", new String[]{"qa", "production"}, "admin-service", null));
        assertEquals(VALID_SECRET,
                SecretValidation.resolveInternalServiceToken(VALID_SECRET, new String[]{"dev", "prod"}, "admin-service", null));
    }
}
