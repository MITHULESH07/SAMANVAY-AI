package ai.samanvay.orchestrator.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

/**
 * Pure JDK HS256 JWT & PBKDF2 password hashing service for Citizen authentication.
 */
@Service
public class CitizenJwtService {

    private static final long TTL_SECONDS = 24 * 3600L;
    private static final int PBKDF2_ITERATIONS = 65536;
    private static final int PBKDF2_KEY_BITS = 256;

    private final byte[] secretBytes;
    private final ObjectMapper objectMapper;
    private final SecureRandom random = new SecureRandom();

    public CitizenJwtService(
            @Value("${samanvay.jwt.secret:${JWT_SECRET:samanvay-ai-demo-jwt-secret-key-2026-change-in-prod}}") String secret,
            ObjectMapper objectMapper) {
        this.secretBytes = secret.getBytes(StandardCharsets.UTF_8);
        this.objectMapper = objectMapper;
    }

    // ==================== JWT (HS256) ====================

    public String generateToken(String citizenId, String name, String email) {
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + TTL_SECONDS;

            String headerJson = objectMapper.writeValueAsString(Map.of("alg", "HS256", "typ", "JWT"));
            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", citizenId);
            claims.put("citizenId", citizenId);
            claims.put("name", name != null ? name : "");
            claims.put("email", email != null ? email : "");
            claims.put("role", "CITIZEN");
            claims.put("iat", now);
            claims.put("exp", exp);
            String payloadJson = objectMapper.writeValueAsString(claims);

            String headerB64 = b64UrlEncode(headerJson.getBytes(StandardCharsets.UTF_8));
            String payloadB64 = b64UrlEncode(payloadJson.getBytes(StandardCharsets.UTF_8));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = b64UrlEncode(hmacSha256(signingInput));
            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to sign JWT: " + e.getMessage(), e);
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> verifyToken(String token) {
        if (token == null || token.isBlank()) return null;
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return null;

            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) return null;

            String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            Map<String, Object> claims = objectMapper.readValue(payloadJson, Map.class);

            Object expObj = claims.get("exp");
            if (!(expObj instanceof Number n)) return null;
            if (Instant.now().getEpochSecond() >= n.longValue()) return null;

            return claims;
        } catch (Exception e) {
            return null;
        }
    }

    public long getTtlSeconds() {
        return TTL_SECONDS;
    }

    // ==================== PASSWORD HASHING (PBKDF2) ====================

    public String generateSalt() {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        return Base64.getEncoder().encodeToString(salt);
    }

    public String hashPassword(String password, String saltB64) {
        try {
            byte[] salt = Base64.getDecoder().decode(saltB64);
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, PBKDF2_ITERATIONS, PBKDF2_KEY_BITS);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] hash = skf.generateSecret(spec).getEncoded();
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException("Password hashing failed", e);
        }
    }

    public boolean verifyPassword(String password, String saltB64, String expectedHashB64) {
        if (password == null || saltB64 == null || expectedHashB64 == null) return false;
        String computed = hashPassword(password, saltB64);
        return MessageDigest.isEqual(
                computed.getBytes(StandardCharsets.UTF_8),
                expectedHashB64.getBytes(StandardCharsets.UTF_8)
        );
    }

    private byte[] hmacSha256(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secretBytes, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    private String b64UrlEncode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
