package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.SlaDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtService;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.domain.SlaAnalyticsService.ApplicationSnapshot;
import ai.samanvay.orchestrator.domain.SlaAnalyticsService.EvaluatedSla;
import ai.samanvay.orchestrator.domain.SlaAnalyticsService.HistoryPoint;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;

import java.sql.*;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Phase 7.4 — Deterministic SLA calculation unit tests (fixed Clock, zero sleeps)
 * plus real PostgreSQL integration tests for SLA policies, analytics, eligible operators,
 * and admin reassignment history.
 */
class Phase74ReassignmentAndSlaTests {

    private static final Instant T0 = Instant.parse("2026-12-01T00:00:00Z");
    private static final SlaPolicyDto POLICY_72H = new SlaPolicyDto(
            "SLA-AADHAAR-TOTAL", "AADHAAR", "PLATFORM_TOTAL", 72, 80, true, true, "SYSTEM", T0.toString());

    // ==================== PURE DETERMINISTIC SLA UNIT TESTS ====================

    @Test
    void testSlaStatesWithFixedClock() {
        SlaAnalyticsService engine = new SlaAnalyticsService(null, new ObjectMapper(), Clock.fixed(T0.plus(Duration.ofHours(10)), ZoneOffset.UTC));

        // 1. DRAFT excluded — never classified as SUBMITTED
        var draft = new ApplicationSnapshot("A1", "REF-1", "AADHAAR", "DRAFT", null, null, null, null, List.of());
        assertEquals("EXCLUDED_DRAFT", engine.evaluateApplication(draft, POLICY_72H, T0.plus(Duration.ofHours(200))).slaState());

        // 2. Missing authoritative submission timestamp
        var missingTs = new ApplicationSnapshot("A2", "REF-2", "AADHAAR", "SUBMITTED", null, null, null, null, List.of());
        assertEquals("MISSING_TIMESTAMP", engine.evaluateApplication(missingTs, POLICY_72H, T0.plus(Duration.ofHours(10))).slaState());

        // 3. Within SLA (20h / 72h)
        var within = new ApplicationSnapshot("A3", "REF-3", "AADHAAR", "UNDER_VERIFICATION", "OPR-1", "Op", T0, null,
                List.of(new HistoryPoint("SUBMITTED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(2)), "OPERATOR")));
        EvaluatedSla evWithin = engine.evaluateApplication(within, POLICY_72H, T0.plus(Duration.ofHours(20)));
        assertEquals("WITHIN_SLA", evWithin.slaState());
        assertEquals(20.0, evWithin.effectiveElapsedHours());
        assertEquals(2.0, evWithin.firstActionHours());

        // 4. Approaching deadline / AT_RISK (60h >= 80% of 72h = 57.6h)
        EvaluatedSla evRisk = engine.evaluateApplication(within, POLICY_72H, T0.plus(Duration.ofHours(60)));
        assertEquals("AT_RISK", evRisk.slaState());

        // 5. Overdue (75h > 72h)
        EvaluatedSla evOverdue = engine.evaluateApplication(within, POLICY_72H, T0.plus(Duration.ofHours(75)));
        assertEquals("OVERDUE", evOverdue.slaState());

        // 6. Completed within SLA vs completed outside SLA
        var compOk = new ApplicationSnapshot("A4", "REF-4", "AADHAAR", "APPROVED", "OPR-1", "Op", T0, T0.plus(Duration.ofHours(40)), List.of());
        assertEquals("COMPLETED_WITHIN_SLA", engine.evaluateApplication(compOk, POLICY_72H, T0.plus(Duration.ofHours(200))).slaState());

        var compLate = new ApplicationSnapshot("A5", "REF-5", "AADHAAR", "REJECTED", "OPR-1", "Op", T0, T0.plus(Duration.ofHours(80)), List.of());
        assertEquals("COMPLETED_OVERDUE", engine.evaluateApplication(compLate, POLICY_72H, T0.plus(Duration.ofHours(200))).slaState());
    }

    @Test
    void testAdditionalInfoPauseAndCitizenResume() {
        SlaAnalyticsService engine = new SlaAnalyticsService(null, new ObjectMapper(), Clock.fixed(T0.plus(Duration.ofHours(90)), ZoneOffset.UTC));

        // Total wall time = 90h, paused in ADDITIONAL_INFO_REQUIRED from T+10h to T+50h (40h pause)
        // Effective elapsed = 50h <= 72h -> WITHIN_SLA!
        List<HistoryPoint> history = List.of(
                new HistoryPoint("READY_FOR_SUBMISSION", "SUBMITTED", T0, "OPERATOR"),
                new HistoryPoint("SUBMITTED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(2)), "OPERATOR"),
                new HistoryPoint("UNDER_VERIFICATION", "ADDITIONAL_INFO_REQUIRED", T0.plus(Duration.ofHours(10)), "OPERATOR"),
                new HistoryPoint("ADDITIONAL_INFO_REQUIRED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(50)), "CITIZEN")
        );
        var app = new ApplicationSnapshot("A6", "REF-6", "AADHAAR", "UNDER_VERIFICATION", "OPR-1", "Op", T0, null, history);

        EvaluatedSla pausedEval = engine.evaluateApplication(app, POLICY_72H, T0.plus(Duration.ofHours(90)));
        assertEquals("WITHIN_SLA", pausedEval.slaState());
        assertEquals(40.0, pausedEval.pausedHours());
        assertEquals(50.0, pausedEval.effectiveElapsedHours());

        // With pause disabled -> 90h > 72h -> OVERDUE!
        SlaPolicyDto noPausePolicy = new SlaPolicyDto("P2", "AADHAAR", "PLATFORM_TOTAL", 72, 80, false, true, "SYSTEM", T0.toString());
        EvaluatedSla noPauseEval = engine.evaluateApplication(app, noPausePolicy, T0.plus(Duration.ofHours(90)));
        assertEquals("OVERDUE", noPauseEval.slaState());
        assertEquals(0.0, noPauseEval.pausedHours());
        assertEquals(90.0, noPauseEval.effectiveElapsedHours());
    }

    // ==================== REAL POSTGRESQL INTEGRATION TESTS ====================

    @Test
    void testPostgresPoliciesEligibleOperatorsReassignmentHistoryAndAnalytics() throws Exception {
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
        SamanvayDatabaseService db = new SamanvayDatabaseService(url, user, pass, "", "", "", "", "", jwt, mapper);
        db.init();

        SlaAnalyticsService sla = new SlaAnalyticsService(db, mapper, Clock.systemUTC());
        OperatorTransactionalService tx = new OperatorTransactionalService(db, mapper);

        // 1. Default seeded policies exist
        List<SlaPolicyDto> policies = sla.listPolicies();
        assertTrue(policies.size() >= 9, "Expected at least 9 seeded SLA policies from V7__sla_policies.sql");

        String sfx = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String adm = "ADM-P74-" + sfx;
        String cit = "CIT-P74-" + sfx;
        String oprA = "OPR-P74A-" + sfx;
        String oprB = "OPR-P74B-" + sfx;
        String oprNoPerm = "OPR-P74N-" + sfx;
        String reqId = "SR-P74-" + sfx;
        String opId = "OP-P74-" + sfx;
        String appId = "APP-P74-" + sfx;

        try (Connection conn = db.openConnection()) {
            seedUser(conn, adm, adm.toLowerCase() + "@t.local", "ADMIN", "ACTIVE");
            seedUser(conn, cit, cit.toLowerCase() + "@t.local", "CITIZEN", "ACTIVE");
            seedUser(conn, oprA, oprA.toLowerCase() + "@t.local", "OPERATOR", "ACTIVE");
            seedUser(conn, oprB, oprB.toLowerCase() + "@t.local", "OPERATOR", "ACTIVE");
            seedUser(conn, oprNoPerm, oprNoPerm.toLowerCase() + "@t.local", "OPERATOR", "ACTIVE");

            seedAssignment(conn, "ASG-P74A-" + sfx, oprA, "PAN", "VIEW_APPLICATIONS,VERIFY_DOCUMENTS", adm);
            seedAssignment(conn, "ASG-P74B-" + sfx, oprB, "PAN", "VIEW_APPLICATIONS,VERIFY_DOCUMENTS", adm);
            seedAssignment(conn, "ASG-P74N-" + sfx, oprNoPerm, "PAN", "VERIFY_DOCUMENTS", adm);

            exec(conn, "INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status) VALUES (?, ?, ?, 'TEST_P74', 'SLA test', 'WEB', 'CREATED')",
                    reqId, "SREF-P74-" + sfx, cit);
            exec(conn, "INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status) VALUES (?, ?, ?, 'PAN', 'ADDRESS_UPDATE', 'CREATED')",
                    opId, "OREF-P74-" + sfx, reqId);
            exec(conn, "INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status, assigned_operator_id) VALUES (?, ?, ?, 'PAN', 'DRAFT', ?)",
                    appId, "AREF-P74-" + sfx, opId, oprA);
        }

        // 2. Eligible operators includes oprA & oprB, excludes oprNoPerm (missing VIEW_APPLICATIONS)
        List<EligibleOperatorDto> eligible = sla.listEligibleOperators(appId);
        Set<String> eligibleIds = new HashSet<>();
        eligible.forEach(e -> eligibleIds.add(e.operatorId()));
        assertTrue(eligibleIds.contains(oprA));
        assertTrue(eligibleIds.contains(oprB));
        assertFalse(eligibleIds.contains(oprNoPerm), "Operator missing VIEW_APPLICATIONS must not be eligible");

        // 3. Reassignment via existing OperatorTransactionalService.executeAdminReassign() + history check
        AuthPrincipal admPrincipal = new AuthPrincipal(adm, adm.toLowerCase() + "@t.local", "Admin", Set.of("ADMIN"), "sid", "samanvay-ai", 9999999999L);
        tx.executeAdminReassign(appId, admPrincipal, oprB, "Workload balancing for Phase 7.4 QA");

        List<ReassignmentHistoryDto> hist = sla.getReassignmentHistory(appId);
        assertEquals(1, hist.size());
        assertEquals(oprA, hist.get(0).previousOperatorId());
        assertEquals(oprB, hist.get(0).newOperatorId());
        assertEquals(adm, hist.get(0).changedByAdminId());

        // 4. Policy update & analytics filtering
        SlaPolicyDto updated = sla.upsertPolicy(new UpdateSlaPolicyRequest("PAN", "PLATFORM_TOTAL", 96, 80, true, true), admPrincipal);
        assertEquals(96, updated.targetHours());

        // 5. Transactional policy rollback when audit fails
        sla.setPolicyFailureHook(SlaAnalyticsService.SlaFailureStage.AFTER_POLICY_AUDIT);
        assertThrows(IllegalStateException.class, () ->
                sla.upsertPolicy(new UpdateSlaPolicyRequest("PAN", "PLATFORM_TOTAL", 12, 80, true, true), admPrincipal));
        sla.setPolicyFailureHook(SlaAnalyticsService.SlaFailureStage.NONE);
        int persistedHours = sla.listPolicies().stream()
                .filter(p -> "PAN".equals(p.serviceCode()) && "PLATFORM_TOTAL".equals(p.stage()))
                .findFirst().orElseThrow().targetHours();
        assertEquals(96, persistedHours, "Failed audit insert must roll back SLA policy update!");

        // 6. Strict date & serviceCode validation
        assertThrows(SlaAnalyticsService.BadRequestException.class, () -> sla.computeAnalytics("PAN", "not-a-date", null, 0, 10));
        assertThrows(SlaAnalyticsService.BadRequestException.class, () -> sla.computeAnalytics("PAN", "2026-12-10", "2026-12-01", 0, 10));
        assertThrows(SlaAnalyticsService.BadRequestException.class, () -> sla.computeAnalytics("PAN", "2024-01-01", "2026-12-01", 0, 10));
        assertThrows(SlaAnalyticsService.BadRequestException.class, () -> sla.computeAnalytics("INVALID_SVC", null, null, 0, 10));

        // 7. Reassignment negative authorization checks
        AuthPrincipal citPrincipal = new AuthPrincipal(cit, cit.toLowerCase() + "@t.local", "Citizen", Set.of("CITIZEN"), "sid2", "samanvay-ai", 9999999999L);
        assertThrows(OperatorTransactionalService.ForbiddenException.class,
                () -> tx.executeAdminReassign(appId, citPrincipal, oprB, "Unauthorized non-admin"));
        assertThrows(OperatorTransactionalService.NotFoundException.class,
                () -> tx.executeAdminReassign("APP-NONEXISTENT-999", admPrincipal, oprB, "Missing app"));
        assertThrows(OperatorTransactionalService.BadRequestException.class,
                () -> tx.executeAdminReassign(appId, admPrincipal, cit, "Target is citizen not operator"));
        assertThrows(OperatorTransactionalService.ForbiddenException.class,
                () -> tx.executeAdminReassign(appId, admPrincipal, oprNoPerm, "Missing VIEW_APPLICATIONS"));

        // 8. Scoped analytics date filter query & stageBreakdown & pagination total stability
        SlaAnalyticsResponse analytics = sla.computeAnalytics("PAN", "2026-01-01", "2026-12-31", 0, 1);
        assertTrue(analytics.success());
        assertTrue(analytics.totalApplications() >= 1);
        assertTrue(analytics.excludedDraftCount() >= 1);
        assertNotNull(analytics.stageBreakdown());
        assertEquals(3, analytics.stageBreakdown().size(), "Expected SUBMITTED, UNDER_VERIFICATION, ADDITIONAL_INFO_REQUIRED stage breakdowns");
        SlaAnalyticsResponse page2 = sla.computeAnalytics("PAN", "2026-01-01", "2026-12-31", 0, 20);
        assertEquals(analytics.totalApplications(), page2.totalApplications(), "Aggregate totals must remain independent of page size");
        assertEquals(analytics.totalOverdue(), page2.totalOverdue());
        assertEquals(analytics.totalAtRisk(), page2.totalAtRisk());
    }

    @Test
    void testOperatorWorkloadSortingOrder() {
        List<OperatorWorkloadDto> list = new ArrayList<>(List.of(
                new OperatorWorkloadDto("OPR-C", "Charlie", 5, 1, 2),
                new OperatorWorkloadDto("OPR-A", "Alice", 3, 2, 1),
                new OperatorWorkloadDto("OPR-B", "Bob", 7, 2, 0),
                new OperatorWorkloadDto("OPR-D", "Dave", 5, 1, 3),
                new OperatorWorkloadDto("OPR-E", "Aaron", 5, 1, 0)
        ));
        SlaAnalyticsService.sortOperatorWorkload(list);
        assertEquals(List.of("OPR-B", "OPR-A", "OPR-E", "OPR-C", "OPR-D"),
                list.stream().map(OperatorWorkloadDto::operatorId).toList());
    }

    @Test
    void testMissingHistoryNeverProducesWithinSla() {
        SlaAnalyticsService engine = new SlaAnalyticsService(null, new ObjectMapper(), Clock.fixed(T0.plus(Duration.ofHours(20)), ZoneOffset.UTC));
        SlaPolicyDto subPolicy = new SlaPolicyDto("P-SUB", "AADHAAR", "SUBMITTED", 24, 80, true, true, "SYSTEM", T0.toString());
        SlaPolicyDto uvPolicy = new SlaPolicyDto("P-UV", "AADHAAR", "UNDER_VERIFICATION", 48, 80, true, true, "SYSTEM", T0.toString());

        // 1. Application in UNDER_VERIFICATION with submittedAt set, but ZERO history rows!
        // Must NEVER return 0.0 / WITHIN_SLA for SUBMITTED or UNDER_VERIFICATION!
        var inconsistent = new ApplicationSnapshot("A8", "REF-8", "AADHAAR", "UNDER_VERIFICATION", "OPR-1", "Op", T0, null, List.of());
        assertNull(engine.calculateStageHoursOrNull(inconsistent, "SUBMITTED", T0.plus(Duration.ofHours(20))));
        assertNull(engine.calculateStageHoursOrNull(inconsistent, "UNDER_VERIFICATION", T0.plus(Duration.ofHours(20))));
        assertEquals("MISSING_TIMESTAMP", engine.evaluateApplication(inconsistent, subPolicy, T0.plus(Duration.ofHours(20))).slaState());
        assertEquals("MISSING_TIMESTAMP", engine.evaluateApplication(inconsistent, uvPolicy, T0.plus(Duration.ofHours(20))).slaState());

        // 2. Application still in SUBMITTED with submittedAt set (no history row yet) -> valid fallback elapsed time (20h)
        var stillSubmitted = new ApplicationSnapshot("A9", "REF-9", "AADHAAR", "SUBMITTED", null, null, T0, null, List.of());
        assertEquals(20.0, engine.calculateStageHoursOrNull(stillSubmitted, "SUBMITTED", T0.plus(Duration.ofHours(20))));
        assertEquals("AT_RISK", engine.evaluateApplication(stillSubmitted, subPolicy, T0.plus(Duration.ofHours(20))).slaState());
    }

    @Test
    void testStageSpecificRepeatedTransitionsAndInactivePolicy() {
        SlaAnalyticsService engine = new SlaAnalyticsService(null, new ObjectMapper(), Clock.fixed(T0.plus(Duration.ofHours(60)), ZoneOffset.UTC));

        // Repeated UNDER_VERIFICATION & two separate ADDITIONAL_INFO_REQUIRED pauses
        List<HistoryPoint> history = List.of(
                new HistoryPoint("READY_FOR_SUBMISSION", "SUBMITTED", T0, "OPERATOR"),                      // SUBMITTED: 0..4 (4h)
                new HistoryPoint("SUBMITTED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(4)), "OPERATOR"), // UV1: 4..10 (6h)
                new HistoryPoint("UNDER_VERIFICATION", "ADDITIONAL_INFO_REQUIRED", T0.plus(Duration.ofHours(10)), "OPERATOR"), // INFO1: 10..20 (10h)
                new HistoryPoint("ADDITIONAL_INFO_REQUIRED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(20)), "CITIZEN"),  // UV2: 20..30 (10h)
                new HistoryPoint("UNDER_VERIFICATION", "ADDITIONAL_INFO_REQUIRED", T0.plus(Duration.ofHours(30)), "OPERATOR"), // INFO2: 30..45 (15h)
                new HistoryPoint("ADDITIONAL_INFO_REQUIRED", "UNDER_VERIFICATION", T0.plus(Duration.ofHours(45)), "CITIZEN")   // UV3: 45..60 (15h)
        );
        var app = new ApplicationSnapshot("A7", "REF-7", "AADHAAR", "UNDER_VERIFICATION", "OPR-1", "Op", T0, null, history);

        assertEquals(4.0, engine.calculateStageHours(app, "SUBMITTED", T0.plus(Duration.ofHours(60))));
        assertEquals(31.0, engine.calculateStageHours(app, "UNDER_VERIFICATION", T0.plus(Duration.ofHours(60))));
        assertEquals(25.0, engine.calculateStageHours(app, "ADDITIONAL_INFO_REQUIRED", T0.plus(Duration.ofHours(60))));

        // Stage policy evaluation for UNDER_VERIFICATION (31h / 48h -> WITHIN_SLA)
        SlaPolicyDto uvPolicy = new SlaPolicyDto("P-UV", "AADHAAR", "UNDER_VERIFICATION", 48, 80, true, true, "SYSTEM", T0.toString());
        assertEquals("WITHIN_SLA", engine.evaluateApplication(app, uvPolicy, T0.plus(Duration.ofHours(60))).slaState());

        // Inactive policy returns POLICY_INACTIVE
        SlaPolicyDto inactive = new SlaPolicyDto("P-OFF", "AADHAAR", "UNDER_VERIFICATION", 10, 80, true, false, "SYSTEM", T0.toString());
        assertEquals("POLICY_INACTIVE", engine.evaluateApplication(app, inactive, T0.plus(Duration.ofHours(60))).slaState());

        // Multiple pauses excluded from PLATFORM_TOTAL: 60h gross - 25h paused = 35h effective
        EvaluatedSla totalEval = engine.evaluateApplication(app, POLICY_72H, T0.plus(Duration.ofHours(60)));
        assertEquals(25.0, totalEval.pausedHours());
        assertEquals(35.0, totalEval.effectiveElapsedHours());
        assertEquals("WITHIN_SLA", totalEval.slaState());
    }

    private void seedUser(Connection conn, String id, String email, String role, String status) throws SQLException {
        exec(conn, "INSERT INTO user_accounts (citizen_id, email, name, password_hash, salt, account_status, password_algo) VALUES (?, ?, ?, 'x', '', ?, 'BCRYPT')",
                id, email, "Synthetic " + role, status);
        exec(conn, "INSERT INTO user_roles (user_id, role_id) SELECT ?, id FROM roles WHERE name = ?", id, role);
    }

    private void seedAssignment(Connection conn, String id, String opr, String svc, String perms, String by) throws SQLException {
        exec(conn, "INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by) VALUES (?, ?, ?, ?, TRUE, ?)",
                id, opr, svc, perms, by);
    }

    private void exec(Connection conn, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }
}
