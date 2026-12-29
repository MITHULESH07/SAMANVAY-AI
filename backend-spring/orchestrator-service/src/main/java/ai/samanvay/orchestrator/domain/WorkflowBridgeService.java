package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.WorkflowBridgeDtos.*;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

/**
 * Single-connection PostgreSQL transaction service bridging AI Workspace workflow_states
 * into normalized Module 2 service_requests / service_operations / application_records / consent_records.
 *
 * Strictly enforces:
 *  - JWT-derived citizen ownership (never trusts body/plan citizenId or userId)
 *  - TrustedServiceCatalog validation (never trusts AI service names, docs, eligibility, or statuses)
 *  - Explicit per-service consent (no silent or cross-service consent reuse)
 *  - Persistent idempotency via workflow_confirmations UNIQUE(citizen_id, idempotency_key) + payload_hash
 *  - All newly created applications begin strictly in DRAFT
 */
@Service
public class WorkflowBridgeService {

    public enum BridgeFailureStage {
        NONE,
        AFTER_REQUEST_INSERT,
        AFTER_OPERATION_INSERT,
        AFTER_APPLICATION_INSERT,
        AFTER_CONSENT_INSERT,
        AFTER_HISTORY_INSERT,
        AFTER_AUDIT_INSERT
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String m) { super(m); }
    }

    public static class ForbiddenException extends RuntimeException {
        public ForbiddenException(String m) { super(m); }
    }

    public static class BadRequestException extends RuntimeException {
        public BadRequestException(String m) { super(m); }
    }

    public static class ConflictException extends RuntimeException {
        public final String code;
        public ConflictException(String code, String m) {
            super(m);
            this.code = code;
        }
    }

    private final SamanvayDatabaseService db;
    private final TrustedServiceCatalog catalog;
    private final ObjectMapper objectMapper;
    private volatile BridgeFailureStage injectedFailure = BridgeFailureStage.NONE;

    public WorkflowBridgeService(SamanvayDatabaseService db, TrustedServiceCatalog catalog, ObjectMapper objectMapper) {
        this.db = db;
        this.catalog = catalog;
        this.objectMapper = objectMapper;
    }

    void setInjectedFailure(BridgeFailureStage stage) {
        this.injectedFailure = stage != null ? stage : BridgeFailureStage.NONE;
    }

    private void maybeFail(BridgeFailureStage stage) {
        if (this.injectedFailure == stage) {
            throw new IllegalStateException("Injected bridge failure at stage: " + stage);
        }
    }

    public WorkflowReviewResponse reviewWorkflow(String workflowId, AuthPrincipal citizen) {
        Map<String, Object> wf = loadWorkflowOwnedBy(workflowId, citizen.userId());
        String queryText = String.valueOf(wf.getOrDefault("query_text", ""));
        String aiSummary = extractAiSummary(wf);
        List<ProposedServiceDto> proposals = catalog.extractTrustedProposals(wf, queryText);
        WorkflowConfirmResponse existing = findConfirmationByWorkflowId(workflowId, citizen.userId());
        String bridgeStatus = existing != null ? "APPLICATIONS_CREATED" : "AWAITING_CITIZEN_CONFIRMATION";
        return new WorkflowReviewResponse(true, workflowId, bridgeStatus, queryText, aiSummary, proposals, existing != null, existing);
    }

    public WorkflowReviewResponse updateSelection(String workflowId, AuthPrincipal citizen, SelectionUpdateRequest req) {
        if (req == null || req.selectedServices() == null || req.selectedServices().isEmpty()) {
            throw new BadRequestException("At least one valid service must be selected.");
        }
        List<SelectedServicePayload> validated = validateSelectedServices(req.selectedServices(), false);
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                LockedWorkflow wf = lockWorkflow(conn, workflowId);
                if (!citizen.userId().equals(wf.citizenId())) {
                    throw new ForbiddenException("Not authorized to modify this workflow.");
                }
                if (confirmationExistsForWorkflow(conn, workflowId)) {
                    throw new ConflictException("WORKFLOW_ALREADY_CONFIRMED", "This workflow has already been confirmed and converted to draft applications.");
                }
                Map<String, Object> stateMap = parseJsonMap(wf.stateJson());
                stateMap.put("pendingSelection", validated);
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE workflow_states SET state_json = ?, updated_at = ? WHERE request_id = ?")) {
                    ps.setString(1, toJson(stateMap));
                    ps.setString(2, java.time.Instant.now().toString());
                    ps.setString(3, workflowId);
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (RuntimeException | SQLException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw e;
            } finally {
                try { conn.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update workflow selection: " + e.getMessage(), e);
        }
        return reviewWorkflow(workflowId, citizen);
    }

    public WorkflowConfirmResponse confirmWorkflow(String workflowId, AuthPrincipal citizen, WorkflowConfirmRequest req) {
        if (req == null || req.idempotencyKey() == null || req.idempotencyKey().isBlank()) {
            throw new BadRequestException("idempotencyKey is required for safe confirmation.");
        }
        String idempotencyKey = req.idempotencyKey().trim();
        if (idempotencyKey.length() > 180) {
            throw new BadRequestException("idempotencyKey exceeds maximum length.");
        }
        List<SelectedServicePayload> validated = validateSelectedServices(req.selectedServices(), true);
        String payloadHash = computeCanonicalHash(workflowId, validated);

        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                // 1. Check idempotency key for this citizen FIRST (under transactional isolation)
                ConfirmationRow existingByKey = findConfirmationByKey(conn, citizen.userId(), idempotencyKey);
                if (existingByKey != null) {
                    if (!existingByKey.payloadHash().equals(payloadHash)) {
                        throw new ConflictException("IDEMPOTENCY_KEY_CONFLICT",
                                "This idempotency key was already used with a different confirmation payload.");
                    }
                    WorkflowConfirmResponse replayed = buildResponseFromRequestId(conn, existingByKey.workflowId(), existingByKey.serviceRequestId(), true);
                    conn.commit();
                    return replayed;
                }

                // 2. Lock workflow_states row (FOR UPDATE) & verify strict ownership
                LockedWorkflow wf = lockWorkflow(conn, workflowId);
                if (!citizen.userId().equals(wf.citizenId())) {
                    throw new ForbiddenException("Not authorized to confirm another citizen's workflow plan.");
                }

                // 3. Reject if already confirmed under a different idempotency key
                if (confirmationExistsForWorkflow(conn, workflowId)) {
                    throw new ConflictException("WORKFLOW_ALREADY_CONFIRMED",
                            "This workflow has already been confirmed into draft applications.");
                }

                // 4. Create parent ServiceRequest (overall_status = CREATED, source = CHAT)
                String srId = "REQ-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                String srRef = "SR-" + (System.currentTimeMillis() % 1000000) + "-" + srId.substring(4, 8);
                String desc = (wf.queryText() == null || wf.queryText().isBlank())
                        ? "Multi-service request created from AI Workspace workflow " + workflowId
                        : wf.queryText().trim();

                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status, created_at, updated_at, version)
                        VALUES (?, ?, ?, 'AI_WORKSPACE_MULTI_SERVICE', ?, 'CHAT', 'CREATED', NOW(), NOW(), 1)
                        """)) {
                    ps.setString(1, srId);
                    ps.setString(2, srRef);
                    ps.setString(3, citizen.userId());
                    ps.setString(4, desc);
                    ps.executeUpdate();
                }
                maybeFail(BridgeFailureStage.AFTER_REQUEST_INSERT);

                insertEvent(conn, srId, null, null, "REQUEST_CREATED", "CITIZEN", citizen.userId(),
                        Map.of("workflowId", workflowId, "requestReference", srRef, "serviceCount", validated.size()));

                List<CreatedApplicationSummary> createdApps = new ArrayList<>();
                for (SelectedServicePayload svc : validated) {
                    // 5. Independent ServiceOperation
                    String opId = "OPR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                    String opRef = "OP-" + svc.serviceCode() + "-" + opId.substring(4, 8);
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status, requested_data, created_at, updated_at, version)
                            VALUES (?, ?, ?, ?, ?, 'CREATED', ?, NOW(), NOW(), 1)
                            """)) {
                        ps.setString(1, opId);
                        ps.setString(2, opRef);
                        ps.setString(3, srId);
                        ps.setString(4, svc.serviceCode());
                        ps.setString(5, svc.operationType());
                        ps.setString(6, toJson(svc.requestedData() != null ? svc.requestedData() : Map.of()));
                        ps.executeUpdate();
                    }
                    maybeFail(BridgeFailureStage.AFTER_OPERATION_INSERT);

                    // 6. Independent ApplicationRecord — STRICTLY DRAFT
                    String appId = "APP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                    String appRef = "AP-" + svc.serviceCode() + "-" + appId.substring(4, 8);
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status, last_updated_at, created_at, updated_at, version)
                            VALUES (?, ?, ?, ?, 'DRAFT', NOW(), NOW(), NOW(), 1)
                            """)) {
                        ps.setString(1, appId);
                        ps.setString(2, appRef);
                        ps.setString(3, opId);
                        ps.setString(4, svc.serviceCode());
                        ps.executeUpdate();
                    }
                    maybeFail(BridgeFailureStage.AFTER_APPLICATION_INSERT);

                    // 7. Explicit service-specific ConsentRecord
                    String cnsId = "CNS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                    String cnsVersion = (svc.consentVersion() == null || svc.consentVersion().isBlank()) ? "v1.0" : svc.consentVersion().trim();
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO consent_records (id, citizen_id, service_request_id, service_operation_id, consent_type, consent_status, consent_version, consented_at, metadata)
                            VALUES (?, ?, ?, ?, 'SERVICE_APPLICATION_DATA_SHARING', 'GRANTED', ?, NOW(), ?)
                            """)) {
                        ps.setString(1, cnsId);
                        ps.setString(2, citizen.userId());
                        ps.setString(3, srId);
                        ps.setString(4, opId);
                        ps.setString(5, cnsVersion);
                        ps.setString(6, toJson(Map.of("serviceCode", svc.serviceCode(), "workflowId", workflowId)));
                        ps.executeUpdate();
                    }
                    maybeFail(BridgeFailureStage.AFTER_CONSENT_INSERT);

                    // 8. Initial immutable DRAFT status history
                    try (PreparedStatement ps = conn.prepareStatement("""
                            INSERT INTO application_status_history (id, application_id, previous_status, new_status, changed_by_user_id, change_source, remarks, changed_at, metadata)
                            VALUES (?, ?, NULL, 'DRAFT', ?, 'CITIZEN', 'Draft application created from confirmed AI Workspace plan. Not yet submitted to government portal.', NOW(), ?)
                            """)) {
                        ps.setString(1, "ASH-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                        ps.setString(2, appId);
                        ps.setString(3, citizen.userId());
                        ps.setString(4, toJson(Map.of("serviceCode", svc.serviceCode(), "workflowId", workflowId)));
                        ps.executeUpdate();
                    }
                    maybeFail(BridgeFailureStage.AFTER_HISTORY_INSERT);

                    insertEvent(conn, srId, opId, appId, "OPERATION_CREATED", "CITIZEN", citizen.userId(),
                            Map.of("serviceCode", svc.serviceCode(), "operationType", svc.operationType(), "applicationRef", appRef, "consentId", cnsId));

                    createdApps.add(new CreatedApplicationSummary(appId, appRef, opId, svc.serviceCode(), svc.operationType(), "DRAFT", cnsId));
                }

                // 9. Persist idempotency confirmation record
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO workflow_confirmations (id, workflow_id, citizen_id, idempotency_key, payload_hash, selected_services_json, bridge_status, service_request_id, created_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'APPLICATIONS_CREATED', ?, NOW())
                        """)) {
                    ps.setString(1, "WFC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                    ps.setString(2, workflowId);
                    ps.setString(3, citizen.userId());
                    ps.setString(4, idempotencyKey);
                    ps.setString(5, payloadHash);
                    ps.setString(6, toJson(validated));
                    ps.setString(7, srId);
                    ps.executeUpdate();
                }

                // 10. Audit log inside SAME transaction
                try (PreparedStatement ps = conn.prepareStatement("""
                        INSERT INTO audit_logs (id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata)
                        VALUES (?, ?, 'WORKFLOW_CONFIRMED_APPLICATIONS_CREATED', 'SERVICE_REQUEST', ?, NOW(), 'SUCCESS', ?)
                        """)) {
                    ps.setString(1, "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
                    ps.setString(2, citizen.userId());
                    ps.setString(3, srId);
                    ps.setString(4, toJson(Map.of("workflowId", workflowId, "applicationCount", createdApps.size(),
                            "services", validated.stream().map(SelectedServicePayload::serviceCode).toList())));
                    ps.executeUpdate();
                }
                maybeFail(BridgeFailureStage.AFTER_AUDIT_INSERT);

                conn.commit();
                return new WorkflowConfirmResponse(
                        true, false, workflowId, "APPLICATIONS_CREATED", srId, srRef, "CREATED", createdApps,
                        "Draft applications have been created inside SAMANVAY AI. They have NOT been submitted to any government portal."
                );
            } catch (RuntimeException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                throw e;
            } catch (SQLException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                if ("23505".equals(e.getSQLState())) {
                    throw new ConflictException("CONCURRENT_CONFIRMATION",
                            "A concurrent confirmation request already processed this workflow or idempotency key.");
                }
                throw new RuntimeException("Workflow confirmation rolled back: " + e.getMessage(), e);
            } finally {
                try { conn.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (SQLException e) {
            throw new RuntimeException("Database connection failed: " + e.getMessage(), e);
        }
    }

    public WorkflowConfirmResponse getWorkflowApplications(String workflowId, AuthPrincipal citizen) {
        loadWorkflowOwnedBy(workflowId, citizen.userId());
        WorkflowConfirmResponse conf = findConfirmationByWorkflowId(workflowId, citizen.userId());
        if (conf == null) {
            throw new NotFoundException("No confirmed applications exist yet for workflow: " + workflowId);
        }
        return conf;
    }

    // ==================== VALIDATION & HELPERS ====================

    private List<SelectedServicePayload> validateSelectedServices(List<SelectedServicePayload> input, boolean requireConsent) {
        if (input == null || input.isEmpty()) {
            throw new BadRequestException("At least one service must be selected.");
        }
        Set<String> seen = new LinkedHashSet<>();
        List<SelectedServicePayload> out = new ArrayList<>();
        for (SelectedServicePayload item : input) {
            if (item == null || item.serviceCode() == null || item.serviceCode().isBlank()) {
                throw new BadRequestException("Each selected service must specify a valid serviceCode.");
            }
            String code = item.serviceCode().trim().toUpperCase();
            if (!catalog.isValidServiceCode(code)) {
                throw new BadRequestException("Unsupported or unknown service code: " + code);
            }
            if (!seen.add(code)) {
                throw new BadRequestException("Duplicate service selection is not allowed: " + code);
            }
            String normOp;
            try {
                normOp = catalog.normalizeOperationType(code, item.operationType());
            } catch (IllegalArgumentException e) {
                throw new BadRequestException(e.getMessage());
            }
            if (requireConsent && !Boolean.TRUE.equals(item.consentGranted())) {
                throw new BadRequestException("Explicit citizen consent is required for service: " + code);
            }
            out.add(new SelectedServicePayload(code, normOp, Boolean.TRUE.equals(item.consentGranted()),
                    item.consentVersion(), item.requestedData() != null ? item.requestedData() : Map.of()));
        }
        return out;
    }

    private String computeCanonicalHash(String workflowId, List<SelectedServicePayload> services) {
        List<SelectedServicePayload> sorted = services.stream()
                .sorted(Comparator.comparing(SelectedServicePayload::serviceCode))
                .toList();
        StringBuilder sb = new StringBuilder(workflowId).append("|");
        for (SelectedServicePayload s : sorted) {
            sb.append(s.serviceCode()).append(":").append(s.operationType()).append(":").append(s.consentGranted()).append(";");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            throw new RuntimeException("SHA-256 unavailable", e);
        }
    }

    private record LockedWorkflow(String requestId, String citizenId, String queryText, String stateJson) {}
    private record ConfirmationRow(String workflowId, String serviceRequestId, String payloadHash) {}

    private LockedWorkflow lockWorkflow(Connection conn, String workflowId) throws SQLException {
        String sql = "SELECT request_id, citizen_id, query_text, state_json FROM workflow_states WHERE request_id = ? FOR UPDATE";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, workflowId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new NotFoundException("Workflow plan not found: " + workflowId);
                return new LockedWorkflow(rs.getString("request_id"), rs.getString("citizen_id"),
                        rs.getString("query_text"), rs.getString("state_json"));
            }
        }
    }

    private Map<String, Object> loadWorkflowOwnedBy(String workflowId, String citizenId) {
        String sql = "SELECT request_id, citizen_id, query_text, state_json FROM workflow_states WHERE request_id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, workflowId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new NotFoundException("Workflow plan not found: " + workflowId);
                String owner = rs.getString("citizen_id");
                if (owner == null || !owner.equals(citizenId)) {
                    throw new ForbiddenException("Not authorized to access this workflow plan.");
                }
                Map<String, Object> out = parseJsonMap(rs.getString("state_json"));
                out.put("request_id", rs.getString("request_id"));
                out.put("citizen_id", owner);
                out.put("query_text", rs.getString("query_text"));
                return out;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load workflow plan: " + e.getMessage(), e);
        }
    }

    private ConfirmationRow findConfirmationByKey(Connection conn, String citizenId, String key) throws SQLException {
        String sql = "SELECT workflow_id, service_request_id, payload_hash FROM workflow_confirmations WHERE citizen_id = ? AND idempotency_key = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            ps.setString(2, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return new ConfirmationRow(rs.getString("workflow_id"), rs.getString("service_request_id"), rs.getString("payload_hash"));
            }
        }
    }

    private boolean confirmationExistsForWorkflow(Connection conn, String workflowId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT 1 FROM workflow_confirmations WHERE workflow_id = ?")) {
            ps.setString(1, workflowId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    private WorkflowConfirmResponse findConfirmationByWorkflowId(String workflowId, String citizenId) {
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT service_request_id FROM workflow_confirmations WHERE workflow_id = ? AND citizen_id = ?")) {
            ps.setString(1, workflowId);
            ps.setString(2, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return buildResponseFromRequestId(conn, workflowId, rs.getString("service_request_id"), false);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load workflow confirmation: " + e.getMessage(), e);
        }
    }

    private WorkflowConfirmResponse buildResponseFromRequestId(Connection conn, String workflowId, String srId, boolean replayed) throws SQLException {
        String srRef = "";
        String overall = "CREATED";
        try (PreparedStatement ps = conn.prepareStatement("SELECT request_reference, overall_status FROM service_requests WHERE id = ?")) {
            ps.setString(1, srId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    srRef = rs.getString("request_reference");
                    overall = rs.getString("overall_status");
                }
            }
        }
        List<CreatedApplicationSummary> apps = new ArrayList<>();
        String sql = """
                SELECT ar.id, ar.application_reference, so.id AS op_id, ar.service_code,
                       so.operation_type, ar.application_status, cr.id AS consent_id
                FROM service_operations so
                JOIN application_records ar ON ar.service_operation_id = so.id
                LEFT JOIN consent_records cr ON cr.service_operation_id = so.id AND cr.consent_status = 'GRANTED'
                WHERE so.service_request_id = ?
                ORDER BY ar.service_code
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, srId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    apps.add(new CreatedApplicationSummary(
                            rs.getString("id"), rs.getString("application_reference"),
                            rs.getString("op_id"), rs.getString("service_code"),
                            rs.getString("operation_type"), rs.getString("application_status"),
                            rs.getString("consent_id")
                    ));
                }
            }
        }
        return new WorkflowConfirmResponse(true, replayed, workflowId, "APPLICATIONS_CREATED", srId, srRef, overall, apps,
                "Draft applications have been created inside SAMANVAY AI. They have NOT been submitted to any government portal.");
    }

    private void insertEvent(Connection conn, String reqId, String opId, String appId,
                             String eventType, String actorType, String actorId, Map<String, Object> data) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """)) {
            ps.setString(1, "EVT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, reqId);
            if (opId == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, opId);
            if (appId == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, appId);
            ps.setString(5, eventType);
            ps.setString(6, actorType);
            ps.setString(7, actorId);
            ps.setString(8, toJson(data));
            ps.executeUpdate();
        }
    }

    private String extractAiSummary(Map<String, Object> wf) {
        Object s = wf.get("summary");
        return s instanceof String str ? str : "";
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseJsonMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            return new LinkedHashMap<>(objectMapper.readValue(json, Map.class));
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    private String toJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj != null ? obj : Map.of());
        } catch (Exception e) {
            return "{}";
        }
    }
}
