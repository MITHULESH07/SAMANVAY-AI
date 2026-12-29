package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainStatuses;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.DomainStatuses.OperationStatus;
import ai.samanvay.common.domain.DomainStatuses.RequestStatus;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.sql.*;
import java.util.*;

/**
 * Single-connection PostgreSQL transaction coordinator for ALL operator, admin reassignment,
 * and citizen application lifecycle mutations.
 *
 * Cycle 5 hardening:
 *  - Authoritative role, account status, active service assignment, and permission checks
 *    execute INSIDE the transaction with row-level locks (FOR UPDATE) to eliminate TOCTOU.
 *  - Admin reassignment target validation (exists, ACTIVE, OPERATOR role, active assignment,
 *    VIEW_APPLICATIONS permission) executes INSIDE the transaction with row-level locks.
 *  - Optional package-private FailureInjector hook allows real PostgreSQL integration tests
 *    to verify full transaction rollback at every single write stage.
 *  - Claim-conflict audit logging failures are logged at ERROR level (never silently swallowed).
 */
@Service
public class OperatorTransactionalService {

    private static final Logger log = LoggerFactory.getLogger(OperatorTransactionalService.class);

    public enum FailureStage {
        NONE,
        AFTER_APP_UPDATE,
        AFTER_OP_UPDATE,
        AFTER_PARENT_AGGREGATION,
        AFTER_HISTORY_INSERT,
        AFTER_EVENT_INSERT,
        AFTER_AUDIT_INSERT,
        AFTER_NOTIFICATION_INSERT
    }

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

    public static class BadRequestException extends RuntimeException {
        public BadRequestException(String msg) { super(msg); }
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
            String assignedOperatorId,
            int version
    ) {}

    private record LockedAccount(
            String id,
            String status,
            Set<String> roles
    ) {}

    private final SamanvayDatabaseService db;
    private final ObjectMapper objectMapper;
    private volatile FailureStage injectedFailure = FailureStage.NONE;

    public OperatorTransactionalService(SamanvayDatabaseService db, ObjectMapper objectMapper) {
        this.db = db;
        this.objectMapper = objectMapper;
    }

    /** Test-only failure injection hook (defaults to NONE). */
    void setInjectedFailure(FailureStage stage) {
        this.injectedFailure = stage != null ? stage : FailureStage.NONE;
    }

    private void maybeFail(FailureStage stage) {
        if (this.injectedFailure == stage) {
            throw new IllegalStateException("Injected failure at stage: " + stage);
        }
    }

    public void executeOperatorTransition(
            String applicationId,
            AuthPrincipal actor,
            Set<String> requiredAnyPermissions,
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
            // 1. Lock application row
            LockedAppRow row = lockApplication(conn, applicationId);

            // 2. Lock & verify actor account status + live platform roles INSIDE transaction
            LockedAccount actorAccount = lockAndLoadAccount(conn, actor.userId());
            if (actorAccount == null) {
                throw new ForbiddenException("Actor account not found.");
            }
            if (!"ACTIVE".equalsIgnoreCase(actorAccount.status())) {
                throw new ForbiddenException("Actor account is not active (status=" + actorAccount.status() + ").");
            }
            boolean isAdmin = actorAccount.roles().contains("ADMIN");
            boolean isOperator = actorAccount.roles().contains("OPERATOR");
            if (!isAdmin && !isOperator) {
                throw new ForbiddenException("Operator or Administrator platform role required.");
            }

            // 3. For non-admin operators, lock active service assignment & check permission INSIDE transaction
            if (!isAdmin) {
                verifyActiveAssignmentAndPermission(conn, actor.userId(), row.serviceCode(), requiredAnyPermissions);
            }

            // 4. Strict claim ownership (NO silent admin bypass!)
            enforceStrictClaimOwnership(actor, row);

            // 5. Validate status transition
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

            // 6. Acquire claim atomically if unclaimed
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

            // 7. Business mutations (each followed by test-only failure injection point)
            updateApplicationRow(conn, row.id(), targetStatus, externalPortalReference,
                    additionalInfoRequest, clearAdditionalInfo);
            maybeFail(FailureStage.AFTER_APP_UPDATE);

            updateOperationStatus(conn, row.serviceOperationId(), DomainStatuses.mapToOperationStatus(targetStatus));
            maybeFail(FailureStage.AFTER_OP_UPDATE);

            recalculateParentRequest(conn, row.serviceRequestId());
            maybeFail(FailureStage.AFTER_PARENT_AGGREGATION);

            String changeSource = isAdmin ? "ADMIN" : "OPERATOR";
            insertHistory(conn, row.id(), row.status().name(), targetStatus.name(),
                    actor.userId(), changeSource, remarks, internalRemarks,
                    externalPortalReference != null && !externalPortalReference.isBlank()
                            ? Map.of("externalPortalReference", externalPortalReference) : Map.of());
            maybeFail(FailureStage.AFTER_HISTORY_INSERT);

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    eventType, changeSource, actor.userId(),
                    Map.of("from", row.status().name(), "to", targetStatus.name(), "serviceCode", row.serviceCode()));
            maybeFail(FailureStage.AFTER_EVENT_INSERT);

            Map<String, Object> auditMeta = new LinkedHashMap<>();
            auditMeta.put("serviceCode", row.serviceCode());
            auditMeta.put("from", row.status().name());
            auditMeta.put("to", targetStatus.name());
            if (extraAuditMeta != null) auditMeta.putAll(extraAuditMeta);
            insertAudit(conn, actor.userId(), auditAction, "APPLICATION", row.id(), "SUCCESS", auditMeta);
            maybeFail(FailureStage.AFTER_AUDIT_INSERT);

            // Phase 7.1: Transactional citizen notification inside the SAME connection & transaction
            if (targetStatus == ApplicationStatus.ADDITIONAL_INFO_REQUIRED
                    || targetStatus == ApplicationStatus.APPROVED
                    || targetStatus == ApplicationStatus.REJECTED) {
                String safeMsg = buildSafeCitizenNotificationMessage(row.serviceCode(), row.applicationReference(), targetStatus, additionalInfoRequest, remarks);
                String idempotencyKey = row.id() + ":" + targetStatus.name() + ":" + row.version();
                NotificationRepository.insertInTransaction(conn, row.citizenId(), row.id(),
                        row.serviceCode(), targetStatus.name(), safeMsg, idempotencyKey);
                maybeFail(FailureStage.AFTER_NOTIFICATION_INSERT);
            }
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
            updateApplicationRow(conn, row.id(), ApplicationStatus.UNDER_VERIFICATION, null, null, true);
            maybeFail(FailureStage.AFTER_APP_UPDATE);

            updateOperationStatus(conn, row.serviceOperationId(), OperationStatus.UNDER_VERIFICATION);
            maybeFail(FailureStage.AFTER_OP_UPDATE);

            recalculateParentRequest(conn, row.serviceRequestId());
            maybeFail(FailureStage.AFTER_PARENT_AGGREGATION);

            insertHistory(conn, row.id(), row.status().name(), ApplicationStatus.UNDER_VERIFICATION.name(),
                    citizen.userId(), "CITIZEN",
                    "Citizen provided requested information: " + responseText, null, Map.of());
            maybeFail(FailureStage.AFTER_HISTORY_INSERT);

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    "STATUS_UPDATED", "CITIZEN", citizen.userId(),
                    Map.of("from", row.status().name(), "to", ApplicationStatus.UNDER_VERIFICATION.name(), "serviceCode", row.serviceCode()));
            maybeFail(FailureStage.AFTER_EVENT_INSERT);

            insertAudit(conn, citizen.userId(), "CITIZEN_INFO_PROVIDED", "APPLICATION", row.id(), "SUCCESS",
                    Map.of("serviceCode", row.serviceCode(), "preservedOwner",
                            row.assignedOperatorId() != null ? row.assignedOperatorId() : "UNCLAIMED"));
            maybeFail(FailureStage.AFTER_AUDIT_INSERT);
            return null;
        });
    }

    public void executeAdminReassign(String applicationId, AuthPrincipal admin, String newOperatorId, String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BadRequestException("A reason is required for administrator claim override/reassignment.");
        }
        runInTransaction(conn -> {
            // 1. Lock application row
            LockedAppRow row = lockApplication(conn, applicationId);

            String normalizedNew = (newOperatorId == null || newOperatorId.isBlank()) ? null : newOperatorId.trim();

            // 2. Canonical lock order: when locking two user_accounts rows (admin + target),
            //    always lock in lexicographical citizen_id order to prevent AB/BA deadlocks.
            LockedAccount adminAcc;
            LockedAccount targetAcc = null;
            if (normalizedNew != null && !normalizedNew.equals(admin.userId())) {
                if (admin.userId().compareTo(normalizedNew) <= 0) {
                    adminAcc = lockAndLoadAccount(conn, admin.userId());
                    targetAcc = lockAndLoadAccount(conn, normalizedNew);
                } else {
                    targetAcc = lockAndLoadAccount(conn, normalizedNew);
                    adminAcc = lockAndLoadAccount(conn, admin.userId());
                }
            } else {
                adminAcc = lockAndLoadAccount(conn, admin.userId());
            }

            if (adminAcc == null || !"ACTIVE".equalsIgnoreCase(adminAcc.status()) || !adminAcc.roles().contains("ADMIN")) {
                throw new ForbiddenException("Active ADMIN role required for reassignment.");
            }

            // 3. Validate target INSIDE transaction (unless unassign or explicit admin self-takeover)
            if (normalizedNew != null && !normalizedNew.equals(admin.userId())) {
                if (targetAcc == null) {
                    throw new NotFoundException("Target operator account not found: " + normalizedNew);
                }
                if (!"ACTIVE".equalsIgnoreCase(targetAcc.status())) {
                    throw new BadRequestException("Target operator account is not active (status=" + targetAcc.status() + ").");
                }
                if (!targetAcc.roles().contains("OPERATOR")) {
                    throw new BadRequestException("Target user must hold the OPERATOR platform role.");
                }
                verifyActiveAssignmentAndPermission(conn, normalizedNew, row.serviceCode(), Set.of("VIEW_APPLICATIONS"));
            }

            String previousOwner = row.assignedOperatorId();
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE application_records SET assigned_operator_id = ?, last_updated_at = NOW(), updated_at = NOW(), version = version + 1 WHERE id = ?")) {
                if (normalizedNew == null) ps.setNull(1, Types.VARCHAR); else ps.setString(1, normalizedNew);
                ps.setString(2, row.id());
                ps.executeUpdate();
            }
            maybeFail(FailureStage.AFTER_APP_UPDATE);

            String desc = "Admin reassigned claim from "
                    + (previousOwner != null ? previousOwner : "UNCLAIMED")
                    + " to " + (normalizedNew != null ? normalizedNew : "UNCLAIMED")
                    + ". Reason: " + reason.trim();

            insertHistory(conn, row.id(), row.status().name(), row.status().name(),
                    admin.userId(), "ADMIN", desc, null,
                    Map.of("action", "ADMIN_CLAIM_OVERRIDE",
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED"));
            maybeFail(FailureStage.AFTER_HISTORY_INSERT);

            insertEvent(conn, row.serviceRequestId(), row.serviceOperationId(), row.id(),
                    "ADMIN_CLAIM_OVERRIDE", "ADMIN", admin.userId(),
                    Map.of("serviceCode", row.serviceCode(),
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED"));
            maybeFail(FailureStage.AFTER_EVENT_INSERT);

            insertAudit(conn, admin.userId(), "ADMIN_CLAIM_OVERRIDE", "APPLICATION", row.id(), "SUCCESS",
                    Map.of("serviceCode", row.serviceCode(),
                            "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                            "newOperatorId", normalizedNew != null ? normalizedNew : "UNCLAIMED",
                            "reason", reason.trim()));
            maybeFail(FailureStage.AFTER_AUDIT_INSERT);
            return null;
        });
    }

    /**
     * Persists a claim-conflict audit event outside the rolled-back transaction.
     * Logs prominently at ERROR level if persistence fails (never silently swallowed).
     */
    public void recordClaimConflictAudit(String actorId, String applicationId, String serviceCode, String action, String currentOwner) {
        try {
            db.writeAuditLog(actorId, "OPERATOR_CLAIM_CONFLICT", "APPLICATION", applicationId, "CONFLICT",
                    Map.of("serviceCode", serviceCode, "action", action,
                            "currentOwner", currentOwner != null ? currentOwner : "OTHER"));
        } catch (Exception e) {
            log.error("CRITICAL: Failed to persist OPERATOR_CLAIM_CONFLICT audit log for actor={} app={} service={} action={}: {}",
                    actorId, applicationId, serviceCode, action, e.getMessage(), e);
        }
    }

    // ==================== PRIVATE TRANSACTIONAL HELPERS ====================

    private void enforceStrictClaimOwnership(AuthPrincipal actor, LockedAppRow row) {
        if (row.assignedOperatorId() != null && !row.assignedOperatorId().equals(actor.userId())) {
            throw new ClaimConflictException(
                    "This application is already claimed by " + row.assignedOperatorId()
                            + ". An administrator must explicitly reassign or take over the claim with a reason before making changes.",
                    row.assignedOperatorId(),
                    row.serviceCode());
        }
    }

    private LockedAccount lockAndLoadAccount(Connection conn, String userId) throws SQLException {
        String status;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT citizen_id, account_status FROM user_accounts WHERE citizen_id = ? FOR UPDATE")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                status = rs.getString("account_status");
            }
        }
        Set<String> roles = new LinkedHashSet<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT r.name FROM user_roles ur JOIN roles r ON r.id = ur.role_id WHERE ur.user_id = ?")) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) roles.add(rs.getString("name").toUpperCase());
            }
        }
        return new LockedAccount(userId, status, roles);
    }

    private void verifyActiveAssignmentAndPermission(Connection conn, String operatorId, String serviceCode,
                                                     Set<String> requiredAnyPermissions) throws SQLException {
        String sql = """
                SELECT permissions FROM operator_service_assignments
                WHERE operator_id = ? AND service_code = ? AND active = TRUE
                FOR UPDATE
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operatorId);
            ps.setString(2, serviceCode);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new ForbiddenException("No active service assignment for operator " + operatorId + " on " + serviceCode + ".");
                }
                if (requiredAnyPermissions != null && !requiredAnyPermissions.isEmpty()) {
                    String csv = rs.getString("permissions");
                    Set<String> granted = new HashSet<>();
                    if (csv != null && !csv.isBlank()) {
                        for (String p : csv.split(",")) {
                            if (!p.trim().isEmpty()) granted.add(p.trim().toUpperCase());
                        }
                    }
                    boolean ok = requiredAnyPermissions.stream().anyMatch(granted::contains);
                    if (!ok) {
                        throw new ForbiddenException("Missing required permission " + requiredAnyPermissions + " for " + serviceCode + ".");
                    }
                }
            }
        }
    }

    private LockedAppRow lockApplication(Connection conn, String applicationId) throws SQLException {
        String sql = """
                SELECT ar.id, ar.application_reference, ar.service_operation_id,
                       so.service_request_id, sr.citizen_id, ar.service_code,
                       ar.application_status, ar.assigned_operator_id, ar.version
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
                        rs.getString("assigned_operator_id"),
                        rs.getInt("version")
                );
            }
        }
    }

    private String buildSafeCitizenNotificationMessage(String serviceCode, String appRef,
                                                       ApplicationStatus status, String additionalInfo, String remarks) {
        return switch (status) {
            case ADDITIONAL_INFO_REQUIRED -> {
                String info = (additionalInfo != null && !additionalInfo.isBlank()) ? additionalInfo.trim() : "Please provide the requested supporting details.";
                yield serviceCode + " application " + appRef + " requires additional information: " + info;
            }
            case APPROVED -> serviceCode + " application " + appRef + " has an operator-recorded approval outcome.";
            case REJECTED -> {
                String safeReason = (remarks != null && !remarks.isBlank()) ? remarks.trim() : "Please check your application timeline for details.";
                yield serviceCode + " application " + appRef + " has an operator-recorded rejection outcome. " + safeReason;
            }
            default -> serviceCode + " application " + appRef + " status updated to " + status.name() + ".";
        };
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
