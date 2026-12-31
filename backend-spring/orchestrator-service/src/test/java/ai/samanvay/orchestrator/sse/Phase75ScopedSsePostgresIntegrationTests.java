package ai.samanvay.orchestrator.sse;

import ai.samanvay.common.domain.SseEventDto;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.sse.ScopedSseService.EventCursor;
import ai.samanvay.orchestrator.sse.ScopedSseService.PollResult;
import ai.samanvay.orchestrator.sse.ScopedSseService.Scope;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;

import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 7.5 — Real PostgreSQL integration tests for Secure Scoped Real-Time SSE:
 * cross-citizen isolation, operator assignment scoping, revocation during active stream,
 * account disablement, JWT expiry, deterministic Last-Event-ID replay, and expired cursor reset.
 */
class Phase75ScopedSsePostgresIntegrationTests {

    private SamanvayDatabaseService db;
    private ScopedSseService sse;
    private String sfx;

    private String citA, citB, oprA, oprB, adm;
    private String reqA, reqB, opA, opB, appA, appB;
    private Instant base;

    @BeforeEach
    void setUp() throws Exception {
        String url = System.getenv().getOrDefault("QA_DB_URL", "");
        String user = System.getenv().getOrDefault("QA_DB_USER", "postgres");
        String pass = System.getenv().getOrDefault("QA_DB_PASSWORD", "");
        boolean requireIt = "true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"));

        if (url.isBlank()) {
            if (requireIt) fail("REQUIRE_POSTGRES_IT=true but QA_DB_URL is not configured.");
            assumeTrue(false, "QA_DB_URL not set; skipping PostgreSQL integration test.");
        }

        ObjectMapper mapper = new ObjectMapper();
        CitizenJwtService jwt = new CitizenJwtService(
                "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==",
                "samanvay-ai", 900L, 604800L, false, mapper);
        db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, mapper);
        db.init();
        sse = new ScopedSseService(db);

        sfx = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        citA = "CIT-S75A-" + sfx;
        citB = "CIT-S75B-" + sfx;
        oprA = "OPR-S75A-" + sfx;
        oprB = "OPR-S75B-" + sfx;
        adm = "ADM-S75-" + sfx;
        reqA = "SR-S75A-" + sfx;
        reqB = "SR-S75B-" + sfx;
        opA = "OP-S75A-" + sfx;
        opB = "OP-S75B-" + sfx;
        appA = "APP-S75A-" + sfx;
        appB = "APP-S75B-" + sfx;
        base = Instant.now().minus(Duration.ofMinutes(10));

        try (Connection conn = db.openConnection()) {
            seedUser(conn, adm, adm.toLowerCase() + "@t.local", "ADMIN", "ACTIVE");
            seedUser(conn, citA, citA.toLowerCase() + "@t.local", "CITIZEN", "ACTIVE");
            seedUser(conn, citB, citB.toLowerCase() + "@t.local", "CITIZEN", "ACTIVE");
            seedUser(conn, oprA, oprA.toLowerCase() + "@t.local", "OPERATOR", "ACTIVE");
            seedUser(conn, oprB, oprB.toLowerCase() + "@t.local", "OPERATOR", "ACTIVE");

            // oprA assigned ONLY to AADHAAR; oprB assigned ONLY to PAN
            exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, 'AADHAAR', 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS', TRUE, ?)",
                    "ASG-S75A-" + sfx, oprA, adm);
            exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, 'PAN', 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS', TRUE, ?)",
                    "ASG-S75B-" + sfx, oprB, adm);

            exec(conn, "INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status) VALUES (?, ?, ?, 'T75', 'A', 'WEB', 'CREATED')", reqA, "SRA-" + sfx, citA);
            exec(conn, "INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status) VALUES (?, ?, ?, 'T75', 'B', 'WEB', 'CREATED')", reqB, "SRB-" + sfx, citB);

            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'AADHAAR', 'ADDRESS_UPDATE', 'CREATED')", opA, "ORA-" + sfx, reqA);
            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'PAN', 'ADDRESS_UPDATE', 'CREATED')", opB, "ORB-" + sfx, reqB);

            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status) VALUES (?, ?, ?, 'AADHAAR', 'DRAFT')", appA, "ARA-" + sfx, opA);
            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status) VALUES (?, ?, ?, 'PAN', 'DRAFT')", appB, "ARB-" + sfx, opB);

            // Seed notifications (1 for citA, 1 for citB)
            exec(conn, "INSERT INTO notifications (id, user_id, application_id, service_code, notification_type, message, idempotency_key, created_at) VALUES (?, ?, ?, 'AADHAAR', 'ADDITIONAL_INFO_REQUIRED', 'Safe msg A', ?, ?)",
                    "NTF-A-" + sfx, citA, appA, "IK-A-" + sfx, Timestamp.from(base.plusSeconds(10)));
            exec(conn, "INSERT INTO notifications (id, user_id, application_id, service_code, notification_type, message, idempotency_key, created_at) VALUES (?, ?, ?, 'PAN', 'APPROVED', 'Safe msg B', ?, ?)",
                    "NTF-B-" + sfx, citB, appB, "IK-B-" + sfx, Timestamp.from(base.plusSeconds(20)));

            // Seed execution events (AADHAAR and PAN)
            exec(conn, "INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at) VALUES (?, ?, ?, ?, 'STATUS_UPDATED', 'OPERATOR', ?, '{}', ?)",
                    "EVT-A-" + sfx, reqA, opA, appA, oprA, Timestamp.from(base.plusSeconds(30)));
            exec(conn, "INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at) VALUES (?, ?, ?, ?, 'STATUS_UPDATED', 'OPERATOR', ?, '{}', ?)",
                    "EVT-B-" + sfx, reqB, opB, appB, oprB, Timestamp.from(base.plusSeconds(40)));
        }
    }

    @Test
    void testCrossCitizenIsolationAndCursorReplay() {
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pA = new AuthPrincipal(citA, citA.toLowerCase() + "@t.local", "A", Set.of("CITIZEN"), "s1", "samanvay-ai", futureExp);
        AuthPrincipal pB = new AuthPrincipal(citB, citB.toLowerCase() + "@t.local", "B", Set.of("CITIZEN"), "s2", "samanvay-ai", futureExp);
        EventCursor start = new EventCursor(base, "");

        // Citizen A sees only Citizen A notification
        PollResult resA = sse.pollEventsOnce(pA, Scope.CITIZEN, start, Instant.now());
        assertFalse(resA.authRevoked());
        assertEquals(1, resA.events().size());
        assertEquals("NTF-A-" + sfx, resA.events().get(0).id());

        // Citizen B cannot replay Citizen A's event even with same cursor
        PollResult resB = sse.pollEventsOnce(pB, Scope.CITIZEN, start, Instant.now());
        assertEquals(1, resB.events().size());
        assertEquals("NTF-B-" + sfx, resB.events().get(0).id());

        // Replaying from nextCursor returns 0 duplicates
        PollResult replayA = sse.pollEventsOnce(pA, Scope.CITIZEN, resA.nextCursor(), Instant.now());
        assertTrue(replayA.events().isEmpty());

        // Expired cursor triggers cursorReset=true safely
        EventCursor expired = new EventCursor(Instant.now().minus(Duration.ofHours(48)), "OLD");
        PollResult resetRes = sse.pollEventsOnce(pA, Scope.CITIZEN, expired, Instant.now());
        assertTrue(resetRes.cursorReset());
        assertTrue(resetRes.events().isEmpty());
    }

    @Test
    void testOperatorScopingRevocationDisablementAndTokenExpiry() throws Exception {
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pOpA = new AuthPrincipal(oprA, oprA.toLowerCase() + "@t.local", "OpA", Set.of("OPERATOR"), "s3", "samanvay-ai", futureExp);
        EventCursor start = new EventCursor(base, "");

        // Operator A (AADHAAR) receives ONLY AADHAAR event, never PAN event
        PollResult resOpA = sse.pollEventsOnce(pOpA, Scope.OPERATOR, start, Instant.now());
        assertFalse(resOpA.authRevoked());
        assertTrue(resOpA.events().stream().anyMatch(e -> e.id().equals("EVT-A-" + sfx)));
        assertTrue(resOpA.events().stream().noneMatch(e -> e.id().equals("EVT-B-" + sfx)));

        // Non-admin rejected from ADMIN scope
        PollResult nonAdmin = sse.pollEventsOnce(pOpA, Scope.ADMIN, start, Instant.now());
        assertTrue(nonAdmin.authRevoked());

        // Expired JWT closes stream immediately
        AuthPrincipal expiredJwt = new AuthPrincipal(oprA, oprA.toLowerCase() + "@t.local", "OpA", Set.of("OPERATOR"), "s3", "samanvay-ai",
                Instant.now().minusSeconds(60).getEpochSecond());
        assertTrue(sse.pollEventsOnce(expiredJwt, Scope.OPERATOR, start, Instant.now()).tokenExpired());

        // Revoking operator assignment stops stream immediately on next poll
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET active = FALSE WHERE operator_id = ?", oprA);
        }
        assertTrue(sse.pollEventsOnce(pOpA, Scope.OPERATOR, start, Instant.now()).authRevoked());

        // Disabling citizen account stops stream immediately on next poll
        AuthPrincipal pA = new AuthPrincipal(citA, citA.toLowerCase() + "@t.local", "A", Set.of("CITIZEN"), "s1", "samanvay-ai", futureExp);
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE user_accounts SET account_status = 'DISABLED' WHERE citizen_id = ?", citA);
        }
        assertTrue(sse.pollEventsOnce(pA, Scope.CITIZEN, start, Instant.now()).authRevoked());
    }

    @Test
    void testAdminStreamReceivesOperationalEventsAndCursorParsing() {
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pAdm = new AuthPrincipal(adm, adm.toLowerCase() + "@t.local", "Adm", Set.of("ADMIN"), "s4", "samanvay-ai", futureExp);
        EventCursor start = new EventCursor(base, "");

        PollResult res = sse.pollEventsOnce(pAdm, Scope.ADMIN, start, Instant.now());
        assertFalse(res.authRevoked());
        assertTrue(res.events().stream().anyMatch(e -> e.id().equals("EVT-A-" + sfx)));
        assertTrue(res.events().stream().anyMatch(e -> e.id().equals("EVT-B-" + sfx)));

        assertNull(EventCursor.parseOrNull("malformed"));
        EventCursor parsed = EventCursor.parseOrNull("1700000000000:EVT-1");
        assertNotNull(parsed);
        assertEquals("EVT-1", parsed.eventId());
    }

    @Test
    void testMoreThan50PendingEventsDeliveredWithoutLoss() throws Exception {
        // Seed 65 events for AADHAAR (in addition to the 2 seeded in setUp -> 67 total after base)
        try (Connection conn = db.openConnection()) {
            for (int i = 0; i < 65; i++) {
                exec(conn, "INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at) VALUES (?, ?, ?, ?, 'STATUS_UPDATED', 'OPERATOR', ?, '{}', ?)",
                        String.format("EVT-BULK-%03d-%s", i, sfx), reqA, opA, appA, oprA, Timestamp.from(base.plusSeconds(100 + i)));
            }
        }
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pAdm = new AuthPrincipal(adm, adm.toLowerCase() + "@t.local", "Adm", Set.of("ADMIN"), "s4", "samanvay-ai", futureExp);

        EventCursor cursor = new EventCursor(base.plusSeconds(90), "");
        PollResult tick1 = sse.pollEventsOnce(pAdm, Scope.ADMIN, cursor, Instant.now());
        assertEquals(50, tick1.events().size(), "First tick must return bounded batch of 50 events");

        java.util.Set<String> seenIds = new java.util.HashSet<>();
        java.util.List<String> bulkDelivered = new java.util.ArrayList<>();
        PollResult curRes = tick1;
        int ticks = 0;
        while (!curRes.events().isEmpty() && ticks < 10) {
            ticks++;
            for (SseEventDto ev : curRes.events()) {
                assertTrue(seenIds.add(ev.id()), "Duplicate event ID delivered across ticks: " + ev.id());
                if (ev.id().startsWith("EVT-BULK-") && ev.id().endsWith("-" + sfx)) {
                    bulkDelivered.add(ev.id());
                }
            }
            curRes = sse.pollEventsOnce(pAdm, Scope.ADMIN, curRes.nextCursor(), Instant.now());
        }
        assertEquals(65, bulkDelivered.size(), "All 65 bulk events must be delivered across ticks without loss");
        assertTrue(ticks >= 2, "65 events must span at least 2 bounded ticks of 50");
        assertEquals(0, curRes.events().size(), "Subsequent tick after drain must return 0 duplicates");
    }

    @Test
    void testBoundedConnectionsAndGracefulShutdown() {
        ScopedSseService limited = new ScopedSseService(db, 2, 2);
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pAdm = new AuthPrincipal(adm, adm.toLowerCase() + "@t.local", "Adm", Set.of("ADMIN"), "s4", "samanvay-ai", futureExp);

        limited.openStream(pAdm, Scope.ADMIN, null);
        limited.openStream(pAdm, Scope.ADMIN, null);
        assertEquals(2, limited.getActiveConnectionCount());
        assertThrows(ScopedSseService.TooManyConnectionsException.class,
                () -> limited.openStream(pAdm, Scope.ADMIN, null));

        limited.shutdown();
        assertEquals(0, limited.getActiveConnectionCount());
    }

    @Test
    void testF7604DispatchPollTickHandlesBoundedPoolAndCleanRetry() throws Exception {
        ScopedSseService bounded = new ScopedSseService(db, 1, 1);
        long futureExp = Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond();
        AuthPrincipal pAdm = new AuthPrincipal(adm, adm.toLowerCase() + "@t.local", "Adm", Set.of("ADMIN"), "s4", "samanvay-ai", futureExp);

        bounded.openStream(pAdm, Scope.ADMIN, null);
        assertEquals(1, bounded.getActiveConnectionCount());

        java.lang.reflect.Field poolField = ScopedSseService.class.getDeclaredField("workerPool");
        poolField.setAccessible(true);
        java.util.concurrent.ThreadPoolExecutor pool = (java.util.concurrent.ThreadPoolExecutor) poolField.get(bounded);

        java.lang.reflect.Field sessionsField = ScopedSseService.class.getDeclaredField("activeSessions");
        sessionsField.setAccessible(true);
        Set<?> sessions = (Set<?>) sessionsField.get(bounded);
        Object session = sessions.iterator().next();
        java.lang.reflect.Method inFlightMethod = session.getClass().getDeclaredMethod("inFlight");
        inFlightMethod.setAccessible(true);
        java.util.concurrent.atomic.AtomicBoolean inFlight = (java.util.concurrent.atomic.AtomicBoolean) inFlightMethod.invoke(session);

        // Verify queue capacity is genuinely bounded to maxConnections (1)
        assertEquals(1, pool.getQueue().remainingCapacity());

        java.util.concurrent.CountDownLatch workerStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch releaseBlocker = new java.util.concurrent.CountDownLatch(1);

        // 1. Occupy the single worker thread
        pool.execute(() -> {
            workerStarted.countDown();
            try {
                releaseBlocker.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertTrue(workerStarted.await(5, java.util.concurrent.TimeUnit.SECONDS), "Worker thread did not start in time");

        // 2. Fill the bounded ArrayBlockingQueue(1)
        pool.execute(() -> {
            try {
                releaseBlocker.await(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        assertEquals(0, pool.getQueue().remainingCapacity(), "Bounded queue must be completely full");

        // 3. dispatchPollTick() MUST hit RejectedExecutionException and reset inFlight back to false
        assertFalse(inFlight.get());
        bounded.dispatchPollTick();
        assertFalse(inFlight.get(), "Rejected dispatch must reset session.inFlight() back to false");
        assertEquals(1, bounded.getActiveConnectionCount(), "Rejected dispatch must not drop active connection count");

        // 4. Release capacity and wait deterministically for both blocker tasks to finish
        releaseBlocker.countDown();
        long targetCompleted = 2L;
        long deadline = System.currentTimeMillis() + 5000L;
        while (pool.getCompletedTaskCount() < targetCompleted && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(pool.getCompletedTaskCount() >= targetCompleted, "Blocker tasks did not complete after release");

        // 5. Capture completion count BEFORE dispatch so a fast retry cannot race past the target
        long afterRetryTarget = pool.getCompletedTaskCount() + 1L;
        bounded.dispatchPollTick();
        deadline = System.currentTimeMillis() + 5000L;
        while (pool.getCompletedTaskCount() < afterRetryTarget && System.currentTimeMillis() < deadline) {
            Thread.onSpinWait();
        }
        assertTrue(pool.getCompletedTaskCount() >= afterRetryTarget, "Retried poll task did not complete within timeout");
        assertFalse(inFlight.get(), "Completed retry must reset session.inFlight() back to false");
        assertEquals(1, bounded.getActiveConnectionCount());

        // 6. Shutdown cleans up active connections and worker pool
        bounded.shutdown();
        assertEquals(0, bounded.getActiveConnectionCount());
        assertTrue(pool.isShutdown(), "Worker pool must be shut down");
    }

    private void seedUser(Connection conn, String id, String email, String role, String status) throws SQLException {
        exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', ?, 'BCRYPT')",
                id, email, "Synthetic " + role, status);
        exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
    }

    private void exec(Connection conn, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
