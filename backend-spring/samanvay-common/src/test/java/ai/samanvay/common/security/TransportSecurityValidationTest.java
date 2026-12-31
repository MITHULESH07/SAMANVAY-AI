package ai.samanvay.common.security;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * PR-1.3 (PRA-006) unit tests for shared production cookie and CORS validation.
 */
class TransportSecurityValidationTest {

    private static final String[] PROD = {"prod"};
    private static final String[] PRODUCTION = {"production"};
    private static final String[] DEV = {"dev"};
    private static final String[] TEST = {"test"};

    @Test
    void prodRejectsInsecureCookie() {
        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateCookieSecure(false, PROD, "orchestrator-service"));
        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateCookieSecure(false, PRODUCTION, "orchestrator-service"));
        assertTrue(TransportSecurityValidation.validateCookieSecure(true, PROD, "orchestrator-service"));
    }

    @Test
    void prodRejectsMissingWildcardLoopbackHttpAndMalformedCorsOrigins() {
        List<String> invalid = List.of(
                "",
                "   ",
                "*",
                "https://*.samanvay.in",
                "https://localhost",
                "https://localhost:5173",
                "https://sub.localhost",
                "https://localhost.",
                "https://sub.localhost.",
                "https://127.0.0.1:3001",
                "https://127.0.1.1",
                "https://[::1]:5173",
                "https://[0:0:0:0:0:0:0:1]:5173",
                "https://[::ffff:127.0.0.1]",
                "https://[::]",
                "https://0.0.0.0:3001",
                "https://app.samanvay.in:99999",
                "https://app.samanvay.in:0",
                "http://app.samanvay.in",
                "https://app.samanvay.in/login",
                "https://user:pass@app.samanvay.in",
                "https://app.samanvay.in?foo=bar",
                "https://app.samanvay.in#section",
                "not a valid url"
        );
        for (String origin : invalid) {
            assertThrows(IllegalStateException.class,
                    () -> TransportSecurityValidation.validateAndNormalizeCorsOrigins(origin, PROD, "api-gateway"),
                    "Expected rejection for prod origin: " + origin);
        }
    }

    @Test
    void prodAcceptsAndNormalizesExplicitHttpsOrigins() {
        List<String> result = TransportSecurityValidation.validateAndNormalizeCorsOrigins(
                "https://App.Samanvay.IN/, https://admin.samanvay.in:8443, https://portal.samanvay.in:443",
                PRODUCTION, "api-gateway");
        assertEquals(List.of(
                "https://app.samanvay.in",
                "https://admin.samanvay.in:8443",
                "https://portal.samanvay.in"
        ), result);
    }

    @Test
    void devAndTestAllowLocalhostAndInsecureCookieWhileRejectingWildcards() {
        assertFalse(TransportSecurityValidation.validateCookieSecure(false, DEV, "orchestrator-service"));
        assertFalse(TransportSecurityValidation.validateCookieSecure(false, TEST, "orchestrator-service"));

        List<String> devOrigins = TransportSecurityValidation.validateAndNormalizeCorsOrigins(
                "http://localhost:5173/, http://127.0.0.1:3001", DEV, "api-gateway");
        assertEquals(List.of("http://localhost:5173", "http://127.0.0.1:3001"), devOrigins);

        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateAndNormalizeCorsOrigins("*", DEV, "api-gateway"));
        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateAndNormalizeCorsOrigins("https://*.example.com", TEST, "admin-service"));
    }

    @Test
    void multipleActiveProfilesContainingProdEnforceStrictValidation() {
        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateCookieSecure(false, new String[]{"dev", "prod"}, "orchestrator-service"));
        assertThrows(IllegalStateException.class,
                () -> TransportSecurityValidation.validateAndNormalizeCorsOrigins(
                        "http://localhost:5173", new String[]{"qa", "PRODUCTION"}, "api-gateway"));
        assertEquals(List.of("http://localhost:5173"),
                TransportSecurityValidation.validateAndNormalizeCorsOrigins(
                        "http://localhost:5173", new String[]{"dev", "qa"}, "api-gateway"));
    }
}
