package ai.samanvay.common.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class JwtTokenUtilAndPasswordTests {

    private static final String TEST_SECRET = "test-only-samanvay-jwt-signing-secret-key-at-least-32-bytes!";
    private static final String OTHER_SECRET = "different-invalid-signing-secret-key-at-least-32-bytes!!";
    private static final String ISSUER = "samanvay-ai";

    @Test
    void bcryptHashesAndVerifiesWithoutPlaintext() {
        String raw = "Samanvay@2026!";
        String hash = PasswordHasher.hashBcrypt(raw);
        assertNotEquals(raw, hash);
        assertTrue(PasswordHasher.isBcryptHash(hash));
        assertTrue(PasswordHasher.verifyBcrypt(raw, hash));
        assertFalse(PasswordHasher.verifyBcrypt("WrongPass@1", hash));
    }

    @Test
    void passwordPolicyRejectsWeakPasswords() {
        assertFalse(PasswordPolicy.isValid("short1!"));
        assertFalse(PasswordPolicy.isValid("alllowercase1!"));
        assertFalse(PasswordPolicy.isValid("ALLUPPERCASE1!"));
        assertFalse(PasswordPolicy.isValid("NoDigitsHere!"));
        assertFalse(PasswordPolicy.isValid("NoSpecialChar123"));
        assertTrue(PasswordPolicy.isValid("StrongPass@123"));
    }

    @Test
    void jwtContainsRequiredClaimsAndVerifies() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET, ISSUER, 900);
        String token = util.generateAccessToken("CIT-101", "user@example.com", "Test User", Set.of("CITIZEN"));
        assertNotNull(token);

        AuthPrincipal principal = util.verifyAccessToken(token);
        assertNotNull(principal);
        assertEquals("CIT-101", principal.userId());
        assertEquals("user@example.com", principal.email());
        assertEquals("Test User", principal.fullName());
        assertTrue(principal.hasRole(Role.CITIZEN));
        assertFalse(principal.hasRole(Role.ADMIN));
        assertEquals(ISSUER, principal.issuer());
        assertNotNull(principal.jti());
        assertFalse(principal.jti().isBlank());
        assertTrue(principal.expiresAtEpochSeconds() > Instant.now().getEpochSecond());
    }

    @Test
    void jwtRejectsInvalidSignatureMalformedExpiredAndWrongIssuer() {
        JwtTokenUtil util = new JwtTokenUtil(TEST_SECRET, ISSUER, 900);
        JwtTokenUtil otherKey = new JwtTokenUtil(OTHER_SECRET, ISSUER, 900);
        JwtTokenUtil otherIssuer = new JwtTokenUtil(TEST_SECRET, "evil-issuer", 900);
        JwtTokenUtil otherAudience = new JwtTokenUtil(TEST_SECRET, ISSUER, "wrong-audience", 900, null);

        String valid = util.generateAccessToken("CIT-101", "u@example.com", "U", Set.of("CITIZEN"));
        assertNull(otherKey.verifyAccessToken(valid));
        assertNull(otherIssuer.verifyAccessToken(valid));
        assertNull(otherAudience.verifyAccessToken(valid));
        assertNull(util.verifyAccessToken("not-a-jwt"));
        assertNull(util.verifyAccessToken("a.b.c"));
        assertNull(util.verifyAccessToken(""));
        assertNull(util.verifyAccessToken(null));

        // alg:none attack
        String algNoneHeader = Base64.getUrlEncoder().withoutPadding()
                .encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String fakePayload = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("{\"iss\":\"samanvay-ai\",\"sub\":\"CIT-ADMIN\",\"jti\":\"1\",\"roles\":[\"ADMIN\"],\"exp\":" + (Instant.now().getEpochSecond() + 3600) + "}").getBytes(StandardCharsets.UTF_8));
        assertNull(util.verifyAccessToken(algNoneHeader + "." + fakePayload + ".sig"));
    }

    @Test
    void internalTokenVerificationIsStrict() {
        assertTrue(SecurityConstants.isValidInternalToken("secret-internal-123", "secret-internal-123"));
        assertFalse(SecurityConstants.isValidInternalToken("secret-internal-123", "wrong-token"));
        assertFalse(SecurityConstants.isValidInternalToken("", "anything"));
        assertFalse(SecurityConstants.isValidInternalToken("secret-internal-123", null));
    }

    @Test
    void maskIdentifierHidesSensitiveDetails() {
        assertEquals("a***@samanvay.ai", SecurityConstants.maskIdentifier("aarav@samanvay.ai"));
        assertEquals("+9***10", SecurityConstants.maskIdentifier("+919876543210"));
    }
}
