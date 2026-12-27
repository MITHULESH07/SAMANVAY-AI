package ai.samanvay.orchestrator.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory sliding-window rate limiter protecting authentication endpoints
 * from brute-force and credential-stuffing attacks.
 */
@Service
public class LoginRateLimiter {

    private static final long WINDOW_SECONDS = 60L;
    private final int maxRequestsPerMinute;
    private final Map<String, Deque<Long>> attempts = new ConcurrentHashMap<>();

    public LoginRateLimiter(
            @Value("${samanvay.auth.rate-limit-per-minute:${AUTH_RATE_LIMIT_PER_MINUTE:20}}") int maxRequestsPerMinute) {
        this.maxRequestsPerMinute = Math.max(5, maxRequestsPerMinute);
    }

    public boolean allowRequest(String key) {
        if (key == null || key.isBlank()) return true;
        long now = Instant.now().getEpochSecond();
        long cutoff = now - WINDOW_SECONDS;
        Deque<Long> q = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) {
                q.pollFirst();
            }
            if (q.size() >= maxRequestsPerMinute) {
                return false;
            }
            q.addLast(now);
            return true;
        }
    }

    public void reset(String key) {
        if (key != null) {
            attempts.remove(key);
        }
    }

    public int getMaxRequestsPerMinute() {
        return maxRequestsPerMinute;
    }
}
