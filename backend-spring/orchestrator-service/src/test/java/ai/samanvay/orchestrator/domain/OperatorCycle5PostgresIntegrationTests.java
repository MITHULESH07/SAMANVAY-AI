package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.CreateOperationPayload;
import ai.samanvay.common.domain.DomainDtos.CreateRequestPayload;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.OperatorTransactionalService.BadRequestException;
import ai.samanvay.orchestrator.domain.OperatorTransactionalService.ClaimConflictException;
import ai.samanvay.orchestrator.domain.OperatorTransactionalService.FailureStage;
import ai.samanvay.orchestrator.domain.OperatorTransactionalService.ForbiddenException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Cycle 5 real PostgreSQL integration tests covering:
 *  - In-transaction TOCTOU elimination (revoked assignment, disabled account, missing permission)
 *  - Transactional reassignment target validation (inactive, citizen, revoked assignment, OPR-A -> OPR-B)
 *  - Full rollback across ALL 6 failure-injection stages
 *  - Concurrent claim race condition safety (SELECT ... FOR UPDATE)
 *
 * Uses isolated synthetic records and cleans them up in @AfterEach.
 */
class OperatorCycle5PostgresIntegrationTests {

    private static SamanvayDatabaseService db;
    private static DomainDataRepository domainRepo;
    private static DomainLifecycleService lifecycle;
    private static OperatorAssignmentRepository assignRepo;
    private static OperatorTransactionalService txService;
    private static boolean dbAvailable = false;

    private String runTag;
    private String adminId;
    private String citId;
    private String oprAId;
    private String oprBId;
    private String reqId;
    private String aadhaarAppId;
    private AuthPrincipal adminP;
    private AuthPrincipal oprAP;
    private AuthPrincipal oprBP;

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
            domainRepo = new DomainDataRepository(db, om);
            lifecycle = new DomainLifecycleService(domainRepo);
            assignRepo = new OperatorAssignmentRepository(db, domainRepo);
            txService = new OperatorTransactionalService(db, om);
            dbAvailable = true;
        } catch (Exception e) {
            dbAvailable = false;
            if ("true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"))) {
                fail("REQUIRE_POSTGRES_IT=true but PostgreSQL is unavailable: " + e.getMessage());
            }
        }
    }

    @BeforeEach
    void setupFixture() {
        if ("true".equalsIgnoreCase(System.getenv("REQUIRE_POSTGRES_IT"))) {
            assertTrue(dbAvailable, "REQUIRE_POSTGRES_IT=true but PostgreSQL is unavailable");
        } else {
            Assumptions.assumeTrue(dbAvailable, "Isolated QA PostgreSQL not reachable on 127.0.0.1:5433");
        }
        txService.setInjectedFailure(FailureStage.NONE);
        runTag = UUID.randomUUID().toString().substring(0, 6).toUpperCase();
        adminId = "ADM-C5-" + runTag;
        citId = "CIT-C5-" + runTag;
        oprAId = "OPR-C5A-" + runTag;
        oprBId = "OPR-C5B-" + runTag;

        insertUser(adminId, "admin.c5." + runTag + "@qa.local", "Admin C5", "ACTIVE", "ADMIN");
        insertUser(citId, "cit.c5." + runTag + "@qa.local", "Citizen C5", "ACTIVE", "CITIZEN");
        insertUser(oprAId, "opra.c5." + runTag + "@qa.local", "Operator A C5", "ACTIVE", "OPERATOR");
        insertUser(oprBId, "oprb.c5." + runTag + "@qa.local", "Operator B C5", "ACTIVE", "OPERATOR");

        List<String> allPerms = List.of("VIEW_APPLICATIONS", "VERIFY_DOCUMENTS", "UPDATE_STATUS",
                "REQUEST_INFORMATION", "APPROVE_APPLICATION", "REJECT_APPLICATION");
        assignRepo.createAssignment(oprAId, "AADHAAR", allPerms, adminId);
        assignRepo.createAssignment(oprBId, "AADHAAR", allPerms, adminId);

        long exp = (System.currentTimeMillis() / 1000L) + 900L;
        adminP = new AuthPrincipal(adminId, "admin.c5@qa.local", "Admin C5", Set.of("ADMIN"), "jti-a", "samanvay-ai", exp);
        oprAP = new AuthPrincipal(oprAId, "opra.c5@qa.local", "Operator A C5", Set.of("OPERATOR"), "jti-1", "samanvay-ai", exp);
        oprBP = new AuthPrincipal(oprBId, "oprb.c5@qa.local", "Operator B C5", Set.of("OPERATOR"), "jti-2", "samanvay-ai", exp);

        AuthPrincipal citP = new AuthPrincipal(citId, "cit.c5@qa.local", "Citizen C5", Set.of("CITIZEN"), "jti-c", "samanvay-ai", exp);
        var req = lifecycle.createMultiServiceRequest(citP, new CreateRequestPayload(
                "ADDRESS_UPDATE", "Cycle 5 integration fixture", "WEB",
                List.of(new CreateOperationPayload("AADHAAR", "ADDRESS_UPDATE", Map.of("newCity", "Bengaluru")))
        ));
        reqId = req.id();
        aadhaarAppId = req.operations().get(0).application().id();
    }

    @AfterEach
    void cleanup() {
        if (!dbAvailable) return;
        txService.setInjectedFailure(FailureStage.NONE);
        try (Connection conn = db.openConnection()) {
            exec(conn, "DELETE FROM audit_logs WHERE resource_id = ?", aadhaarAppId);
            exec(conn, "DELETE FROM service_requests WHERE id = ?", reqId);
            exec(conn, "DELETE FROM operator_service_assignments WHERE operator_id IN (?, ?)", oprAId, oprBId);
            exec(conn, "DELETE FROM user_accounts WHERE citizen_id IN (?, ?, ?, ?)", citId, oprAId, oprBId, adminId);
        } catch (Exception ignored) {}
    }

    @Test
    void revokedAssignmentBlockedInsideTransaction() throws Exception {
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET active = FALSE WHERE operator_id = ?", oprAId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "should fail", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of()));
        assertEquals("DRAFT", queryAppStatus());
        assertNull(queryAppOwner());
    }

    @Test
    void disabledOperatorAccountBlockedInsideTransaction() throws Exception {
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE user_accounts SET account_status = 'DISABLED' WHERE citizen_id = ?", oprAId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "should fail", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of()));
        assertEquals("DRAFT", queryAppStatus());
    }

    @Test
    void removedPermissionBlockedInsideTransaction() throws Exception {
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET permissions = 'VIEW_APPLICATIONS' WHERE operator_id = ?", oprAId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "should fail", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of()));
        assertEquals("DRAFT", queryAppStatus());
    }

    @Test
    void reassignValidatesTargetTransactionallyAndTransfersOprAToOprB() throws Exception {
        // OPR-A prepares & claims
        txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                null, "prepared", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());
        assertEquals(oprAId, queryAppOwner());

        // Reassign to citizen MUST fail
        assertThrows(BadRequestException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, citId, "invalid citizen target"));
        assertEquals(oprAId, queryAppOwner());

        // Disable OPR-B and try reassigning -> MUST fail
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE user_accounts SET account_status = 'DISABLED' WHERE citizen_id = ?", oprBId);
        }
        assertThrows(BadRequestException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "inactive target"));
        assertEquals(oprAId, queryAppOwner());

        // Reactivate OPR-B, revoke assignment -> MUST fail
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE user_accounts SET account_status = 'ACTIVE' WHERE citizen_id = ?", oprBId);
            exec(conn, "UPDATE operator_service_assignments SET active = FALSE WHERE operator_id = ?", oprBId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "revoked assignment"));
        assertEquals(oprAId, queryAppOwner());

        // Restore OPR-B assignment -> explicit OPR-A -> OPR-B reassignment succeeds!
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET active = TRUE WHERE operator_id = ?", oprBId);
        }
        txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "Cycle 5 valid reassignment");
        assertEquals(oprBId, queryAppOwner());

        // OPR-A is now blocked, OPR-B succeeds
        assertThrows(ClaimConflictException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("UPDATE_STATUS"),
                        ApplicationStatus.SUBMITTED, EnumSet.of(ApplicationStatus.READY_FOR_SUBMISSION),
                        "REF-OLD", "old owner", null, null, false, "OPERATOR_SUBMISSION_RECORDED", "MANUAL_SUBMISSION_RECORDED", Map.of()));

        txService.executeOperatorTransition(aadhaarAppId, oprBP, Set.of("UPDATE_STATUS"),
                ApplicationStatus.SUBMITTED, EnumSet.of(ApplicationStatus.READY_FOR_SUBMISSION),
                "UIDAI-C5-001", "new owner submitted", null, null, false, "OPERATOR_SUBMISSION_RECORDED", "MANUAL_SUBMISSION_RECORDED", Map.of());
        assertEquals("SUBMITTED", queryAppStatus());
    }

    @Test
    void failureInjectionRollsBackEveryStageCleanly() throws Exception {
        for (FailureStage stage : List.of(
                FailureStage.AFTER_APP_UPDATE,
                FailureStage.AFTER_OP_UPDATE,
                FailureStage.AFTER_PARENT_AGGREGATION,
                FailureStage.AFTER_HISTORY_INSERT,
                FailureStage.AFTER_EVENT_INSERT,
                FailureStage.AFTER_AUDIT_INSERT)) {
            String baseAppStatus = queryAppStatus();
            String baseOwner = queryAppOwner();
            String baseOpStatus = queryOperationStatus();
            String baseReqStatus = queryParentRequestStatus();
            int histBefore = countRows("application_status_history", "application_id", aadhaarAppId);
            int evtBefore = countRows("application_execution_events", "application_id", aadhaarAppId);
            int audBefore = countRows("audit_logs", "resource_id", aadhaarAppId);

            txService.setInjectedFailure(stage);
            assertThrows(IllegalStateException.class, () ->
                    txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                            ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                            null, "rollback test " + stage, null, null, false,
                            "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of()),
                    "Expected injected failure at " + stage);
            txService.setInjectedFailure(FailureStage.NONE);

            assertEquals(baseAppStatus, queryAppStatus(), "application_status must roll back at " + stage);
            assertEquals(baseOwner, queryAppOwner(), "assigned_operator_id must roll back at " + stage);
            assertEquals(baseOpStatus, queryOperationStatus(), "operation_status must roll back at " + stage);
            assertEquals(baseReqStatus, queryParentRequestStatus(), "overall_status must roll back at " + stage);
            assertEquals(histBefore, countRows("application_status_history", "application_id", aadhaarAppId), "History must roll back at " + stage);
            assertEquals(evtBefore, countRows("application_execution_events", "application_id", aadhaarAppId), "Events must roll back at " + stage);
            assertEquals(audBefore, countRows("audit_logs", "resource_id", aadhaarAppId), "Audit must roll back at " + stage);
        }
    }

    @Test
    void adminReassignFailureInjectionRollsBackAllWrites() throws Exception {
        txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                null, "prepared", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());

        for (FailureStage stage : List.of(
                FailureStage.AFTER_APP_UPDATE,
                FailureStage.AFTER_HISTORY_INSERT,
                FailureStage.AFTER_EVENT_INSERT,
                FailureStage.AFTER_AUDIT_INSERT)) {
            String baseOwner = queryAppOwner();
            int histBefore = countRows("application_status_history", "application_id", aadhaarAppId);
            int evtBefore = countRows("application_execution_events", "application_id", aadhaarAppId);
            int audBefore = countRows("audit_logs", "resource_id", aadhaarAppId);

            txService.setInjectedFailure(stage);
            assertThrows(IllegalStateException.class, () ->
                    txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "rollback reassign " + stage));
            txService.setInjectedFailure(FailureStage.NONE);

            assertEquals(baseOwner, queryAppOwner(), "Reassign owner must roll back at " + stage);
            assertEquals(histBefore, countRows("application_status_history", "application_id", aadhaarAppId));
            assertEquals(evtBefore, countRows("application_execution_events", "application_id", aadhaarAppId));
            assertEquals(audBefore, countRows("audit_logs", "resource_id", aadhaarAppId));
        }
    }

    @Test
    void invalidReassignmentTargetsLeaveOwnerAndAuditUnchanged() throws Exception {
        txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                null, "prepared", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());
        int histBefore = countRows("application_status_history", "application_id", aadhaarAppId);
        int evtBefore = countRows("application_execution_events", "application_id", aadhaarAppId);
        int audBefore = countRows("audit_logs", "resource_id", aadhaarAppId);

        // 1. Nonexistent target
        assertThrows(OperatorTransactionalService.NotFoundException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, "NO-SUCH-USER", "bad"));
        // 2. Citizen target
        assertThrows(BadRequestException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, citId, "citizen"));
        // 3. Target lacking VIEW_APPLICATIONS permission
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET permissions = 'UPDATE_STATUS' WHERE operator_id = ?", oprBId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "no view perm"));
        // 4. Inactive admin
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET permissions = 'VIEW_APPLICATIONS' WHERE operator_id = ?", oprBId);
            exec(conn, "UPDATE user_accounts SET account_status = 'DISABLED' WHERE citizen_id = ?", adminId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "inactive admin"));
        // 5. Admin without ADMIN role
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE user_accounts SET account_status = 'ACTIVE' WHERE citizen_id = ?", adminId);
            exec(conn, "DELETE FROM user_roles WHERE user_id = ?", adminId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeAdminReassign(aadhaarAppId, adminP, oprBId, "demoted admin"));

        assertEquals(oprAId, queryAppOwner());
        assertEquals(histBefore, countRows("application_status_history", "application_id", aadhaarAppId));
        assertEquals(evtBefore, countRows("application_execution_events", "application_id", aadhaarAppId));
        assertEquals(audBefore, countRows("audit_logs", "resource_id", aadhaarAppId));
    }

    @Test
    void negativePermissionChecksEnforcedForEveryAction() throws Exception {
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET permissions = 'VIEW_APPLICATIONS' WHERE operator_id = ?", oprAId);
        }
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "prep", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of()));
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("UPDATE_STATUS"),
                        ApplicationStatus.SUBMITTED, EnumSet.of(ApplicationStatus.READY_FOR_SUBMISSION),
                        "REF", "sub", null, null, false, "OPERATOR_SUBMISSION_RECORDED", "MANUAL_SUBMISSION_RECORDED", Map.of()));
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("REQUEST_INFORMATION"),
                        ApplicationStatus.ADDITIONAL_INFO_REQUIRED, EnumSet.of(ApplicationStatus.SUBMITTED, ApplicationStatus.UNDER_VERIFICATION),
                        null, "info", null, "need doc", false, "OPERATOR_INFO_REQUESTED", "STATUS_UPDATED", Map.of()));
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("APPROVE_APPLICATION"),
                        ApplicationStatus.APPROVED, EnumSet.of(ApplicationStatus.UNDER_VERIFICATION),
                        "REF", "ok", null, null, true, "OPERATOR_APPROVAL_RECORDED", "APPLICATION_APPROVED", Map.of()));
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("REJECT_APPLICATION"),
                        ApplicationStatus.REJECTED, EnumSet.of(ApplicationStatus.UNDER_VERIFICATION),
                        null, "bad", null, null, true, "OPERATOR_REJECTION_RECORDED", "APPLICATION_REJECTED", Map.of()));
        assertEquals("DRAFT", queryAppStatus());
    }

    @Test
    void concurrentRoleRevocationAndMutationSerializeProperly() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch gate = new CountDownLatch(1);
        Future<String> mutate = pool.submit(() -> {
            gate.await();
            try {
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "race", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());
                return "MUTATE_OK";
            } catch (ForbiddenException e) {
                return "MUTATE_FORBIDDEN";
            }
        });
        Future<String> revoke = pool.submit(() -> {
            gate.await();
            db.setUserRoles(oprAId, Set.of("CITIZEN"));
            return "REVOKE_OK";
        });
        gate.countDown();
        String mr = mutate.get(10, TimeUnit.SECONDS);
        String rr = revoke.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        assertEquals("REVOKE_OK", rr);
        if ("MUTATE_FORBIDDEN".equals(mr)) {
            assertEquals("DRAFT", queryAppStatus());
            assertNull(queryAppOwner());
        } else {
            assertEquals("MUTATE_OK", mr);
            assertEquals("READY_FOR_SUBMISSION", queryAppStatus());
            assertEquals(oprAId, queryAppOwner());
        }
        // Subsequent mutation MUST fail because role is revoked
        assertThrows(ForbiddenException.class, () ->
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("UPDATE_STATUS"),
                        ApplicationStatus.SUBMITTED, EnumSet.of(ApplicationStatus.READY_FOR_SUBMISSION),
                        "REF", "post-revoke", null, null, false, "OPERATOR_SUBMISSION_RECORDED", "MANUAL_SUBMISSION_RECORDED", Map.of()));
    }

    @Test
    void concurrentClaimsAllowExactlyOneWinner() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch startGate = new CountDownLatch(1);
        Callable<String> taskA = () -> {
            startGate.await();
            try {
                txService.executeOperatorTransition(aadhaarAppId, oprAP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "A", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());
                return "A_OK";
            } catch (Exception e) {
                return "A_ERR:" + e.getClass().getSimpleName();
            }
        };
        Callable<String> taskB = () -> {
            startGate.await();
            try {
                txService.executeOperatorTransition(aadhaarAppId, oprBP, Set.of("VERIFY_DOCUMENTS", "UPDATE_STATUS"),
                        ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(ApplicationStatus.DRAFT),
                        null, "B", null, null, false, "OPERATOR_APPLICATION_PREPARED", "STATUS_UPDATED", Map.of());
                return "B_OK";
            } catch (Exception e) {
                return "B_ERR:" + e.getClass().getSimpleName();
            }
        };
        Future<String> fa = pool.submit(taskA);
        Future<String> fb = pool.submit(taskB);
        startGate.countDown();
        String ra = fa.get(10, TimeUnit.SECONDS);
        String rb = fb.get(10, TimeUnit.SECONDS);
        pool.shutdown();

        long wins = List.of(ra, rb).stream().filter(s -> s.endsWith("_OK")).count();
        assertEquals(1, wins, "Exactly one operator must win concurrent claim; got " + ra + " / " + rb);
        assertEquals("READY_FOR_SUBMISSION", queryAppStatus());
    }

    // ==================== DB HELPERS ====================

    private void insertUser(String id, String email, String name, String status, String role) {
        try (Connection conn = db.openConnection()) {
            exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', ?, 'BCRYPT')", id, email, name, status);
            exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String queryAppStatus() throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT application_status FROM application_records WHERE id = ?")) {
            ps.setString(1, aadhaarAppId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private String queryAppOwner() throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT assigned_operator_id FROM application_records WHERE id = ?")) {
            ps.setString(1, aadhaarAppId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private String queryOperationStatus() throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT so.operation_status FROM service_operations so JOIN application_records ar ON ar.service_operation_id = so.id WHERE ar.id = ?")) {
            ps.setString(1, aadhaarAppId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private String queryParentRequestStatus() throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT overall_status FROM service_requests WHERE id = ?")) {
            ps.setString(1, reqId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private int countRows(String table, String col, String val) throws Exception {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT count(*) FROM " + table + " WHERE " + col + " = ?")) {
            ps.setString(1, val);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private void exec(Connection conn, String sql, Object... args) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
