package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.ApplicationRecordDto;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 7.7 regression tests for F-76-01 (legacy DomainApiController operator read scoping)
 * and F-76-02 (POST /api/applications/{id}/status routed through OperatorTransactionalService).
 */
class Phase77DomainAuthAndStatusRegressionTests {

    private SamanvayDatabaseService db;
    private DomainApiController controller;
    private String sfx;

    private String adm, citA, citB, oprAadhaar, oprPan, oprNoView;
    private String reqA, opAadhaar, opPan, appAadhaar, appPan, docA;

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

        DomainDataRepository repo = new DomainDataRepository(db, mapper);
        DomainLifecycleService lifecycle = new DomainLifecycleService(repo);
        OperatorAssignmentRepository assignRepo = new OperatorAssignmentRepository(db, repo);
        OperatorTransactionalService txService = new OperatorTransactionalService(db, mapper);
        controller = new DomainApiController(repo, lifecycle, assignRepo, txService, db);

        sfx = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        adm = "ADM-P77-" + sfx;
        citA = "CIT-P77A-" + sfx;
        citB = "CIT-P77B-" + sfx;
        oprAadhaar = "OPR-P77A-" + sfx;
        oprPan = "OPR-P77P-" + sfx;
        oprNoView = "OPR-P77N-" + sfx;
        reqA = "SR-P77-" + sfx;
        opAadhaar = "OP-P77A-" + sfx;
        opPan = "OP-P77P-" + sfx;
        appAadhaar = "APP-P77A-" + sfx;
        appPan = "APP-P77P-" + sfx;
        docA = "DOC-P77-" + sfx;

        try (Connection conn = db.openConnection()) {
            seedUser(conn, adm, adm.toLowerCase() + "@t.local", "ADMIN");
            seedUser(conn, citA, citA.toLowerCase() + "@t.local", "CITIZEN");
            seedUser(conn, citB, citB.toLowerCase() + "@t.local", "CITIZEN");
            seedUser(conn, oprAadhaar, oprAadhaar.toLowerCase() + "@t.local", "OPERATOR");
            seedUser(conn, oprPan, oprPan.toLowerCase() + "@t.local", "OPERATOR");
            seedUser(conn, oprNoView, oprNoView.toLowerCase() + "@t.local", "OPERATOR");

            exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, 'AADHAAR', 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS,UPDATE_STATUS', TRUE, ?)",
                    "ASG-P77A-" + sfx, oprAadhaar, adm);
            exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, 'PAN', 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS', TRUE, ?)",
                    "ASG-P77P-" + sfx, oprPan, adm);
            exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, 'AADHAAR', 'VERIFY_DOCUMENTS', TRUE, ?)",
                    "ASG-P77N-" + sfx, oprNoView, adm);

            exec(conn, "INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status) VALUES (?, ?, ?, 'T77', 'Auth regression', 'WEB', 'CREATED')",
                    reqA, "SRREF-" + sfx, citA);
            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'AADHAAR', 'ADDRESS_UPDATE', 'CREATED')",
                    opAadhaar, "OPAREF-" + sfx, reqA);
            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'PAN', 'ADDRESS_UPDATE', 'CREATED')",
                    opPan, "OPPREF-" + sfx, reqA);
            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status) VALUES (?, ?, ?, 'AADHAAR', 'SUBMITTED')",
                    appAadhaar, "APAREF-" + sfx, opAadhaar);
            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status) VALUES (?, ?, ?, 'PAN', 'DRAFT')",
                    appPan, "APPREF-" + sfx, opPan);
            exec(conn, "INSERT INTO document_metadata (id, document_reference, citizen_id, document_type, original_filename, content_type, file_size, storage_provider, storage_key, upload_status, verification_status) VALUES (?, ?, ?, 'ADDRESS_PROOF', 'a.pdf', 'application/pdf', 100, 'LOCAL_PRIVATE', ?, 'UPLOADED', 'UNVERIFIED')",
                    docA, "DVREF-" + sfx, citA, "vault/" + citA + "/fake");
        }
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void asUser(String id, String role) {
        AuthPrincipal p = new AuthPrincipal(id, id.toLowerCase() + "@t.local", role, Set.of(role), "jti-" + id,
                "samanvay-ai", Instant.now().plus(Duration.ofMinutes(15)).getEpochSecond());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(p, null, List.of()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void testF7601LegacyOperatorReadScoping() {
        // 1. PAN-only operator gets 403 on AADHAAR app, request, legacy doc metadata, and history
        asUser(oprPan, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplication(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplicationHistory(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getRequest(reqA).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getDocument(docA).getStatusCode());

        // 2. Operator without VIEW_APPLICATIONS gets 403 on AADHAAR app detail
        asUser(oprNoView, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplication(appAadhaar).getStatusCode());

        // 3. GET /api/applications for AADHAAR-only operator returns AADHAAR apps and NO PAN apps
        asUser(oprAadhaar, "OPERATOR");
        ResponseEntity<?> listRes = controller.listApplications();
        assertEquals(HttpStatus.OK, listRes.getStatusCode());
        List<ApplicationRecordDto> apps = (List<ApplicationRecordDto>) listRes.getBody();
        assertNotNull(apps);
        assertTrue(apps.stream().anyMatch(a -> a.id().equals(appAadhaar)));
        assertTrue(apps.stream().noneMatch(a -> a.id().equals(appPan)));

        // 4. Cross-citizen B gets 403 on request, app, history, and doc; Cit A & ADMIN succeed
        asUser(citB, "CITIZEN");
        assertEquals(HttpStatus.FORBIDDEN, controller.getRequest(reqA).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplication(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplicationHistory(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.getDocument(docA).getStatusCode());

        // listRequests() filtering: Cit B does NOT see Cit A's request; Cit A sees it
        ResponseEntity<?> citBReqs = controller.listRequests();
        assertEquals(HttpStatus.OK, citBReqs.getStatusCode());
        List<?> citBReqList = (List<?>) ((Map<?, ?>) citBReqs.getBody()).get("requests");
        assertTrue(citBReqList.stream().noneMatch(r -> reqA.equals(((ai.samanvay.common.domain.DomainDtos.ServiceRequestDto) r).id())));

        asUser(citA, "CITIZEN");
        assertEquals(HttpStatus.OK, controller.getRequest(reqA).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getApplication(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getApplicationHistory(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getDocument(docA).getStatusCode());
        ResponseEntity<?> citAReqs = controller.listRequests();
        assertEquals(HttpStatus.OK, citAReqs.getStatusCode());
        List<?> citAReqList = (List<?>) ((Map<?, ?>) citAReqs.getBody()).get("requests");
        assertTrue(citAReqList.stream().anyMatch(r -> reqA.equals(((ai.samanvay.common.domain.DomainDtos.ServiceRequestDto) r).id())));

        asUser(adm, "ADMIN");
        assertEquals(HttpStatus.OK, controller.getRequest(reqA).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getApplication(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getApplicationHistory(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.OK, controller.getDocument(docA).getStatusCode());
    }

    @Test
    void testF7602LegacyStatusTransitionRoutesThroughTxService() throws Exception {
        // Capture baseline DB state for appAadhaar before rejected mutations
        AppDbSnapshot beforeUnassigned = snapshotApp(appAadhaar);

        // 1. Unassigned operator (PAN-only) gets 403 on AADHAAR status change; DB unchanged
        asUser(oprPan, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "UNDER_VERIFICATION")).getStatusCode());
        assertSnapshotUnchanged(beforeUnassigned, snapshotApp(appAadhaar), "unassigned operator 403");

        // 2. Assigned AADHAAR operator missing APPROVE_APPLICATION gets 403 on APPROVED; DB unchanged
        AppDbSnapshot beforeMissingPerm = snapshotApp(appAadhaar);
        asUser(oprAadhaar, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "APPROVED")).getStatusCode());
        assertSnapshotUnchanged(beforeMissingPerm, snapshotApp(appAadhaar), "missing APPROVE_APPLICATION 403");

        // 3. Authorized assigned operator transitions SUBMITTED -> UNDER_VERIFICATION (claims app)
        assertEquals(HttpStatus.OK,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "UNDER_VERIFICATION", "remarks", "Started")).getStatusCode());
        AppDbSnapshot afterClaim = snapshotApp(appAadhaar);
        assertEquals("UNDER_VERIFICATION", afterClaim.status());
        assertEquals(oprAadhaar, afterClaim.assignedOperatorId());
        assertTrue(afterClaim.historyCount() > beforeMissingPerm.historyCount());

        // 4. Verify non-owning operator (even with assignment) gets 409 ALREADY_CLAIMED; lifecycle DB unchanged
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET permissions = 'VIEW_APPLICATIONS,VERIFY_DOCUMENTS,UPDATE_STATUS' WHERE operator_id = ?", oprNoView);
        }
        AppDbSnapshot beforeClaimConflict = snapshotApp(appAadhaar);
        asUser(oprNoView, "OPERATOR");
        assertEquals(HttpStatus.CONFLICT,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "UNDER_VERIFICATION")).getStatusCode());
        assertLifecycleUnchangedAllowSecurityAudit(beforeClaimConflict, snapshotApp(appAadhaar), "claim conflict 409");

        // 5. Revoked operator assignment gets 403 on read & status mutation; DB unchanged
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET active = FALSE WHERE operator_id = ?", oprAadhaar);
        }
        AppDbSnapshot beforeRevoked = snapshotApp(appAadhaar);
        asUser(oprAadhaar, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN, controller.getApplication(appAadhaar).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "UNDER_VERIFICATION")).getStatusCode());
        assertSnapshotUnchanged(beforeRevoked, snapshotApp(appAadhaar), "revoked assignment 403");

        // 6. Disabled operator gets 403 on status mutation; DB unchanged
        try (Connection conn = db.openConnection()) {
            exec(conn, "UPDATE operator_service_assignments SET active = TRUE WHERE operator_id = ?", oprAadhaar);
            exec(conn, "UPDATE user_accounts SET account_status = 'DISABLED' WHERE citizen_id = ?", oprAadhaar);
        }
        AppDbSnapshot beforeDisabled = snapshotApp(appAadhaar);
        asUser(oprAadhaar, "OPERATOR");
        assertEquals(HttpStatus.FORBIDDEN,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "UNDER_VERIFICATION")).getStatusCode());
        assertSnapshotUnchanged(beforeDisabled, snapshotApp(appAadhaar), "disabled operator 403");

        // 7. ADMIN cannot silently bypass another operator's claim (409); lifecycle DB unchanged
        AppDbSnapshot beforeAdminBypass = snapshotApp(appAadhaar);
        asUser(adm, "ADMIN");
        assertEquals(HttpStatus.CONFLICT,
                controller.updateApplicationStatus(appAadhaar, Map.of("status", "APPROVED", "externalPortalReference", "EXT-1")).getStatusCode());
        assertLifecycleUnchangedAllowSecurityAudit(beforeAdminBypass, snapshotApp(appAadhaar), "admin silent bypass 409");

        // 8. ADMIN can transition unclaimed PAN DRAFT -> READY_FOR_SUBMISSION (200)
        asUser(adm, "ADMIN");
        assertEquals(HttpStatus.OK,
                controller.updateApplicationStatus(appPan, Map.of("status", "READY_FOR_SUBMISSION", "remarks", "Admin prepared")).getStatusCode());
        assertEquals("READY_FOR_SUBMISSION", snapshotApp(appPan).status());

        // 9. Citizen cannot approve own application (403); DB unchanged; can cancel own READY_FOR_SUBMISSION (200)
        AppDbSnapshot beforeCitizenApprove = snapshotApp(appPan);
        asUser(citA, "CITIZEN");
        assertEquals(HttpStatus.FORBIDDEN,
                controller.updateApplicationStatus(appPan, Map.of("status", "APPROVED")).getStatusCode());
        assertSnapshotUnchanged(beforeCitizenApprove, snapshotApp(appPan), "citizen self-approve 403");
        assertEquals(HttpStatus.OK,
                controller.updateApplicationStatus(appPan, Map.of("status", "CANCELLED")).getStatusCode());
        assertEquals("CANCELLED", snapshotApp(appPan).status());
    }

    private record AppDbSnapshot(
            String status,
            String assignedOperatorId,
            int historyCount,
            int eventCount,
            int notificationCount,
            int auditCount
    ) {}

    private AppDbSnapshot snapshotApp(String appId) throws SQLException {
        try (Connection conn = db.openConnection()) {
            String status = null;
            String owner = null;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT application_status, assigned_operator_id FROM application_records WHERE id = ?")) {
                ps.setString(1, appId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        status = rs.getString("application_status");
                        owner = rs.getString("assigned_operator_id");
                    }
                }
            }
            int history = queryCount(conn, "SELECT COUNT(*) FROM application_status_history WHERE application_id = ?", appId);
            int events = queryCount(conn, "SELECT COUNT(*) FROM application_execution_events WHERE application_id = ?", appId);
            int notifs = queryCount(conn, "SELECT COUNT(*) FROM notifications WHERE application_id = ?", appId);
            int audits = queryCount(conn, "SELECT COUNT(*) FROM audit_logs WHERE resource_id = ?", appId);
            return new AppDbSnapshot(status, owner, history, events, notifs, audits);
        }
    }

    private void assertSnapshotUnchanged(AppDbSnapshot before, AppDbSnapshot after, String label) {
        assertEquals(before.status(), after.status(), label + ": application_status changed");
        assertEquals(before.assignedOperatorId(), after.assignedOperatorId(), label + ": assigned_operator_id changed");
        assertEquals(before.historyCount(), after.historyCount(), label + ": history count changed");
        assertEquals(before.eventCount(), after.eventCount(), label + ": execution events count changed");
        assertEquals(before.notificationCount(), after.notificationCount(), label + ": notifications count changed");
        assertEquals(before.auditCount(), after.auditCount(), label + ": audit_logs count changed");
    }

    private void assertLifecycleUnchangedAllowSecurityAudit(AppDbSnapshot before, AppDbSnapshot after, String label) {
        assertEquals(before.status(), after.status(), label + ": application_status changed");
        assertEquals(before.assignedOperatorId(), after.assignedOperatorId(), label + ": assigned_operator_id changed");
        assertEquals(before.historyCount(), after.historyCount(), label + ": history count changed");
        assertEquals(before.eventCount(), after.eventCount(), label + ": execution events count changed");
        assertEquals(before.notificationCount(), after.notificationCount(), label + ": notifications count changed");
        assertTrue(after.auditCount() >= before.auditCount(), label + ": audit_logs must not shrink");
    }

    private int queryCount(Connection conn, String sql, String param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private void seedUser(Connection conn, String id, String email, String role) throws SQLException {
        exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', 'ACTIVE', 'BCRYPT')",
                id, email, "Synthetic " + role);
        exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
    }

    private void exec(Connection conn, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
