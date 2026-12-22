package ai.samanvay.admin.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class AdminAuthService {

    public record Session(String token, String username, Instant createdAt, Instant expiresAt) {}

    private static final long TTL_SECONDS = 24 * 3600L;
    private final String adminUsername;
    private final String adminPassword;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    public AdminAuthService(
            @Value("${samanvay.admin.username:${ADMIN_USERNAME:admin}}") String adminUsername,
            @Value("${samanvay.admin.password:${ADMIN_PASSWORD:admin123}}") String adminPassword) {
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
    }

    public Session login(String username, String password) {
        if (password == null || password.isBlank()) {
            return null;
        }
        boolean userOk = username == null || username.isBlank() || constantTimeEquals(adminUsername, username.trim());
        boolean passOk = constantTimeEquals(adminPassword, password);
        if (!userOk || !passOk) {
            return null;
        }
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant now = Instant.now();
        Session session = new Session(token, adminUsername, now, now.plusSeconds(TTL_SECONDS));
        sessions.put(token, session);
        return session;
    }

    public Session validate(String token) {
        if (token == null || token.isBlank()) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        if (Instant.now().isAfter(s.expiresAt())) {
            sessions.remove(token);
            return null;
        }
        return s;
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            sessions.remove(token);
        }
    }

    private boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8)
        );
    }
}
