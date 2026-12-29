package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.SlaDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.time.*;
import java.util.*;

/**
 * Phase 7.4 — Configurable Operational SLA Policy Engine & Analytics Service.
 *
 * Uses authoritative lifecycle timestamps from application_records & application_status_history.
 * Never classifies DRAFT / READY_FOR_SUBMISSION as SUBMITTED, and never uses created_at as a
 * fake government submission timestamp. Supports injectable Clock for deterministic tests.
 */
@Service
public class SlaAnalyticsService {

    public static final Set<String> VALID_SERVICES = Set.of("AADHAAR", "PAN", "VOTER_ID");
    public static final Set<String> VALID_STAGES = Set.of("SUBMITTED", "UNDER_VERIFICATION", "ADDITIONAL_INFO_REQUIRED", "PLATFORM_TOTAL");

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String msg) { super(msg); }
    }
    public static class BadRequestException extends RuntimeException {
        public BadRequestException(String msg) { super(msg); }
    }

    public record HistoryPoint(String previousStatus, String newStatus, Instant changedAt, String changeSource) {}

    public record ApplicationSnapshot(
            String id,
            String applicationReference,
            String serviceCode,
            String status,
            String assignedOperatorId,
            String assignedOperatorName,
            Instant submittedAt,
            Instant decisionAt,
            List<HistoryPoint> history
    ) {}

    public record EvaluatedSla(
            String slaState, // EXCLUDED_DRAFT, MISSING_TIMESTAMP, WITHIN_SLA, AT_RISK, OVERDUE, COMPLETED_WITHIN_SLA, COMPLETED_OVERDUE
            double effectiveElapsedHours,
            double pausedHours,
            int targetHours,
            Instant startedAt,
            Double firstActionHours,
            Double verificationHours,
            Double platformTotalHours
    ) {}

    public enum SlaFailureStage {
        NONE,
        AFTER_POLICY_UPSERT,
        AFTER_POLICY_AUDIT
    }

    private final SamanvayDatabaseService db;
    private final ObjectMapper mapper;
    private final Clock clock;
    private volatile SlaFailureStage policyFailureHook = SlaFailureStage.NONE;

    @Autowired
    public SlaAnalyticsService(SamanvayDatabaseService db, ObjectMapper mapper) {
        this(db, mapper, Clock.systemUTC());
    }

    public SlaAnalyticsService(SamanvayDatabaseService db, ObjectMapper mapper, Clock clock) {
        this.db = db;
        this.mapper = mapper;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    void setPolicyFailureHook(SlaFailureStage stage) {
        this.policyFailureHook = stage != null ? stage : SlaFailureStage.NONE;
    }

    // ==================== STAGE-SPECIFIC DURATION CALCULATIONS ====================

    /**
     * Computes exact cumulative hours spent in a specific lifecycle stage from authoritative
     * status history transitions. Naturally supports repeated transitions and multiple pauses.
     *
     * Returns {@code null} when no authoritative history event exists for the stage (never
     * returning a fabricated 0.0 that could falsely classify an application as WITHIN_SLA).
     * For SUBMITTED only, falls back to app.submittedAt ONLY while the application is still
     * in SUBMITTED status and no history row was recorded yet.
     */
    public Double calculateStageHoursOrNull(ApplicationSnapshot app, String targetStage, Instant now) {
        List<HistoryPoint> sorted = new ArrayList<>(app.history());
        sorted.sort(Comparator.comparing(HistoryPoint::changedAt));

        boolean foundStageEvent = false;
        double totalHours = 0.0;
        Instant stageStart = null;
        for (HistoryPoint hp : sorted) {
            if (targetStage.equalsIgnoreCase(hp.newStatus())) {
                foundStageEvent = true;
                if (stageStart == null) {
                    stageStart = hp.changedAt();
                }
            } else if (stageStart != null) {
                if (hp.changedAt().isAfter(stageStart)) {
                    totalHours += hoursBetween(stageStart, hp.changedAt());
                }
                stageStart = null;
            }
        }
        if (stageStart != null && now.isAfter(stageStart)) {
            totalHours += hoursBetween(stageStart, now);
        }
        if (!foundStageEvent) {
            if ("SUBMITTED".equalsIgnoreCase(targetStage)
                    && "SUBMITTED".equalsIgnoreCase(app.status())
                    && app.submittedAt() != null
                    && !now.isBefore(app.submittedAt())) {
                return round2(hoursBetween(app.submittedAt(), now));
            }
            return null;
        }
        return round2(Math.max(0.0, totalHours));
    }

    /** Backwards-compatible helper returning 0.0 if unavailable (prefer {@link #calculateStageHoursOrNull}). */
    public double calculateStageHours(ApplicationSnapshot app, String targetStage, Instant now) {
        Double v = calculateStageHoursOrNull(app, targetStage, now);
        return v != null ? v : 0.0;
    }

    /**
     * Evaluates an application against a configured policy for a specific stage or PLATFORM_TOTAL.
     * Respects active/inactive policy flag (inactive policy returns POLICY_INACTIVE).
     * Never classifies missing lifecycle timestamps as WITHIN_SLA.
     */
    public EvaluatedSla evaluateApplication(ApplicationSnapshot app, SlaPolicyDto policy, Instant now) {
        if (policy == null || !policy.active()) {
            return new EvaluatedSla("POLICY_INACTIVE", 0.0, 0.0, policy != null ? policy.targetHours() : 0, null, null, null, null);
        }
        String st = app.status() != null ? app.status().toUpperCase() : "DRAFT";
        if ("DRAFT".equals(st) || "READY_FOR_SUBMISSION".equals(st) || "CANCELLED".equals(st) || "FAILED".equals(st)) {
            return new EvaluatedSla("EXCLUDED_DRAFT", 0.0, 0.0, policy.targetHours(), null, null, null, null);
        }
        if (!"PLATFORM_TOTAL".equalsIgnoreCase(policy.stage())) {
            Double stageHours = calculateStageHoursOrNull(app, policy.stage(), now);
            if (stageHours == null) {
                return new EvaluatedSla("MISSING_TIMESTAMP", 0.0, 0.0, policy.targetHours(), null, null, null, null);
            }
            double warningAt = policy.targetHours() * (policy.warningThresholdPct() / 100.0);
            String state = stageHours > policy.targetHours() ? "OVERDUE"
                    : (stageHours >= warningAt ? "AT_RISK" : "WITHIN_SLA");
            return new EvaluatedSla(state, stageHours, 0.0, policy.targetHours(), null, null, null, null);
        }

        List<HistoryPoint> sorted = new ArrayList<>(app.history());
        sorted.sort(Comparator.comparing(HistoryPoint::changedAt));

        Instant submittedAt = app.submittedAt();
        if (submittedAt == null) {
            for (HistoryPoint hp : sorted) {
                if ("SUBMITTED".equalsIgnoreCase(hp.newStatus())) {
                    submittedAt = hp.changedAt();
                    break;
                }
            }
        }
        // Fallback only to first UNDER_VERIFICATION history event if submittedAt missing — NEVER created_at!
        if (submittedAt == null) {
            for (HistoryPoint hp : sorted) {
                if ("UNDER_VERIFICATION".equalsIgnoreCase(hp.newStatus())) {
                    submittedAt = hp.changedAt();
                    break;
                }
            }
        }
        if (submittedAt == null) {
            return new EvaluatedSla("MISSING_TIMESTAMP", 0.0, 0.0, policy.targetHours(), null, null, null, null);
        }

        // First operator action after submission
        Double firstActionHours = null;
        Instant firstVerifyStart = null;
        for (HistoryPoint hp : sorted) {
            if (hp.changedAt().isBefore(submittedAt)) continue;
            if (firstActionHours == null && ("OPERATOR".equalsIgnoreCase(hp.changeSource()) || "ADMIN".equalsIgnoreCase(hp.changeSource()))
                    && !"SUBMITTED".equalsIgnoreCase(hp.newStatus())) {
                firstActionHours = hoursBetween(submittedAt, hp.changedAt());
            }
            if (firstVerifyStart == null && "UNDER_VERIFICATION".equalsIgnoreCase(hp.newStatus())) {
                firstVerifyStart = hp.changedAt();
            }
        }

        boolean isCompleted = "APPROVED".equals(st) || "REJECTED".equals(st);
        Instant endTime = isCompleted ? resolveDecisionTime(app, sorted, now) : now;
        if (endTime.isBefore(submittedAt)) {
            endTime = submittedAt;
        }

        // Compute Additional Information pause duration strictly from status history
        double pausedHours = 0.0;
        if (policy.pauseOnAdditionalInfo()) {
            Instant pauseStart = null;
            for (HistoryPoint hp : sorted) {
                if (hp.changedAt().isBefore(submittedAt) || hp.changedAt().isAfter(endTime)) continue;
                if ("ADDITIONAL_INFO_REQUIRED".equalsIgnoreCase(hp.newStatus()) && pauseStart == null) {
                    pauseStart = hp.changedAt();
                } else if (pauseStart != null && !"ADDITIONAL_INFO_REQUIRED".equalsIgnoreCase(hp.newStatus())) {
                    pausedHours += hoursBetween(pauseStart, hp.changedAt());
                    pauseStart = null;
                }
            }
            if (pauseStart != null && endTime.isAfter(pauseStart)) {
                pausedHours += hoursBetween(pauseStart, endTime);
            }
        }

        double grossHours = hoursBetween(submittedAt, endTime);
        double effectiveHours = Math.max(0.0, grossHours - pausedHours);
        double target = policy.targetHours();
        double warningAt = target * (policy.warningThresholdPct() / 100.0);

        Double verificationHours = (firstVerifyStart != null && endTime.isAfter(firstVerifyStart))
                ? Math.max(0.0, hoursBetween(firstVerifyStart, endTime) - pausedHours)
                : null;
        Double platformTotalHours = isCompleted ? effectiveHours : null;

        String slaState;
        if (isCompleted) {
            slaState = effectiveHours <= target ? "COMPLETED_WITHIN_SLA" : "COMPLETED_OVERDUE";
        } else if (effectiveHours > target) {
            slaState = "OVERDUE";
        } else if (effectiveHours >= warningAt) {
            slaState = "AT_RISK";
        } else {
            slaState = "WITHIN_SLA";
        }

        return new EvaluatedSla(slaState, round2(effectiveHours), round2(pausedHours),
                policy.targetHours(), submittedAt,
                firstActionHours != null ? round2(firstActionHours) : null,
                verificationHours != null ? round2(verificationHours) : null,
                platformTotalHours != null ? round2(platformTotalHours) : null);
    }

    private Instant resolveDecisionTime(ApplicationSnapshot app, List<HistoryPoint> sorted, Instant fallbackNow) {
        if (app.decisionAt() != null) return app.decisionAt();
        for (int i = sorted.size() - 1; i >= 0; i--) {
            String ns = sorted.get(i).newStatus();
            if ("APPROVED".equalsIgnoreCase(ns) || "REJECTED".equalsIgnoreCase(ns)) {
                return sorted.get(i).changedAt();
            }
        }
        return fallbackNow;
    }

    private static double hoursBetween(Instant a, Instant b) {
        return Duration.between(a, b).toSeconds() / 3600.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // ==================== SLA POLICIES CRUD ====================

    public List<SlaPolicyDto> listPolicies() {
        List<SlaPolicyDto> out = new ArrayList<>();
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT id, service_code, stage, target_hours, warning_threshold_pct,
                            pause_on_additional_info, active, updated_by, updated_at
                     FROM sla_policies
                     ORDER BY service_code, stage
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(new SlaPolicyDto(
                        rs.getString("id"), rs.getString("service_code"), rs.getString("stage"),
                        rs.getInt("target_hours"), rs.getInt("warning_threshold_pct"),
                        rs.getBoolean("pause_on_additional_info"), rs.getBoolean("active"),
                        rs.getString("updated_by"), ts(rs.getTimestamp("updated_at"))));
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to load SLA policies", e);
        }
    }

    public SlaPolicyDto upsertPolicy(UpdateSlaPolicyRequest req, AuthPrincipal admin) {
        if (req == null || req.serviceCode() == null || req.stage() == null || req.targetHours() == null) {
            throw new BadRequestException("serviceCode, stage, and targetHours are required.");
        }
        String svc = req.serviceCode().trim().toUpperCase();
        String stage = req.stage().trim().toUpperCase();
        if (!VALID_SERVICES.contains(svc)) throw new BadRequestException("Invalid serviceCode: " + svc);
        if (!VALID_STAGES.contains(stage)) throw new BadRequestException("Invalid stage: " + stage);
        if (req.targetHours() <= 0 || req.targetHours() > 2160) {
            throw new BadRequestException("targetHours must be between 1 and 2160.");
        }
        int warnPct = req.warningThresholdPct() != null ? req.warningThresholdPct() : 80;
        if (warnPct < 1 || warnPct > 99) {
            throw new BadRequestException("warningThresholdPct must be between 1 and 99.");
        }
        boolean pauseInfo = req.pauseOnAdditionalInfo() != null ? req.pauseOnAdditionalInfo() : true;
        boolean active = req.active() != null ? req.active() : true;
        String id = "SLA-" + svc + "-" + stage;

        Connection conn = null;
        try {
            conn = db.openConnection();
            conn.setAutoCommit(false);
            try (PreparedStatement ps = conn.prepareStatement("""
                     INSERT INTO sla_policies (id, service_code, stage, target_hours, warning_threshold_pct, pause_on_additional_info, active, updated_by, created_at, updated_at)
                     VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), NOW())
                     ON CONFLICT (service_code, stage) DO UPDATE SET
                         target_hours = EXCLUDED.target_hours,
                         warning_threshold_pct = EXCLUDED.warning_threshold_pct,
                         pause_on_additional_info = EXCLUDED.pause_on_additional_info,
                         active = EXCLUDED.active,
                         updated_by = EXCLUDED.updated_by,
                         updated_at = NOW()
                     """)) {
                ps.setString(1, id);
                ps.setString(2, svc);
                ps.setString(3, stage);
                ps.setInt(4, req.targetHours());
                ps.setInt(5, warnPct);
                ps.setBoolean(6, pauseInfo);
                ps.setBoolean(7, active);
                ps.setString(8, admin.userId());
                ps.executeUpdate();
            }
            if (policyFailureHook == SlaFailureStage.AFTER_POLICY_UPSERT) {
                throw new IllegalStateException("Injected failure after SLA policy upsert");
            }

            try (PreparedStatement aps = conn.prepareStatement("""
                    INSERT INTO audit_logs (id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata)
                    VALUES (?, ?, 'SLA_POLICY_UPDATED', 'SLA_POLICY', ?, NOW(), 'SUCCESS', ?)
                    """)) {
                aps.setString(1, "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                aps.setString(2, admin.userId());
                aps.setString(3, id);
                aps.setString(4, mapper.writeValueAsString(Map.of(
                        "serviceCode", svc, "stage", stage, "targetHours", req.targetHours(),
                        "warningThresholdPct", warnPct, "pauseOnAdditionalInfo", pauseInfo, "active", active)));
                aps.executeUpdate();
            }
            if (policyFailureHook == SlaFailureStage.AFTER_POLICY_AUDIT) {
                throw new IllegalStateException("Injected failure after SLA policy audit insert");
            }

            conn.commit();
        } catch (RuntimeException e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw e;
        } catch (Exception e) {
            if (conn != null) try { conn.rollback(); } catch (SQLException ignored) {}
            throw new IllegalStateException("Failed to save SLA policy atomically", e);
        } finally {
            if (conn != null) try { conn.setAutoCommit(true); conn.close(); } catch (SQLException ignored) {}
        }

        return listPolicies().stream()
                .filter(p -> p.serviceCode().equals(svc) && p.stage().equals(stage))
                .findFirst().orElseThrow();
    }

    // ==================== ELIGIBLE OPERATORS & REASSIGNMENT HISTORY ====================

    public List<EligibleOperatorDto> listEligibleOperators(String applicationId) {
        try (Connection conn = db.openConnection()) {
            String serviceCode;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT service_code FROM application_records WHERE id = ? OR application_reference = ?")) {
                ps.setString(1, applicationId);
                ps.setString(2, applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Application not found.");
                    serviceCode = rs.getString("service_code");
                }
            }

            String sql = """
                SELECT u.citizen_id, u.name, u.email, a.permissions,
                       (SELECT COUNT(*) FROM application_records ar
                        WHERE ar.assigned_operator_id = u.citizen_id
                          AND ar.application_status NOT IN ('APPROVED','REJECTED','CANCELLED','FAILED')) AS active_workload
                FROM user_accounts u
                JOIN user_roles ur ON ur.user_id = u.citizen_id
                JOIN roles r ON r.id = ur.role_id AND r.name = 'OPERATOR'
                JOIN operator_service_assignments a ON a.operator_id = u.citizen_id
                WHERE u.account_status = 'ACTIVE'
                  AND a.service_code = ?
                  AND a.active = TRUE
                ORDER BY active_workload ASC, u.name ASC
                """;
            List<EligibleOperatorDto> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, serviceCode);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String rawPerms = rs.getString("permissions");
                        List<String> perms = rawPerms == null ? List.of() : Arrays.stream(rawPerms.split(","))
                                .map(String::trim).filter(s -> !s.isBlank()).toList();
                        if (!perms.contains("VIEW_APPLICATIONS")) continue;
                        out.add(new EligibleOperatorDto(
                                rs.getString("citizen_id"), rs.getString("name"), rs.getString("email"),
                                serviceCode, perms, rs.getLong("active_workload")));
                    }
                }
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to load eligible operators", e);
        }
    }

    public List<ReassignmentHistoryDto> getReassignmentHistory(String applicationId) {
        try (Connection conn = db.openConnection()) {
            String resolvedAppId;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id FROM application_records WHERE id = ? OR application_reference = ?")) {
                ps.setString(1, applicationId);
                ps.setString(2, applicationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new NotFoundException("Application not found.");
                    resolvedAppId = rs.getString("id");
                }
            }

            List<ReassignmentHistoryDto> out = new ArrayList<>();
            String sql = """
                SELECT id, application_id, changed_by_user_id, remarks, metadata, changed_at
                FROM application_status_history
                WHERE application_id = ? AND metadata LIKE '%ADMIN_CLAIM_OVERRIDE%'
                ORDER BY changed_at DESC
                """;
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, resolvedAppId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> meta = parseJson(rs.getString("metadata"));
                        out.add(new ReassignmentHistoryDto(
                                rs.getString("id"), rs.getString("application_id"),
                                String.valueOf(meta.getOrDefault("previousOperatorId", "NONE")),
                                String.valueOf(meta.getOrDefault("newOperatorId", "UNCLAIMED")),
                                rs.getString("changed_by_user_id"), rs.getString("remarks"),
                                ts(rs.getTimestamp("changed_at"))));
                    }
                }
            }
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to load reassignment history", e);
        }
    }

    // ==================== SLA ANALYTICS (BATCHED, NO N+1) ====================

    public SlaAnalyticsResponse computeAnalytics(String serviceCode, String fromDate, String toDate, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));
        Instant now = Instant.now(clock);

        List<SlaPolicyDto> allPolicies = listPolicies();
        Map<String, SlaPolicyDto> totalPolicies = new HashMap<>();
        Map<String, SlaPolicyDto> stagePolicies = new HashMap<>(); // key: serviceCode + ":" + stage
        for (SlaPolicyDto p : allPolicies) {
            stagePolicies.put(p.serviceCode() + ":" + p.stage(), p);
            if (p.active() && "PLATFORM_TOTAL".equals(p.stage())) {
                totalPolicies.put(p.serviceCode(), p);
            }
        }
        List<String> trackedStages = List.of("SUBMITTED", "UNDER_VERIFICATION", "ADDITIONAL_INFO_REQUIRED");
        Map<String, long[]> stageAgg = new LinkedHashMap<>();
        for (String stg : trackedStages) {
            stageAgg.put(stg, new long[7]); // entered, notEntered, missingTs, inactivePolicy, within, atRisk, overdue
        }

        String svcFilter = (serviceCode != null && !serviceCode.isBlank()) ? serviceCode.trim().toUpperCase() : null;
        if (svcFilter != null && !VALID_SERVICES.contains(svcFilter)) {
            throw new BadRequestException("Invalid serviceCode: " + svcFilter);
        }
        Instant fromInstant = parseDateStartStrict(fromDate);
        Instant toInstant = parseDateEndStrict(toDate);
        if (fromInstant != null && toInstant != null) {
            if (fromInstant.isAfter(toInstant)) {
                throw new BadRequestException("fromDate must not be later than toDate.");
            }
            if (Duration.between(fromInstant, toInstant).toDays() > 366) {
                throw new BadRequestException("Date range must not exceed 366 days.");
            }
        }

        SnapshotPage pageResult = loadApplicationSnapshots(svcFilter, fromInstant, toInstant, MAX_ANALYTICS_SCAN);
        List<ApplicationSnapshot> apps = pageResult.snapshots();
        long processedCount = apps.size();
        long totalMatchingCount = pageResult.totalMatchingCount();
        boolean datasetTruncated = totalMatchingCount > processedCount;

        long totalApps = totalMatchingCount;
        long excludedDraft = 0, withinSla = 0, atRisk = 0, overdue = 0, compWithin = 0, compOverdue = 0;
        List<Double> firstActionList = new ArrayList<>();
        List<Double> verifyList = new ArrayList<>();
        List<Double> totalProcList = new ArrayList<>();

        Map<String, long[]> svcAgg = new LinkedHashMap<>();
        for (String s : List.of("AADHAAR", "PAN", "VOTER_ID")) {
            if (svcFilter == null || svcFilter.equals(s)) {
                svcAgg.put(s, new long[7]); // total, draft, within, atRisk, overdue, compWithin, compOverdue
            }
        }
        Map<String, String> opNames = new HashMap<>();
        Map<String, long[]> opAgg = new HashMap<>(); // active, overdue, completed

        List<SlaApplicationItemDto> atRiskItems = new ArrayList<>();
        List<SlaApplicationItemDto> overdueItems = new ArrayList<>();

        for (ApplicationSnapshot app : apps) {
            SlaPolicyDto policy = totalPolicies.getOrDefault(app.serviceCode(), defaultPolicy(app.serviceCode()));
            EvaluatedSla ev = evaluateApplication(app, policy, now);
            long[] sa = svcAgg.computeIfAbsent(app.serviceCode(), k -> new long[7]);
            sa[0]++;

            switch (ev.slaState()) {
                case "EXCLUDED_DRAFT" -> { excludedDraft++; sa[1]++; }
                case "WITHIN_SLA" -> { withinSla++; sa[2]++; }
                case "AT_RISK" -> {
                    atRisk++; sa[3]++;
                    atRiskItems.add(toItem(app, ev));
                }
                case "OVERDUE" -> {
                    overdue++; sa[4]++;
                    overdueItems.add(toItem(app, ev));
                }
                case "COMPLETED_WITHIN_SLA" -> { compWithin++; sa[5]++; }
                case "COMPLETED_OVERDUE" -> { compOverdue++; sa[6]++; }
                default -> {}
            }

            if (ev.firstActionHours() != null) firstActionList.add(ev.firstActionHours());
            if (ev.verificationHours() != null) verifyList.add(ev.verificationHours());
            if (ev.platformTotalHours() != null) totalProcList.add(ev.platformTotalHours());

            // Stage-specific SLA integration for non-DRAFT applications
            if (!"EXCLUDED_DRAFT".equals(ev.slaState())) {
                for (String stg : trackedStages) {
                    long[] sta = stageAgg.get(stg);
                    boolean entered = hasEnteredStage(app, stg);
                    if (!entered) {
                        sta[1]++; // notEnteredCount (distinct from missing timestamp!)
                        continue;
                    }
                    sta[0]++; // enteredCount
                    SlaPolicyDto sp = stagePolicies.get(app.serviceCode() + ":" + stg);
                    if (sp == null || !sp.active()) {
                        sta[3]++; // inactivePolicyCount
                        continue;
                    }
                    EvaluatedSla stageEv = evaluateApplication(app, sp, now);
                    switch (stageEv.slaState()) {
                        case "MISSING_TIMESTAMP" -> sta[2]++;
                        case "WITHIN_SLA" -> sta[4]++;
                        case "AT_RISK" -> sta[5]++;
                        case "OVERDUE" -> sta[6]++;
                        default -> {}
                    }
                }
            }

            if (app.assignedOperatorId() != null && !app.assignedOperatorId().isBlank()) {
                opNames.putIfAbsent(app.assignedOperatorId(),
                        app.assignedOperatorName() != null ? app.assignedOperatorName() : app.assignedOperatorId());
                long[] oa = opAgg.computeIfAbsent(app.assignedOperatorId(), k -> new long[3]);
                if ("APPROVED".equals(app.status()) || "REJECTED".equals(app.status())) {
                    oa[2]++;
                } else if (!"CANCELLED".equals(app.status()) && !"FAILED".equals(app.status())) {
                    oa[0]++;
                    if ("OVERDUE".equals(ev.slaState())) oa[1]++;
                }
            }
        }

        double completedPct = (compWithin + compOverdue) == 0 ? 0.0
                : round2((compWithin * 100.0) / (compWithin + compOverdue));

        List<ServiceSlaBreakdownDto> breakdowns = new ArrayList<>();
        for (var e : svcAgg.entrySet()) {
            long[] a = e.getValue();
            double pct = (a[5] + a[6]) == 0 ? 0.0 : round2((a[5] * 100.0) / (a[5] + a[6]));
            breakdowns.add(new ServiceSlaBreakdownDto(e.getKey(), a[0], a[1], a[2], a[3], a[4], a[5], a[6], pct));
        }

        List<StageSlaBreakdownDto> stageBreakdowns = new ArrayList<>();
        for (var e : stageAgg.entrySet()) {
            long[] a = e.getValue();
            stageBreakdowns.add(new StageSlaBreakdownDto(e.getKey(), a[0], a[1], a[2], a[3], a[4], a[5], a[6]));
        }

        List<OperatorWorkloadDto> workloads = new ArrayList<>();
        for (var e : opAgg.entrySet()) {
            long[] a = e.getValue();
            workloads.add(new OperatorWorkloadDto(e.getKey(), opNames.get(e.getKey()), a[0], a[1], a[2]));
        }
        sortOperatorWorkload(workloads);

        atRiskItems.sort(Comparator.comparingDouble(SlaApplicationItemDto::effectiveElapsedHours).reversed());
        overdueItems.sort(Comparator.comparingDouble(SlaApplicationItemDto::effectiveElapsedHours).reversed());

        String notice = datasetTruncated
                ? "PARTIAL ANALYTICS: Processed " + processedCount + " of " + totalMatchingCount + " matching applications (cap=" + MAX_ANALYTICS_SCAN + "). Narrow the date range or service filter for complete counts. DRAFT applications are excluded."
                : "SAMANVAY internal operational SLA targets (not official government processing timelines). DRAFT applications are excluded from SLA countdowns.";

        return new SlaAnalyticsResponse(
                true,
                notice,
                totalApps, excludedDraft, withinSla, atRisk, overdue, compWithin, compOverdue, completedPct,
                avg(firstActionList), avg(verifyList), avg(totalProcList),
                breakdowns, stageBreakdowns, workloads,
                paginate(atRiskItems, safePage, safeSize),
                paginate(overdueItems, safePage, safeSize),
                safePage, safeSize,
                atRiskItems.size(), overdueItems.size(),
                datasetTruncated, processedCount, totalMatchingCount,
                now.toString()
        );
    }

    /**
     * Deterministic operator workload ordering:
     * overdue DESC -> active DESC -> operatorName ASC (case-insensitive) -> operatorId ASC.
     */
    static void sortOperatorWorkload(List<OperatorWorkloadDto> workloads) {
        workloads.sort(Comparator.comparingLong(OperatorWorkloadDto::overdueAssignedCount).reversed()
                .thenComparing(Comparator.comparingLong(OperatorWorkloadDto::activeAssignedCount).reversed())
                .thenComparing(OperatorWorkloadDto::operatorName, Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER))
                .thenComparing(OperatorWorkloadDto::operatorId, Comparator.nullsLast(String::compareTo)));
    }

    private boolean hasEnteredStage(ApplicationSnapshot app, String stage) {
        if ("SUBMITTED".equalsIgnoreCase(stage) && app.submittedAt() != null) return true;
        if (stage.equalsIgnoreCase(app.status())) return true;
        for (HistoryPoint hp : app.history()) {
            if (stage.equalsIgnoreCase(hp.newStatus())) return true;
        }
        return false;
    }

    static final int MAX_ANALYTICS_SCAN = 10_000;

    private record SnapshotPage(List<ApplicationSnapshot> snapshots, long totalMatchingCount) {}

    private SnapshotPage loadApplicationSnapshots(String svcFilter, Instant fromInstant, Instant toInstant, int maxScan) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> params = new ArrayList<>();
        if (svcFilter != null) {
            where.append(" AND a.service_code = ?");
            params.add(svcFilter);
        }
        if (fromInstant != null) {
            where.append(" AND a.created_at >= ?");
            params.add(Timestamp.from(fromInstant));
        }
        if (toInstant != null) {
            where.append(" AND a.created_at <= ?");
            params.add(Timestamp.from(toInstant));
        }

        String countSql = "SELECT COUNT(*) FROM application_records a" + where;
        String sql = """
            SELECT a.id, a.application_reference, a.service_code, a.application_status,
                   a.assigned_operator_id, u.name AS operator_name,
                   a.submitted_at, a.decision_at
            FROM application_records a
            LEFT JOIN user_accounts u ON u.citizen_id = a.assigned_operator_id
            """ + where + " ORDER BY a.created_at DESC, a.id DESC LIMIT " + Math.max(1, maxScan);

        try (Connection conn = db.openConnection()) {
            long totalMatching = 0;
            try (PreparedStatement cps = conn.prepareStatement(countSql)) {
                for (int i = 0; i < params.size(); i++) cps.setObject(i + 1, params.get(i));
                try (ResultSet crs = cps.executeQuery()) {
                    if (crs.next()) totalMatching = crs.getLong(1);
                }
            }
            if (totalMatching == 0) {
                return new SnapshotPage(List.of(), 0L);
            }

            // 1. Filter applications FIRST (never scans full history table!)
            List<Object[]> rawApps = new ArrayList<>();
            List<String> appIds = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < params.size(); i++) ps.setObject(i + 1, params.get(i));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String id = rs.getString("id");
                        appIds.add(id);
                        Timestamp sub = rs.getTimestamp("submitted_at");
                        Timestamp dec = rs.getTimestamp("decision_at");
                        rawApps.add(new Object[]{
                                id, rs.getString("application_reference"),
                                rs.getString("service_code"), rs.getString("application_status"),
                                rs.getString("assigned_operator_id"), rs.getString("operator_name"),
                                sub != null ? sub.toInstant() : null,
                                dec != null ? dec.toInstant() : null
                        });
                    }
                }
            }

            if (appIds.isEmpty()) {
                return new SnapshotPage(List.of(), totalMatching);
            }

            // 2. Fetch history strictly for matched applications in bounded chunks of 500 (zero N+1, zero full scan!)
            Map<String, List<HistoryPoint>> historyByApp = new HashMap<>();
            int chunkSize = 500;
            for (int start = 0; start < appIds.size(); start += chunkSize) {
                List<String> chunk = appIds.subList(start, Math.min(start + chunkSize, appIds.size()));
                Array pgArray = conn.createArrayOf("varchar", chunk.toArray(new String[0]));
                try (PreparedStatement hps = conn.prepareStatement("""
                        SELECT application_id, previous_status, new_status, changed_at, change_source
                        FROM application_status_history
                        WHERE application_id = ANY(?)
                        ORDER BY changed_at ASC
                        """)) {
                    hps.setArray(1, pgArray);
                    try (ResultSet hrs = hps.executeQuery()) {
                        while (hrs.next()) {
                            historyByApp.computeIfAbsent(hrs.getString("application_id"), k -> new ArrayList<>())
                                    .add(new HistoryPoint(
                                            hrs.getString("previous_status"),
                                            hrs.getString("new_status"),
                                            hrs.getTimestamp("changed_at").toInstant(),
                                            hrs.getString("change_source")));
                        }
                    }
                } finally {
                    pgArray.free();
                }
            }

            List<ApplicationSnapshot> out = new ArrayList<>(rawApps.size());
            for (Object[] r : rawApps) {
                String id = (String) r[0];
                out.add(new ApplicationSnapshot(
                        id, (String) r[1], (String) r[2], (String) r[3],
                        (String) r[4], (String) r[5], (Instant) r[6], (Instant) r[7],
                        historyByApp.getOrDefault(id, List.of())));
            }
            return new SnapshotPage(out, totalMatching);
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to compute SLA analytics", e);
        }
    }

    private SlaPolicyDto defaultPolicy(String serviceCode) {
        int hours = "AADHAAR".equalsIgnoreCase(serviceCode) ? 72 : 96;
        return new SlaPolicyDto("DEFAULT-" + serviceCode, serviceCode, "PLATFORM_TOTAL", hours, 80, true, true, "SYSTEM", null);
    }

    private SlaApplicationItemDto toItem(ApplicationSnapshot app, EvaluatedSla ev) {
        return new SlaApplicationItemDto(
                app.id(), app.applicationReference(), app.serviceCode(), app.status(),
                app.assignedOperatorId(), app.assignedOperatorName(),
                ev.slaState(), ev.effectiveElapsedHours(), ev.pausedHours(), ev.targetHours(),
                ev.startedAt() != null ? ev.startedAt().toString() : null);
    }

    private Double avg(List<Double> values) {
        if (values.isEmpty()) return null;
        return round2(values.stream().mapToDouble(Double::doubleValue).average().orElse(0.0));
    }

    private <T> List<T> paginate(List<T> items, int page, int size) {
        int from = Math.min(page * size, items.size());
        int to = Math.min(from + size, items.size());
        return items.subList(from, to);
    }

    private Instant parseDateStartStrict(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()).atStartOfDay(ZoneOffset.UTC).toInstant(); }
        catch (Exception e) { throw new BadRequestException("Invalid fromDate (expected ISO YYYY-MM-DD): " + s); }
    }

    private Instant parseDateEndStrict(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().minusSeconds(1); }
        catch (Exception e) { throw new BadRequestException("Invalid toDate (expected ISO YYYY-MM-DD): " + s); }
    }

    private Map<String, Object> parseJson(String raw) {
        if (raw == null || raw.isBlank()) return Map.of();
        try { return mapper.readValue(raw, new TypeReference<>() {}); }
        catch (Exception e) { return Map.of(); }
    }

    private String ts(Timestamp t) {
        return t != null ? t.toInstant().toString() : null;
    }
}
