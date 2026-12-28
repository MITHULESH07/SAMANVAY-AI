package ai.samanvay.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/**
 * Strict HS256 JWT issuer and verifier shared across the API Gateway and all microservices.
 * Validates algorithm ("HS256"), signature (constant-time), issuer, token type, subject, and expiration.
 * Never embeds passwords or sensitive identity numbers (Aadhaar/PAN/EPIC).
 */
public class JwtTokenUtil {

    private static final int MIN_SECRET_BYTES = 32;

    private final byte[] secretBytes;
    private final String issuer;
    private final String audience;
    private final long accessTtlSeconds;
    private final ObjectMapper objectMapper;

    public JwtTokenUtil(String secret, String issuer, long accessTtlSeconds) {
        this(secret, issuer, SecurityConstants.DEFAULT_JWT_AUDIENCE, accessTtlSeconds, new ObjectMapper());
    }

    public JwtTokenUtil(String secret, String issuer, long accessTtlSeconds, ObjectMapper objectMapper) {
        this(secret, issuer, SecurityConstants.DEFAULT_JWT_AUDIENCE, accessTtlSeconds, objectMapper);
    }

    public JwtTokenUtil(String secret, String issuer, String audience, long accessTtlSeconds, ObjectMapper objectMapper) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalArgumentException(
                    "JWT_SECRET is not configured. Provide a strong random secret (>= 32 bytes) via environment variable.");
        }
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException(
                    "JWT_SECRET must be at least " + MIN_SECRET_BYTES + " bytes long for HS256 security.");
        }
        this.secretBytes = bytes;
        this.issuer = (issuer == null || issuer.isBlank()) ? SecurityConstants.DEFAULT_JWT_ISSUER : issuer.trim();
        this.audience = (audience == null || audience.isBlank()) ? SecurityConstants.DEFAULT_JWT_AUDIENCE : audience.trim();
        this.accessTtlSeconds = accessTtlSeconds > 0 ? accessTtlSeconds : SecurityConstants.DEFAULT_ACCESS_TOKEN_TTL_SECONDS;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    public String generateAccessToken(String userId, String email, String fullName, Collection<String> roles) {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("JWT subject (userId) is required");
        }
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + accessTtlSeconds;
            String jti = UUID.randomUUID().toString();
            Set<String> normalizedRoles = AuthPrincipal.normalizeRoles(roles);
            if (normalizedRoles.isEmpty()) {
                normalizedRoles = Set.of(Role.CITIZEN.name());
            }

            Map<String, Object> header = new LinkedHashMap<>();
            header.put("alg", "HS256");
            header.put("typ", "JWT");

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("iss", issuer);
            claims.put("aud", audience);
            claims.put("sub", userId);
            claims.put("jti", jti);
            claims.put("typ", "access");
            claims.put("email", email != null ? email : "");
            claims.put("name", fullName != null ? fullName : "");
            claims.put("roles", new ArrayList<>(normalizedRoles));
            claims.put("iat", now);
            claims.put("exp", exp);

            String headerB64 = b64UrlEncode(objectMapper.writeValueAsBytes(header));
            String payloadB64 = b64UrlEncode(objectMapper.writeValueAsBytes(claims));
            String signingInput = headerB64 + "." + payloadB64;
            String sigB64 = b64UrlEncode(hmacSha256(signingInput));
            return signingInput + "." + sigB64;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to generate JWT access token", e);
        }
    }

    /**
     * Verifies signature, algorithm, issuer, token type, subject, and expiration.
     * Returns null on any invalid/expired/malformed token (never throws on untrusted input).
     */
    @SuppressWarnings("unchecked")
    public AuthPrincipal verifyAccessToken(String token) {
        if (token == null || token.isBlank()) return null;
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) return null;
            if (parts[0].isBlank() || parts[1].isBlank() || parts[2].isBlank()) return null;

            // 1. Strictly enforce HS256 algorithm (prevents alg:none and algorithm-confusion attacks)
            byte[] headerBytes = Base64.getUrlDecoder().decode(parts[0]);
            Map<String, Object> header = objectMapper.readValue(headerBytes, Map.class);
            if (!"HS256".equals(String.valueOf(header.get("alg")))) {
                return null;
            }

            // 2. Verify HMAC-SHA256 signature in constant time
            String signingInput = parts[0] + "." + parts[1];
            byte[] expectedSig = hmacSha256(signingInput);
            byte[] actualSig = Base64.getUrlDecoder().decode(parts[2]);
            if (!MessageDigest.isEqual(expectedSig, actualSig)) {
                return null;
            }

            // 3. Parse claims
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, Map.class);

            // 4. Verify expiration
            Object expObj = claims.get("exp");
            if (!(expObj instanceof Number expNum)) return null;
            long exp = expNum.longValue();
            if (Instant.now().getEpochSecond() >= exp) return null;

            // 5. Verify issuer
            String tokenIss = String.valueOf(claims.getOrDefault("iss", ""));
            if (!issuer.equals(tokenIss)) return null;

            // 5b. Verify audience
            Object audObj = claims.get("aud");
            boolean audMatch = false;
            if (audObj instanceof String s) {
                audMatch = audience.equals(s);
            } else if (audObj instanceof Collection<?> col) {
                audMatch = col.stream().anyMatch(a -> audience.equals(String.valueOf(a)));
            }
            if (!audMatch) return null;

            // 6. Verify token type if present (reject refresh tokens masquerading as access tokens)
            Object typObj = claims.get("typ");
            if (typObj != null && !"access".equals(String.valueOf(typObj))) {
                return null;
            }

            // 7. Verify subject & jti
            String sub = claims.get("sub") instanceof String s ? s.trim() : "";
            String jti = claims.get("jti") instanceof String s ? s.trim() : "";
            if (sub.isEmpty() || jti.isEmpty()) return null;

            // 8. Extract roles
            Set<String> roles = new LinkedHashSet<>();
            Object rolesObj = claims.get("roles");
            if (rolesObj instanceof Collection<?> col) {
                for (Object r : col) {
                    Role parsed = Role.fromString(String.valueOf(r));
                    if (parsed != null) roles.add(parsed.name());
                }
            }
            if (roles.isEmpty() && claims.get("role") instanceof String singleRole) {
                Role parsed = Role.fromString(singleRole);
                if (parsed != null) roles.add(parsed.name());
            }
            if (roles.isEmpty()) {
                return null;
            }

            String email = claims.get("email") instanceof String s ? s : "";
            String fullName = claims.get("name") instanceof String s ? s : "";

            return new AuthPrincipal(sub, email, fullName, roles, jti, tokenIss, exp);
        } catch (Exception e) {
            return null;
        }
    }

    public String getIssuer() {
        return issuer;
    }

    public String getAudience() {
        return audience;
    }

    public long getAccessTtlSeconds() {
        return accessTtlSeconds;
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
