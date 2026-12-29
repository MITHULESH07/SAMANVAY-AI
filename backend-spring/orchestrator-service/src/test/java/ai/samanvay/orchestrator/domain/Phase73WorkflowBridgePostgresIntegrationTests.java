package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.WorkflowBridgeDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.WorkflowBridgeService.BadRequestException;
import ai.samanvay.orchestrator.domain.WorkflowBridgeService.BridgeFailureStage;
import ai.samanvay.orchestrator.domain.WorkflowBridgeService.ConflictException;
import ai.samanvay.orchestrator.domain.WorkflowBridgeService.ForbiddenException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Phase 7.3 PostgreSQL integration tests covering:
 *  - Trusted service validation (unknown/unsupported/duplicate rejection)
 *  - Multi-service atomic creation (parent + N independent DRAFT applications + N consents + history + events + audit)
 *  - Unselected services are NOT created
 *  - Explicit per-service consent enforcement (no missing or cross-service consent reuse)
 *  - Strict citizen ownership (cross-citizen review/confirm rejected with ForbiddenException)
 *  - Persistent idempotency (same key + same payload replays; same key + different payload returns 409 conflict)
 *  - Full transactional rollback at every BridgeFailureStage
 *  - Concurrent confirmation requests produce exactly one logical result
 */
class Phase73WorkflowBridgePostgresIntegrationTests {

    private static SamanvayDatabaseService db;
    private static TrustedServiceCatalog catalog;
    private static WorkflowBridgeService bridge;
    private static boolean dbAvailable = false;

    private String runTag;
    private String citAId;
    private String citBId;
    private String wfId;
    private AuthPrincipal citAP;
    private AuthPrincipal citBP;

    @BeforeAll
    static void initDb() {
        String url = System.getenv().getOrDefault("QA_DB_URL", "jdbc:postgresql://127.0.0.1:5433/samanvay_qa");
        String user = System.getenv().getOrDefault("QA_DB_USER", "postgres");
        String pass = System.getenv().getOrDefault("QA_DB_PASSWORD", "qa_local_only_pw");
        ObjectMapper om = new ObjectMapper();
        try {
            CitizenJwtService jwt = new CitizenJwtService(
                    "U2FtYW52YXlBSV9RQV9Mb2NhbF9Pbmx5X0pXVF9TZWNyZXRfMjAyNl9TdHJvbmdLZXlfMTIzNDU2Nzg5MA==",
                    "samanvay-ai", 900L, 604800L, false, om);
            db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, om);
            db.init();
            catalog = new TrustedServiceCatalog();
            bridge = new WorkflowBridgeService(db, catalog, om);
            dbAvailable = true;
        } catch (Exception e) {
            dbAvailable = false;
            if ("true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"))) {
                fail("REQUIRE_POSTGRES_IT=true but PostgreSQL is unavailable: " + e.getMessage());
            }
        }
    }

    @BeforeEach
    void setup() {
        if ("true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"))) {
            assertTrue(dbAvailable, "REQUIRE_POSTGRES_IT=true but PostgreSQL is unavailable");
        } else {
            Assumptions.assumeTrue(dbAvailable, "Isolated QA PostgreSQL not reachable");
        }
        bridge.setInjectedFailure(BridgeFailureStage.NONE);
        runTag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        citAId = "CITA-73-" + runTag;
        citBId = "CITB-73-" + runTag;
        wfId = "REQ-73-" + runTag;

        insertUser(citAId, "cita73." + runTag + "@qa.local", "Citizen A 73");
        insertUser(citBId, "citb73." + runTag + "@qa.local", "Citizen B 73");

        long exp = (System.currentTimeMillis() / 1000L) + 900L;
        citAP = new AuthPrincipal(citAId, "cita73@qa.local", "Citizen A 73", Set.of("CITIZEN"), "jti-a", "samanvay-ai", exp);
        citBP = new AuthPrincipal(citBId, "citb73@qa.local", "Citizen B 73", Set.of("CITIZEN"), "jti-b", "samanvay-ai", exp);

        try (Connection conn = db.openConnection()) {
            exec(conn, """
                    INSERT INTO workflow_states (request_id, citizen_id, status, intent, query_text, approval_state, duration_ms, state_json, created_at, updated_at)
                    VALUES (?, ?, 'COMPLETED', 'MULTI_UPDATE', 'Update my address in Aadhaar, PAN and Voter ID', 'NONE', 120, '{}', NOW()::text, NOW()::text)
                    """, wfId, citAId);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    @AfterEach
    void cleanup() {
        if (!dbAvailable) return;
        bridge.setInjectedFailure(BridgeFailureStage.NONE);
        try (Connection conn = db.openConnection()) {
            exec(conn, "DELETE FROM audit_logs WHERE actor_id IN (?, ?)", citAId, citBId);
            exec(conn, "DELETE FROM workflow_states WHERE request_id = ?", wfId);
            exec(conn, "DELETE FROM user_accounts WHERE citizen_id IN (?, ?)", citAId, citBId);
        } catch (Exception ignored) {}
    }

    @Test
    void reviewAndConfirmSelectedSubsetCreatesIndependentDraftAppsAndReplaysIdempotently() throws Exception {
        WorkflowReviewResponse review = bridge.reviewWorkflow(wfId, citAP);
        assertFalse(review.alreadyConfirmed());
        assertEquals(3, review.proposedServices().size());

        // Cross-citizen review & confirm MUST fail
        assertThrows(ForbiddenException.class, () -> bridge.reviewWorkflow(wfId, citBP));
        assertThrows(ForbiddenException.class, () -> bridge.confirmWorkflow(wfId, citBP,
                new WorkflowConfirmRequest("k-b-" + runTag, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                ))));

        // Confirm ONLY AADHAAR and PAN (leave VOTER_ID unselected!)
        String idemKey = "idem-" + runTag;
        WorkflowConfirmRequest req = new WorkflowConfirmRequest(idemKey, List.of(
                new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of("city", "Bengaluru")),
                new SelectedServicePayload("PAN", "ADDRESS_UPDATE", true, "v1.0", Map.of("city", "Bengaluru"))
        ));
        WorkflowConfirmResponse created = bridge.confirmWorkflow(wfId, citAP, req);
        assertTrue(created.success());
        assertFalse(created.replayed());
        assertEquals("CREATED", created.overallStatus());
        assertEquals(2, created.applications().size());
        for (CreatedApplicationSummary a : created.applications()) {
            assertEquals("DRAFT", a.applicationStatus());
            assertNotNull(a.consentId());
        }
        assertEquals(2, countForRequest("application_records", created.serviceRequestId()));
        assertEquals(2, countRows("consent_records", "service_request_id", created.serviceRequestId()));

        // Replay with SAME key + SAME payload -> returns existing result, ZERO duplicates
        WorkflowConfirmResponse replayed = bridge.confirmWorkflow(wfId, citAP, req);
        assertTrue(replayed.replayed());
        assertEquals(created.serviceRequestId(), replayed.serviceRequestId());
        assertEquals(2, countForRequest("application_records", created.serviceRequestId()));

        // Reuse SAME key with DIFFERENT payload -> ConflictException
        assertThrows(ConflictException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest(idemKey, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                ))));

        // Confirming same workflow again with a DIFFERENT key -> ConflictException
        assertThrows(ConflictException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest("other-key-" + runTag, List.of(
                        new SelectedServicePayload("VOTER_ID", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                ))));
    }

    @Test
    void rejectsUnknownDuplicateUnsupportedAndMissingConsent() {
        // Unknown service
        assertThrows(BadRequestException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest("k1-" + runTag, List.of(
                        new SelectedServicePayload("PASSPORT_FAKE", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                ))));
        // Duplicate service
        assertThrows(BadRequestException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest("k2-" + runTag, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of()),
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                ))));
        // Unsupported operation
        assertThrows(BadRequestException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest("k3-" + runTag, List.of(
                        new SelectedServicePayload("PAN", "MOBILE_EMAIL_UPDATE", true, "v1.0", Map.of())
                ))));
        // Missing consent for second service (first consent cannot authorize second!)
        assertThrows(BadRequestException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                new WorkflowConfirmRequest("k4-" + runTag, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of()),
                        new SelectedServicePayload("PAN", "ADDRESS_UPDATE", false, "v1.0", Map.of())
                ))));
    }

    @Test
    void failureInjectionRollsBackAllBridgeRecords() throws Exception {
        for (BridgeFailureStage stage : List.of(
                BridgeFailureStage.AFTER_REQUEST_INSERT,
                BridgeFailureStage.AFTER_OPERATION_INSERT,
                BridgeFailureStage.AFTER_APPLICATION_INSERT,
                BridgeFailureStage.AFTER_CONSENT_INSERT,
                BridgeFailureStage.AFTER_HISTORY_INSERT,
                BridgeFailureStage.AFTER_AUDIT_INSERT)) {
            int reqBefore = countRows("service_requests", "citizen_id", citAId);
            int confBefore = countRows("workflow_confirmations", "workflow_id", wfId);

            bridge.setInjectedFailure(stage);
            assertThrows(IllegalStateException.class, () -> bridge.confirmWorkflow(wfId, citAP,
                    new WorkflowConfirmRequest("rb-" + stage + "-" + runTag, List.of(
                            new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                    ))), "Expected rollback failure at " + stage);
            bridge.setInjectedFailure(BridgeFailureStage.NONE);

            assertEquals(reqBefore, countRows("service_requests", "citizen_id", citAId), "service_requests must roll back at " + stage);
            assertEquals(confBefore, countRows("workflow_confirmations", "workflow_id", wfId), "workflow_confirmations must roll back at " + stage);
        }
    }

    @Test
    void concurrentConfirmationsProduceExactlyOneParentRequest() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        Callable<String> t1 = () -> {
            gate.await();
            try {
                var r = bridge.confirmWorkflow(wfId, citAP, new WorkflowConfirmRequest("c1-" + runTag, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                )));
                return "OK:" + r.serviceRequestId();
            } catch (ConflictException e) { return "CONFLICT"; }
        };
        Callable<String> t2 = () -> {
            gate.await();
            try {
                var r = bridge.confirmWorkflow(wfId, citAP, new WorkflowConfirmRequest("c2-" + runTag, List.of(
                        new SelectedServicePayload("AADHAAR", "ADDRESS_UPDATE", true, "v1.0", Map.of())
                )));
                return "OK:" + r.serviceRequestId();
            } catch (ConflictException e) { return "CONFLICT"; }
        };
        Future<String> f1 = pool.submit(t1);
        Future<String> f2 = pool.submit(t2);
        gate.countDown();
        String r1 = f1.get(10, TimeUnit.SECONDS);
        String r2 = f2.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        long okCount = List.of(r1, r2).stream().filter(s -> s.startsWith("OK:")).count();
        assertEquals(1, okCount, "Exactly one concurrent confirm must succeed; got " + r1 + " / " + r2);
        assertEquals(1, countRows("service_requests", "citizen_id", citAId));
    }

    // ==================== HELPERS ====================

    private void insertUser(String id, String email, String name) {
        try (Connection conn = db.openConnection()) {
            exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', 'ACTIVE', 'BCRYPT')", id, email, name);
            exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = 'CITIZEN'", id);
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private int countForRequest(String table, String srId) throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT count(*) FROM " + table + " t JOIN service_operations so ON so.id = t.service_operation_id WHERE so.service_request_id = ?")) {
            ps.setString(1, srId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    private int countRows(String table, String col, String val) throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM " + table + " WHERE " + col + " = ?")) {
            ps.setString(1, val);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : 0; }
        }
    }

    private void exec(Connection conn, String sql, Object... args) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
