package ai.samanvay.orchestrator.sse;

import ai.samanvay.common.domain.SseEventDto;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Phase 7.5 — Secure, Authorization-Scoped Real-Time SSE Streaming Service.
 *
 * Uses PostgreSQL (application_execution_events & notifications) as the authoritative
 * event source of truth — multi-instance safe, no unbounded in-memory event bus,
 * zero DB transactions held open across stream lifetime.
 *
 * Security guarantees:
 *  - Re-verifies JWT expiry, ACTIVE account status, live role, and (for OPERATOR) active
 *    service assignment + VIEW_APPLICATIONS permission on EVERY poll tick (~2s max revocation lag).
 *  - Enforces bounded concurrent connection limits and graceful shutdown cleanup.
 *  - Never puts tokens in URLs or sensitive data in heartbeats/payloads.
 *
 * Delivery semantics: reconnectable at-least-once delivery with Last-Event-ID cursor replay.
 */
@Service
public class ScopedSseService {

    private static final Logger log = LoggerFactory.getLogger(ScopedSseService.class);
    private static final Duration MAX_REPLAY_AGE = Duration.ofHours(24);
    private static final int MAX_EVENTS_PER_TICK = 50;

    public enum Scope { CITIZEN, OPERATOR, ADMIN }

    public record EventCursor(Instant occurredAt, String eventId) {
        public String encode() {
            return occurredAt.toEpochMilli() + ":" + eventId;
        }
        public static EventCursor parseOrNull(String raw) {
            if (raw == null || raw.isBlank()) return null;
            int idx = raw.indexOf(':');
            if (idx <= 0 || idx >= raw.length() - 1) return null;
            try {
                long ms = Long.parseLong(raw.substring(0, idx).trim());
                String id = raw.substring(idx + 1).trim();
                if (id.isEmpty() || id.length() > 80) return null;
                return new EventCursor(Instant.ofEpochMilli(ms), id);
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    public record PollResult(
            boolean tokenExpired,
            boolean authRevoked,
            boolean cursorReset,
            List<SseEventDto> events,
            EventCursor nextCursor
    ) {}

    public static class TooManyConnectionsException extends RuntimeException {
        public TooManyConnectionsException(String msg) { super(msg); }
    }

    private final SamanvayDatabaseService db;
    private final int maxConnections;
    private final long pollIntervalMs;
    private final long heartbeatIntervalMs;
    private final long streamTimeoutMs;

    private final AtomicInteger activeConnections = new AtomicInteger(0);
    private final Set<SseEmitter> activeEmitters = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService scheduler;

    @Autowired
    public ScopedSseService(
            SamanvayDatabaseService db,
            @Value("${samanvay.sse.max-connections:200}") int maxConnections,
            @Value("${samanvay.sse.poll-interval-ms:2000}") long pollIntervalMs,
            @Value("${samanvay.sse.heartbeat-interval-ms:15000}") long heartbeatIntervalMs,
            @Value("${samanvay.sse.stream-timeout-ms:300000}") long streamTimeoutMs) {
        this.db = db;
        this.maxConnections = Math.max(1, maxConnections);
        this.pollIntervalMs = Math.max(500, pollIntervalMs);
        this.heartbeatIntervalMs = Math.max(5000, heartbeatIntervalMs);
        this.streamTimeoutMs = Math.max(10000, streamTimeoutMs);
        this.scheduler = Executors.newScheduledThreadPool(2, r -> {
            Thread t = new Thread(r, "samanvay-sse-poller");
            t.setDaemon(true);
            return t;
        });
    }

    public ScopedSseService(SamanvayDatabaseService db) {
        this(db, 200, 2000, 15000, 300000);
    }

    public int getActiveConnectionCount() {
        return activeConnections.get();
    }

    @PreDestroy
    public void shutdown() {
        for (SseEmitter emitter : activeEmitters) {
            try { emitter.complete(); } catch (Exception ignored) {}
        }
        activeEmitters.clear();
        scheduler.shutdownNow();
    }

    /**
     * Opens a bounded, authorization-revalidating SseEmitter for the authenticated principal.
     */
    public SseEmitter openStream(AuthPrincipal principal, Scope scope, String lastEventIdHeader) {
        if (activeConnections.incrementAndGet() > maxConnections) {
            activeConnections.decrementAndGet();
            throw new TooManyConnectionsException("Maximum concurrent event stream connections reached.");
        }

        SseEmitter emitter = new SseEmitter(streamTimeoutMs);
        activeEmitters.add(emitter);

        final EventCursor[] cursorRef = new EventCursor[]{resolveInitialCursor(lastEventIdHeader, Instant.now()).cursor};
        final boolean[] initialReset = new boolean[]{resolveInitialCursor(lastEventIdHeader, Instant.now()).reset};
        final long[] lastHeartbeat = new long[]{System.currentTimeMillis()};
        final ScheduledFuture<?>[] futureRef = new ScheduledFuture<?>[1];
        final Runnable cleanup = () -> {
            ScheduledFuture<?> f = futureRef[0];
            if (f != null) f.cancel(false);
            if (activeEmitters.remove(emitter)) {
                activeConnections.decrementAndGet();
            }
        };

        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> { cleanup.run(); emitter.complete(); });
        emitter.onError(ex -> cleanup.run());

        // Send initial connected frame (or cursor-reset notice)
        try {
            if (initialReset[0]) {
                emitter.send(SseEmitter.event().name("cursor-reset").data("{\"reason\":\"expired_or_invalid_cursor\"}"));
            }
            emitter.send(SseEmitter.event().name("connected")
                    .data("{\"scope\":\"" + scope.name() + "\",\"revalidationMs\":" + pollIntervalMs + "}"));
        } catch (IOException e) {
            cleanup.run();
            return emitter;
        }

        futureRef[0] = scheduler.scheduleAtFixedRate(() -> {
            if (!activeEmitters.contains(emitter)) {
                cleanup.run();
                return;
            }
            try {
                PollResult res = pollEventsOnce(principal, scope, cursorRef[0], Instant.now());
                if (res.tokenExpired()) {
                    safeSend(emitter, SseEmitter.event().name("auth-expired").data("{\"reason\":\"token_expired\"}"));
                    cleanup.run();
                    emitter.complete();
                    return;
                }
                if (res.authRevoked()) {
                    safeSend(emitter, SseEmitter.event().name("auth-revoked").data("{\"reason\":\"authorization_revoked\"}"));
                    cleanup.run();
                    emitter.complete();
                    return;
                }
                if (res.cursorReset()) {
                    safeSend(emitter, SseEmitter.event().name("cursor-reset").data("{\"reason\":\"cursor_expired\"}"));
                }
                for (SseEventDto ev : res.events()) {
                    String encodedId = new EventCursor(Instant.parse(ev.occurredAt()), ev.id()).encode();
                    safeSend(emitter, SseEmitter.event()
                            .id(encodedId)
                            .name(ev.eventType())
                            .data(ev));
                }
                cursorRef[0] = res.nextCursor();

                long nowMs = System.currentTimeMillis();
                if (nowMs - lastHeartbeat[0] >= heartbeatIntervalMs) {
                    safeSend(emitter, SseEmitter.event().name("heartbeat").data("{\"ts\":" + nowMs + "}"));
                    lastHeartbeat[0] = nowMs;
                }
            } catch (Exception e) {
                log.debug("SSE stream closed for {}: {}", scope, e.getMessage());
                cleanup.run();
                try { emitter.complete(); } catch (Exception ignored) {}
            }
        }, pollIntervalMs, pollIntervalMs, TimeUnit.MILLISECONDS);

        return emitter;
    }

    /**
     * Authoritative single-tick authorization revalidation + deterministic PostgreSQL poll.
     * Exposed directly for deterministic PostgreSQL integration tests (zero arbitrary sleeps).
     */
    public PollResult pollEventsOnce(AuthPrincipal principal, Scope scope, EventCursor cursor, Instant now) {
        if (principal == null) {
            return new PollResult(false, true, false, List.of(), cursor);
        }
        // 1. Check JWT expiry while stream is open
        if (principal.expiresAtEpochSeconds() > 0 && now.getEpochSecond() >= principal.expiresAtEpochSeconds()) {
            return new PollResult(true, false, false, List.of(), cursor);
        }

        boolean reset = false;
        EventCursor effectiveCursor = cursor;
        if (effectiveCursor == null || effectiveCursor.occurredAt().isBefore(now.minus(MAX_REPLAY_AGE))) {
            if (effectiveCursor != null) reset = true;
            effectiveCursor = new EventCursor(now, "");
        }

        try (Connection conn = db.openConnection()) {
            // 2. Live DB revalidation: account status + roles
            String accountStatus;
            Set<String> liveRoles = new HashSet<>();
            try (PreparedStatement ps = conn.prepareStatement("SELECT account_status FROM user_accounts WHERE citizen_id = ?")) {
                ps.setString(1, principal.userId());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return new PollResult(false, true, reset, List.of(), effectiveCursor);
                    accountStatus = rs.getString("account_status");
                }
            }
            if (!"ACTIVE".equalsIgnoreCase(accountStatus)) {
                return new PollResult(false, true, reset, List.of(), effectiveCursor);
            }
            try (PreparedStatement ps = conn.prepareStatement("""
                    SELECT r.name FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?
                    """)) {
                ps.setString(1, principal.userId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) liveRoles.add(rs.getString("name").toUpperCase());
                }
            }

            List<SseEventDto> events = switch (scope) {
                case CITIZEN -> {
                    if (!liveRoles.contains("CITIZEN")) {
                        yield null;
                    }
                    yield queryCitizenEvents(conn, principal.userId(), effectiveCursor);
                }
                case OPERATOR -> {
                    if (!liveRoles.contains("OPERATOR")) {
                        yield null;
                    }
                    Set<String> activeServices = loadAuthorizedOperatorServices(conn, principal.userId());
                    if (activeServices.isEmpty()) {
                        yield null; // Revoked/empty service assignment closes stream immediately
                    }
                    yield queryOperatorEvents(conn, principal.userId(), activeServices, effectiveCursor);
                }
                case ADMIN -> {
                    if (!liveRoles.contains("ADMIN")) {
                        yield null;
                    }
                    yield queryAdminEvents(conn, effectiveCursor);
                }
            };

            if (events == null) {
                return new PollResult(false, true, reset, List.of(), effectiveCursor);
            }

            EventCursor nextCursor = effectiveCursor;
            if (!events.isEmpty()) {
                SseEventDto last = events.get(events.size() - 1);
                nextCursor = new EventCursor(Instant.parse(last.occurredAt()), last.id());
            }
            return new PollResult(false, false, reset, events, nextCursor);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to poll scoped SSE events", e);
        }
    }

    private Set<String> loadAuthorizedOperatorServices(Connection conn, String operatorId) throws SQLException {
        Set<String> out = new HashSet<>();
        try (PreparedStatement ps = conn.prepareStatement("""
                SELECT service_code, permissions FROM operator_service_assignments
                WHERE operator_id = ? AND active = TRUE
                """)) {
            ps.setString(1, operatorId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String perms = rs.getString("permissions");
                    if (perms != null && Arrays.stream(perms.split(","))
                            .anyMatch(p -> "VIEW_APPLICATIONS".equalsIgnoreCase(p.trim()))) {
                        out.add(rs.getString("service_code").toUpperCase());
                    }
                }
            }
        }
        return out;
    }

    private List<SseEventDto> queryCitizenEvents(Connection conn, String citizenId, EventCursor cursor) throws SQLException {
        String sql = """
            SELECT n.id, n.notification_type AS event_type, n.application_id AS resource_id,
                   'NOTIFICATION' AS resource_type, n.service_code, n.created_at AS occurred_at,
                   n.message AS summary
            FROM notifications n
            WHERE n.user_id = ?
              AND (n.created_at > ? OR (n.created_at = ? AND n.id > ?))
            ORDER BY n.created_at ASC, n.id ASC
            LIMIT ?
            """;
        List<SseEventDto> out = new ArrayList<>();
        Timestamp ts = Timestamp.from(cursor.occurredAt());
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            ps.setTimestamp(2, ts);
            ps.setTimestamp(3, ts);
            ps.setString(4, cursor.eventId());
            ps.setInt(5, MAX_EVENTS_PER_TICK);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SseEventDto(
                            rs.getString("id"), rs.getString("event_type"),
                            rs.getString("resource_id"), rs.getString("resource_type"),
                            rs.getString("service_code"), rs.getTimestamp("occurred_at").toInstant().toString(),
                            rs.getString("summary")));
                }
            }
        }
        return out;
    }

    private List<SseEventDto> queryOperatorEvents(Connection conn, String operatorId, Set<String> services, EventCursor cursor) throws SQLException {
        String sql = """
            SELECT e.id, e.event_type, COALESCE(e.application_id, e.service_request_id) AS resource_id,
                   CASE WHEN e.application_id IS NOT NULL THEN 'APPLICATION' ELSE 'SERVICE_REQUEST' END AS resource_type,
                   COALESCE(a.service_code, o.service_code, 'PLATFORM') AS service_code,
                   e.occurred_at
            FROM application_execution_events e
            LEFT JOIN application_records a ON a.id = e.application_id
            LEFT JOIN service_operations o ON o.id = e.service_operation_id
            WHERE COALESCE(a.service_code, o.service_code) = ANY(?)
              AND (a.assigned_operator_id IS NULL OR a.assigned_operator_id = ? OR e.event_type = 'ADMIN_CLAIM_OVERRIDE')
              AND (e.occurred_at > ? OR (e.occurred_at = ? AND e.id > ?))
            ORDER BY e.occurred_at ASC, e.id ASC
            LIMIT ?
            """;
        List<SseEventDto> out = new ArrayList<>();
        Array svcArr = conn.createArrayOf("varchar", services.toArray(new String[0]));
        Timestamp ts = Timestamp.from(cursor.occurredAt());
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setArray(1, svcArr);
            ps.setString(2, operatorId);
            ps.setTimestamp(3, ts);
            ps.setTimestamp(4, ts);
            ps.setString(5, cursor.eventId());
            ps.setInt(6, MAX_EVENTS_PER_TICK);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SseEventDto(
                            rs.getString("id"), rs.getString("event_type"),
                            rs.getString("resource_id"), rs.getString("resource_type"),
                            rs.getString("service_code"), rs.getTimestamp("occurred_at").toInstant().toString(),
                            rs.getString("event_type") + " (" + rs.getString("service_code") + ")"));
                }
            }
        } finally {
            svcArr.free();
        }
        return out;
    }

    private List<SseEventDto> queryAdminEvents(Connection conn, EventCursor cursor) throws SQLException {
        String sql = """
            SELECT e.id, e.event_type, COALESCE(e.application_id, e.service_request_id) AS resource_id,
                   CASE WHEN e.application_id IS NOT NULL THEN 'APPLICATION' ELSE 'SERVICE_REQUEST' END AS resource_type,
                   COALESCE(a.service_code, o.service_code, 'PLATFORM') AS service_code,
                   e.occurred_at
            FROM application_execution_events e
            LEFT JOIN application_records a ON a.id = e.application_id
            LEFT JOIN service_operations o ON o.id = e.service_operation_id
            WHERE (e.occurred_at > ? OR (e.occurred_at = ? AND e.id > ?))
            ORDER BY e.occurred_at ASC, e.id ASC
            LIMIT ?
            """;
        List<SseEventDto> out = new ArrayList<>();
        Timestamp ts = Timestamp.from(cursor.occurredAt());
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, ts);
            ps.setTimestamp(2, ts);
            ps.setString(3, cursor.eventId());
            ps.setInt(4, MAX_EVENTS_PER_TICK);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new SseEventDto(
                            rs.getString("id"), rs.getString("event_type"),
                            rs.getString("resource_id"), rs.getString("resource_type"),
                            rs.getString("service_code"), rs.getTimestamp("occurred_at").toInstant().toString(),
                            rs.getString("event_type") + " (" + rs.getString("service_code") + ")"));
                }
            }
        }
        return out;
    }

    private record InitialCursor(EventCursor cursor, boolean reset) {}

    private InitialCursor resolveInitialCursor(String rawHeader, Instant now) {
        if (rawHeader == null || rawHeader.isBlank()) {
            return new InitialCursor(new EventCursor(now, ""), false);
        }
        EventCursor parsed = EventCursor.parseOrNull(rawHeader);
        if (parsed == null || parsed.occurredAt().isBefore(now.minus(MAX_REPLAY_AGE))) {
            return new InitialCursor(new EventCursor(now, ""), true);
        }
        return new InitialCursor(parsed, false);
    }

    private void safeSend(SseEmitter emitter, SseEmitter.SseEventBuilder event) throws IOException {
        emitter.send(event);
    }
}
