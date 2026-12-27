package ai.samanvay.common.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * BCrypt password hashing with constant-time verification and legacy PBKDF2 compatibility
 * so pre-existing accounts migrate seamlessly to BCrypt upon successful login.
 */
public final class PasswordHasher {

    private static final int BCRYPT_STRENGTH = 12;
    private static final int LEGACY_PBKDF2_ITERATIONS = 65536;
    private static final int LEGACY_PBKDF2_KEY_BITS = 256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final BCryptPasswordEncoder BCRYPT = new BCryptPasswordEncoder(BCRYPT_STRENGTH, RANDOM);

    private PasswordHasher() {}

    public static String hashBcrypt(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("Password must not be empty");
        }
        return BCRYPT.encode(rawPassword);
    }

    public static boolean verifyBcrypt(String rawPassword, String bcryptHash) {
        if (rawPassword == null || bcryptHash == null || bcryptHash.isBlank()) {
            return false;
        }
        if (!isBcryptHash(bcryptHash)) {
            return false;
        }
        return BCRYPT.matches(rawPassword, bcryptHash);
    }

    public static boolean isBcryptHash(String hash) {
        return hash != null && (hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$"));
    }

    public static boolean verifyLegacyPbkdf2(String rawPassword, String saltB64, String expectedHashB64) {
        if (rawPassword == null || saltB64 == null || expectedHashB64 == null || saltB64.isBlank()) {
            return false;
        }
        try {
            byte[] salt = Base64.getDecoder().decode(saltB64);
            PBEKeySpec spec = new PBEKeySpec(rawPassword.toCharArray(), salt, LEGACY_PBKDF2_ITERATIONS, LEGACY_PBKDF2_KEY_BITS);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            byte[] hash = skf.generateSecret(spec).getEncoded();
            String computed = Base64.getEncoder().encodeToString(hash);
            return MessageDigest.isEqual(
                    computed.getBytes(StandardCharsets.UTF_8),
                    expectedHashB64.getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean verify(String rawPassword, String storedHash, String legacySalt) {
        if (isBcryptHash(storedHash)) {
            return verifyBcrypt(rawPassword, storedHash);
        }
        return verifyLegacyPbkdf2(rawPassword, legacySalt, storedHash);
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 hashing failed", e);
        }
    }

    public static String generateOpaqueToken(int byteLength) {
        byte[] bytes = new byte[Math.max(32, byteLength)];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
