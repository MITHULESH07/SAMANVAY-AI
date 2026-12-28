package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainStatuses;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.DomainStatuses.OperationStatus;
import ai.samanvay.common.domain.DomainStatuses.RequestStatus;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;

/**
 * Single-connection PostgreSQL transaction coordinator for ALL operator and citizen
 * application lifecycle mutations:
 *   - prepare
 *   - record-submission
 *   - start-verification
 *   - request-info
 *   - citizen respond-info
 *   - approve
 *   - reject
 *   - admin reassign / claim override
 *
 * Guarantees atomicity across:
 *   application_records + service_operations + service_requests +
 *   application_status_history + application_execution_events + audit_logs.
 *
 * Uses SELECT ... FOR UPDATE row-level locking on application_records so concurrent
 * requests cannot bypass claim ownership or leave partial state on any error.
 */
@Service
public class OperatorTransactionalService {

    public static class ClaimConflictException extends RuntimeException {
        public final String currentOwner;
        public final String serviceCode;
        public ClaimConflictException(String msg, String currentOwner, String serviceCode) {
            super(msg);
            this.currentOwner = currentOwner;
            this.serviceCode = serviceCode;
        }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String msg) { super(msg); }
    }

    public static class ForbiddenException extends RuntimeException {
        public ForbiddenException(String msg) { super(msg); }
    }

    public static class InvalidTransitionException extends RuntimeException {
        public InvalidTransitionException(String msg) { super(msg); }
    }

    private record LockedAppRow(
            String id,
            String applicationReference,
            String serviceOperationId,
            String serviceRequestId,
            String citizenId,
            String serviceCode,
            ApplicationStatus status,
            String assignedOperatorId
    ) {}

    private final SamanvayDatabaseService db;
    private final ObjectMapper objectMapper;

    public OperatorTransactionalService(SamanvayDatabaseService db, ObjectMapper objectMapper) {
        this.db = db;
        this.objectMapper = objectMapper;
    }

    public void executeOperatorTransition(
            String applicationId,
            AuthPrincipal actor,
            ApplicationStatus targetStatus,
            Set<ApplicationStatus> requiredSourceStatuses,
            String externalPortalReference,
            String remarks,
            String internalRemarks,
            String additionalInfoRequest,
            boolean clearAdditionalInfo,
            String auditAction,
            String eventType,
            Map<String, Object> extraAuditMeta) {

        runInTransaction(conn -> {
            LockedAppRow row = lockApplication(conn, applicationId);
            enforceStrictClaimOwnership(conn, actor, row, auditAction);

            if (requiredSourceStatuses != null && !requiredSourceStatuses.contains(row.status())) {
                throw new InvalidTransitionException(
                        "Cannot execute " + auditAction + " while status is " + row.status()
                                + ". Allowed source statuses: " + requiredSourceStatuses);
            }
            if (!DomainStatuses.isValidTransition(row.status(), targetStatus)) {
                throw new InvalidTransitionException(
                        "Invalid status transition from " + row.status() + " to " + targetStatus
                                + " for " + row.applicationReference());
            }

            // Acquire claim inside the SAME transaction (only if unclaimed)
            if (row.assignedOperatorId() == null) {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE application_records SET assigned_operator_id = ?, updated_at = NOW(), last_updated_at = NOW() WHERE id = ? AND assigned_operator_id IS NULL")) {
                    ps.setString(1, actor.userId());
                    ps.setString(2, row.id());
                    if (ps.executeUpdate() == 0) {
                        throw new ClaimConflictException(
                                "This application was claimed concurrently by another operator.",
                                "OTHER", row.serviceCode());
                    }
                }
            }

            updateApplicationRow(conn, row.id(), targetStatus, externalPortalReference,
                    additionalInfoRequest, clearAdditionalInfo);
            updateOperationStatus(conn, row.serviceOperationId(), DomainStatuses.mapToOperationStatus(targetStatus));
            recalculateParentRequest(conn, row.serviceRequestId());

            String changeSource = actor.isAdmin() ? "ADMIN" : "OPERATOR";
            insertHistory(conn, row.id(), row.status().name(), targetStatus.name(),
                    actor.userId(), changeSource, remarks, internalRemarks,
                    externalPortalReference != null && !externalPortalReference.isBlank()
                            ? Map.of("externalPortalReference", externalPortalReference) : Map.of());

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    eventType, changeSource, actor.userId(),
                    Map.of("from", row.status().name(), "to", targetStatus.name(), "serviceCode", row.serviceCode()));

            Map<String, Object> auditMeta = new LinkedHashMap<>();
            auditMeta.put("serviceCode", row.serviceCode());
            auditMeta.put("from", row.status().name());
            auditMeta.put("to", targetStatus.name());
            if (extraAuditMeta != null) auditMeta.putAll(extraAuditMeta);
            insertAudit(conn, actor.userId(), auditAction, "APPLICATION", row.id(), "SUCCESS", auditMeta);
            return null;
        });
    }

    public void executeCitizenInfoResponse(String applicationId, AuthPrincipal citizen, String responseText) {
        runInTransaction(conn -> {
            LockedAppRow row = lockApplication(conn, applicationId);
            if (!citizen.isOwner(row.citizenId())) {
                throw new ForbiddenException("Only the owning citizen may respond to an additional-information request.");
            }
            if (row.status() != ApplicationStatus.ADDITIONAL_INFO_REQUIRED) {
                throw new InvalidTransitionException("This application is not currently awaiting additional information.");
            }
            // Preserves row.assignedOperatorId() untouched!
            updateApplicationRow(conn, row.id(), ApplicationStatus.UNDER_VERIFICATION, null, null, true);
            updateOperationStatus(conn, row.serviceOperationId(), OperationStatus.UNDER_VERIFICATION);
            recalculateParentRequest(conn, row.serviceRequestId());

            insertHistory(conn, row.id(), row.status().name(), ApplicationStatus.UNDER_VERIFICATION.name(),
                    citizen.userId(), "CITIZEN",
                    "Citizen provided requested information: " + responseText, null, Map.of());

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    "STATUS_UPDATED", "CITIZEN", citizen.userId(),
                    Map.of("from", row.status().name(), "to", ApplicationStatus.UNDER_VERIFICATION.name(), "serviceCode", row.serviceCode()));

            insertAudit(conn, citizen.userId(), "CITIZEN_INFO_PROVIDED", "APPLICATION", row.id(), "SUCCESS",
                    Map.of("serviceCode", row.serviceCode(), "preservedOwner",
                            row.assignedOperatorId() != null ? row.assignedOperatorId() : "UNCLAIMED"));
            return null;
        });
    }

    public void executeAdminReassign(String applicationId, AuthPrincipal admin, String newOperatorId, String reason) {
        runInTransaction(conn -> {
            LockedAppRow row = lockApplication(conn, applicationId);
            String previousOwner = row.assignedOperatorId();
            String normalizedNew = (newOperatorId == null || newOperatorId.isBlank()) ? null : newOperatorId.trim();

            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE application_records SET assigned_operator_id = ?, last_updated_at = NOW(), updated_at = NOW(), version = version + 1 WHERE id = ?")) {
                if (normalizedNew == null) ps.setNull(1, Types.VARCHAR); else ps.setString(1, normalizedNew);
                ps.setString(2, row.id());
                ps.executeUpdate();
            }

            String desc = "Admin reassigned claim from "
                    + (previousOwner != null ? previousOwner : "UNCLAIMED")
                    + " to " + (normalizedNew != null ? normalizedNew : "UNCLAIMED")
                    + ". Reason: " + reason;

            insertHistory(conn, row.id(), row.status().name(), row.status().name(),
                    admin.userId(), "ADMIN", desc, null,
                    Map.of("action", "ADMIN_CLAIM_OVERRIDE",
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED"));

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    "ADMIN_CLAIM_OVERRIDE", "ADMIN", admin.userId(),
                    Map.of("serviceCode", row.serviceCode(),
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED"));

            insertAudit(conn, admin.userId(), "ADMIN_CLAIM_OVERRIDE", "APPLICATION", row.id(), "SUCCESS",
                    Map.of("serviceCode", row.serviceCode(),
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED",
                            "reason", reason));
            return null;
        });
    }

    /**
     * Logs a claim conflict outside the rolled-back business transaction so the security audit
     * record persists even though the conflicting mutation was rejected.
     */
    public void recordClaimConflictAudit(String actorId, String applicationId, String serviceCode, String action, String currentOwner) {
        db.writeAuditLog(actorId, "OPERATOR_CLAIM_CONFLICT", "APPLICATION", applicationId, "CONFLICT",
                Map.of("serviceCode", serviceCode, "action", action,
                        "currentOwner", currentOwner != null ? currentOwner : "OTHER"));
    }

    // ==================== PRIVATE TRANSACTIONAL HELPERS ====================

    private void enforceStrictClaimOwnership(Connection conn, AuthPrincipal actor, LockedAppRow row, String action) {
        // NO silent admin bypass! Every actor (including ADMIN) must either hold the claim
        // or explicitly reassign/take over via POST /api/admin/applications/{id}/reassign.
        if (row.assignedOperatorId() != null && !row.assignedOperatorId().equals(actor.userId())) {
            throw new ClaimConflictException(
                    "This application is already claimed by " + row.assignedOperatorId()
                            + ". An administrator must explicitly reassign or take over the claim with a reason before making changes.",
                    row.assignedOperatorId(),
                    row.serviceCode());
        }
    }

    private LockedAppRow lockApplication(Connection conn, String applicationId) throws SQLException {
        String sql = """
                SELECT ar.id, ar.application_reference, ar.service_operation_id,
                       so.service_request_id, sr.citizen_id, ar.service_code,
                       ar.application_status, ar.assigned_operator_id
                FROM application_records ar
                JOIN service_operations so ON so.id = ar.service_operation_id
                JOIN service_requests sr ON sr.id = so.service_request_id
                WHERE ar.id = ? OR ar.application_reference = ?
                FOR UPDATE OF ar
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, applicationId);
            ps.setString(2, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new NotFoundException("Application not found: " + applicationId);
                }
                return new LockedAppRow(
                        rs.getString("id"),
                        rs.getString("application_reference"),
                        rs.getString("service_operation_id"),
                        rs.getString("service_request_id"),
                        rs.getString("citizen_id"),
                        rs.getString("service_code"),
                        ApplicationStatus.valueOf(rs.getString("application_status")),
                        rs.getString("assigned_operator_id")
                );
            }
        }
    }

    private void updateApplicationRow(Connection conn, String appId, ApplicationStatus status,
                                      String extRef, String additionalInfo, boolean clearAdditionalInfo) throws SQLException {
        StringBuilder sql = new StringBuilder("UPDATE application_records SET application_status = ?, last_updated_at = NOW(), updated_at = NOW(), version = version + 1");
        List<Object> params = new ArrayList<>();
        params.add(status.name());

        if (extRef != null && !extRef.isBlank()) {
            sql.append(", external_portal_reference = ?");
            params.add(extRef.trim());
        }
        if (clearAdditionalInfo) {
            sql.append(", additional_info_request = NULL");
        } else if (additionalInfo != null) {
            sql.append(", additional_info_request = ?");
            params.add(additionalInfo.trim());
        }
        if (status == ApplicationStatus.SUBMITTED) {
            sql.append(", submitted_at = COALESCE(submitted_at, NOW())");
        }
        if (status == ApplicationStatus.APPROVED || status == ApplicationStatus.REJECTED) {
            sql.append(", decision_at = NOW()");
        }
        sql.append(" WHERE id = ?");
        params.add(appId);

        try (PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            ps.executeUpdate();
        }
    }

    private void updateOperationStatus(Connection conn, String opId, OperationStatus status) throws SQLException {
        String sql = "UPDATE service_operations SET operation_status = ?, updated_at = NOW(), version = version + 1"
                + (status == OperationStatus.APPROVED || status == OperationStatus.REJECTED ? ", completed_at = NOW()" : "")
                + " WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setString(2, opId);
            ps.executeUpdate();
        }
    }

    private void recalculateParentRequest(Connection conn, String requestId) throws SQLException {
        List<OperationStatus> statuses = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement("SELECT operation_status FROM service_operations WHERE service_request_id = ?")) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    statuses.add(OperationStatus.valueOf(rs.getString("operation_status")));
                }
            }
        }
        RequestStatus derived = DomainStatuses.aggregateParentStatus(statuses);
        String sql = "UPDATE service_requests SET overall_status = ?, updated_at = NOW(), version = version + 1"
                + (derived == RequestStatus.COMPLETED ? ", completed_at = NOW()" : "")
                + " WHERE id = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, derived.name());
            ps.setString(2, requestId);
            ps.executeUpdate();
        }
    }

    private void insertHistory(Connection conn, String appId, String prev, String next,
                               String actorId, String source, String remarks, String internal, Map<String, Object> meta) throws SQLException {
        String sql = """
                INSERT INTO application_status_history (id, application_id, previous_status, new_status, changed_by_user_id, change_source, remarks, internal_remarks, changed_at, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "ASH-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, appId);
            if (prev == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, prev);
            ps.setString(4, next);
            if (actorId == null) ps.setNull(5, Types.VARCHAR); else ps.setString(5, actorId);
            ps.setString(6, source);
            if (remarks == null) ps.setNull(7, Types.VARCHAR); else ps.setString(7, remarks);
            if (internal == null) ps.setNull(8, Types.VARCHAR); else ps.setString(8, internal);
            ps.setString(9, toJson(meta));
            ps.executeUpdate();
        }
    }

    private void insertEvent(Connection conn, String reqId, String opId, String appId,
                             String eventType, String actorType, String actorId, Map<String, Object> data) throws SQLException {
        String sql = """
                INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "EVT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            ps.setString(2, reqId);
            if (opId == null) ps.setNull(3, Types.VARCHAR); else ps.setString(3, opId);
            if (appId == null) ps.setNull(4, Types.VARCHAR); else ps.setString(4, appId);
            ps.setString(5, eventType);
            ps.setString(6, actorType);
            if (actorId == null) ps.setNull(7, Types.VARCHAR); else ps.setString(7, actorId);
            ps.setString(8, toJson(data));
            ps.executeUpdate();
        }
    }

    private void insertAudit(Connection conn, String actorId, String action, String resourceType,
                             String resourceId, String outcome, Map<String, Object> metadata) throws SQLException {
        String sql = """
                INSERT INTO audit_logs (id, actor_id, action, resource_type, resource_id, timestamp, outcome, safe_metadata)
                VALUES (?, ?, ?, ?, ?, NOW(), ?, ?)
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "AUD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
            if (actorId == null) ps.setNull(2, Types.VARCHAR); else ps.setString(2, actorId);
            ps.setString(3, action);
            ps.setString(4, resourceType);
            ps.setString(5, resourceId);
            ps.setString(6, outcome);
            ps.setString(7, toJson(metadata));
            ps.executeUpdate();
        }
    }

    @FunctionalInterface
    private interface SqlWork<T> {
        T run(Connection conn) throws SQLException;
    }

    private <T> T runInTransaction(SqlWork<T> work) {
        try (Connection conn = db.openConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                T result = work.run(conn);
                conn.commit();
                return result;
            } catch (RuntimeException e) {
                conn.rollback();
                throw e;
            } catch (SQLException e) {
                conn.rollback();
                throw new RuntimeException("Transaction rolled back due to database error: " + e.getMessage(), e);
            } finally {
                try { conn.setAutoCommit(originalAutoCommit); } catch (SQLException ignored) {}
            }
        } catch (RuntimeException e) {
            throw e;
        } catch (SQLException e) {
            throw new RuntimeException("Database connection failed: " + e.getMessage(), e);
        }
    }

    private String toJson(Map<String, Object> map) {
        try {
            return objectMapper.writeValueAsString(map != null ? map : Map.of());
        } catch (Exception e) {
            return "{}";
        }
    }
}
