package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.DocumentMetadataDto;
import ai.samanvay.common.domain.OperatorDtos.*;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.stereotype.Repository;

import java.sql.*;
import java.time.Instant;
import java.util.*;

/**
 * Persistence layer for service-specific operator assignments and filtered operator queues.
 * Platform roles remain strictly CITIZEN, OPERATOR, ADMIN; service access is derived ONLY
 * from active rows in operator_service_assignments.
 */
@Repository
public class OperatorAssignmentRepository {

    private final SamanvayDatabaseService db;
    private final DomainDataRepository domainRepo;

    public OperatorAssignmentRepository(SamanvayDatabaseService db, DomainDataRepository domainRepo) {
        this.db = db;
        this.domainRepo = domainRepo;
    }

    public List<OperatorSummaryDto> listOperators() {
        List<OperatorSummaryDto> out = new ArrayList<>();
        String sql = """
                SELECT DISTINCT u.citizen_id, u.name, u.email, u.phone, u.account_status
                FROM user_accounts u
                JOIN user_roles ur ON ur.user_id = u.citizen_id
                JOIN roles r ON r.id = ur.role_id
                WHERE r.name = 'OPERATOR'
                ORDER BY u.email
                """;
        try (Connection conn = db.openConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String opId = rs.getString("citizen_id");
                out.add(new OperatorSummaryDto(
                        opId,
                        rs.getString("name"),
                        rs.getString("email"),
                        rs.getString("phone"),
                        rs.getString("account_status"),
                        listAssignments(opId, null, false)
                ));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list operators: " + e.getMessage(), e);
        }
        return out;
    }

    public List<OperatorAssignmentDto> listAssignments(String operatorId, String serviceCode, boolean activeOnly) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.id, a.operator_id, u.name AS operator_name, u.email AS operator_email,
                       a.service_code, a.permissions, a.active, a.assigned_by,
                       a.assigned_at, a.deactivated_at, a.updated_at
                FROM operator_service_assignments a
                JOIN user_accounts u ON u.citizen_id = a.operator_id
                WHERE 1=1
                """);
        List<Object> params = new ArrayList<>();
        if (operatorId != null && !operatorId.isBlank()) {
            sql.append(" AND a.operator_id = ?");
            params.add(operatorId.trim());
        }
        if (serviceCode != null && !serviceCode.isBlank()) {
            sql.append(" AND a.service_code = ?");
            params.add(serviceCode.trim().toUpperCase());
        }
        if (activeOnly) {
            sql.append(" AND a.active = TRUE");
        }
        sql.append(" ORDER BY a.active DESC, a.service_code ASC, a.assigned_at DESC");

        List<OperatorAssignmentDto> out = new ArrayList<>();
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapAssignment(rs));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list operator assignments: " + e.getMessage(), e);
        }
        return out;
    }

    public OperatorAssignmentDto findAssignmentById(String id) {
        String sql = """
                SELECT a.id, a.operator_id, u.name AS operator_name, u.email AS operator_email,
                       a.service_code, a.permissions, a.active, a.assigned_by,
                       a.assigned_at, a.deactivated_at, a.updated_at
                FROM operator_service_assignments a
                JOIN user_accounts u ON u.citizen_id = a.operator_id
                WHERE a.id = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapAssignment(rs) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find assignment: " + e.getMessage(), e);
        }
    }

    public OperatorAssignmentDto findActiveAssignment(String operatorId, String serviceCode) {
        List<OperatorAssignmentDto> list = listAssignments(operatorId, serviceCode, true);
        return list.isEmpty() ? null : list.get(0);
    }

    public Set<String> getAssignedServiceCodes(String operatorId) {
        Set<String> codes = new LinkedHashSet<>();
        for (OperatorAssignmentDto a : listAssignments(operatorId, null, true)) {
            codes.add(a.serviceCode());
        }
        return codes;
    }

    public boolean hasPermission(String operatorId, String serviceCode, String permission) {
        OperatorAssignmentDto a = findActiveAssignment(operatorId, serviceCode);
        return a != null && a.permissions().contains(permission);
    }

    public OperatorAssignmentDto createAssignment(String operatorId, String serviceCode, List<String> permissions, String assignedBy) {
        String id = "ASG-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String permsCsv = String.join(",", permissions);
        String sql = """
                INSERT INTO operator_service_assignments (id, operator_id, service_code, permissions, active, assigned_by, assigned_at, updated_at)
                VALUES (?, ?, ?, ?, TRUE, ?, NOW(), NOW())
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, operatorId);
            ps.setString(3, serviceCode.toUpperCase());
            ps.setString(4, permsCsv);
            ps.setString(5, assignedBy);
            ps.executeUpdate();
        } catch (SQLException e) {
            if ("23505".equals(e.getSQLState())) {
                throw new IllegalStateException("An active assignment already exists for this operator and service (" + serviceCode + ").");
            }
            throw new RuntimeException("Failed to create operator assignment: " + e.getMessage(), e);
        }
        return findAssignmentById(id);
    }

    public OperatorAssignmentDto updateAssignment(String id, List<String> permissions, Boolean active) {
        // Canonical lock order: lock user_accounts BEFORE operator_service_assignments so deactivation /
        // permission removal strictly serializes with OperatorTransactionalService without deadlocks.
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                String operatorId = null;
                try (PreparedStatement find = conn.prepareStatement("SELECT operator_id FROM operator_service_assignments WHERE id = ?")) {
                    find.setString(1, id);
                    try (ResultSet rs = find.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return null;
                        }
                        operatorId = rs.getString("operator_id");
                    }
                }
                try (PreparedStatement lockUser = conn.prepareStatement("SELECT citizen_id FROM user_accounts WHERE citizen_id = ? FOR UPDATE")) {
                    lockUser.setString(1, operatorId);
                    lockUser.executeQuery();
                }
                try (PreparedStatement lockAsg = conn.prepareStatement("SELECT id FROM operator_service_assignments WHERE id = ? FOR UPDATE")) {
                    lockAsg.setString(1, id);
                    try (ResultSet rs = lockAsg.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return null;
                        }
                    }
                }
                String sql = """
                        UPDATE operator_service_assignments
                        SET permissions = COALESCE(?, permissions),
                            active = COALESCE(?, active),
                            deactivated_at = CASE WHEN ? = FALSE THEN NOW() WHEN ? = TRUE THEN NULL ELSE deactivated_at END,
                            updated_at = NOW()
                        WHERE id = ?
                        """;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    if (permissions != null) ps.setString(1, String.join(",", permissions)); else ps.setNull(1, Types.VARCHAR);
                    if (active != null) ps.setBoolean(2, active); else ps.setNull(2, Types.BOOLEAN);
                    if (active != null) ps.setBoolean(3, active); else ps.setNull(3, Types.BOOLEAN);
                    if (active != null) ps.setBoolean(4, active); else ps.setNull(4, Types.BOOLEAN);
                    ps.setString(5, id);
                    if (ps.executeUpdate() == 0) {
                        conn.rollback();
                        return null;
                    }
                }
                conn.commit();
            } catch (SQLException e) {
                try { conn.rollback(); } catch (SQLException ignored) {}
                if ("23505".equals(e.getSQLState())) {
                    throw new IllegalStateException("Cannot reactivate assignment: another active assignment already exists for this operator and service.");
                }
                throw e;
            } finally {
                try { conn.setAutoCommit(true); } catch (SQLException ignored) {}
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update assignment: " + e.getMessage(), e);
        }
        return findAssignmentById(id);
    }

    public List<OperatorApplicationDto> listApplicationsForServices(
            Set<String> allowedServices,
            String filterServiceCode,
            String filterStatus,
            String search,
            String fromDate,
            String toDate) {
        if (allowedServices == null || allowedServices.isEmpty()) {
            return List.of();
        }
        List<String> targetServices = new ArrayList<>();
        if (filterServiceCode != null && !filterServiceCode.isBlank()) {
            String sc = filterServiceCode.trim().toUpperCase();
            if (!allowedServices.contains(sc)) return List.of();
            targetServices.add(sc);
        } else {
            targetServices.addAll(allowedServices);
        }

        String placeholders = String.join(",", Collections.nCopies(targetServices.size(), "?"));
        StringBuilder sql = new StringBuilder("""
                SELECT ar.id, ar.application_reference, ar.service_operation_id,
                       so.service_request_id, sr.request_reference, sr.citizen_id,
                       u.name AS citizen_name, u.email AS citizen_email,
                       ar.service_code, so.operation_type, ar.application_status,
                       ar.external_portal_reference, ar.assigned_operator_id,
                       op.name AS assigned_operator_name, ar.additional_info_request,
                       ar.submitted_at, ar.last_updated_at, ar.decision_at,
                       ar.created_at, ar.version
                FROM application_records ar
                JOIN service_operations so ON so.id = ar.service_operation_id
                JOIN service_requests sr ON sr.id = so.service_request_id
                JOIN user_accounts u ON u.citizen_id = sr.citizen_id
                LEFT JOIN user_accounts op ON op.citizen_id = ar.assigned_operator_id
                WHERE ar.service_code IN (""" + placeholders + ")");

        List<Object> params = new ArrayList<>(targetServices);
        if (filterStatus != null && !filterStatus.isBlank()) {
            sql.append(" AND ar.application_status = ?");
            params.add(filterStatus.trim().toUpperCase());
        }
        if (search != null && !search.isBlank()) {
            sql.append(" AND (LOWER(ar.application_reference) LIKE ? OR LOWER(sr.request_reference) LIKE ? OR LOWER(u.name) LIKE ?)");
            String like = "%" + search.trim().toLowerCase() + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
        if (fromDate != null && !fromDate.isBlank()) {
            sql.append(" AND ar.created_at >= ?::timestamp");
            params.add(fromDate.trim());
        }
        if (toDate != null && !toDate.isBlank()) {
            sql.append(" AND ar.created_at <= (?::date + INTERVAL '1 day')");
            params.add(toDate.trim());
        }
        sql.append(" ORDER BY ar.last_updated_at DESC");

        List<OperatorApplicationDto> out = new ArrayList<>();
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql.toString())) {
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapOperatorApplication(rs));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list operator applications: " + e.getMessage(), e);
        }
        return out;
    }

    public OperatorApplicationDto findOperatorApplicationById(String applicationId) {
        String sql = """
                SELECT ar.id, ar.application_reference, ar.service_operation_id,
                       so.service_request_id, sr.request_reference, sr.citizen_id,
                       u.name AS citizen_name, u.email AS citizen_email,
                       ar.service_code, so.operation_type, ar.application_status,
                       ar.external_portal_reference, ar.assigned_operator_id,
                       op.name AS assigned_operator_name, ar.additional_info_request,
                       ar.submitted_at, ar.last_updated_at, ar.decision_at,
                       ar.created_at, ar.version
                FROM application_records ar
                JOIN service_operations so ON so.id = ar.service_operation_id
                JOIN service_requests sr ON sr.id = so.service_request_id
                JOIN user_accounts u ON u.citizen_id = sr.citizen_id
                LEFT JOIN user_accounts op ON op.citizen_id = ar.assigned_operator_id
                WHERE ar.id = ? OR ar.application_reference = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, applicationId);
            ps.setString(2, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapOperatorApplication(rs) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load operator application: " + e.getMessage(), e);
        }
    }

    /**
     * Atomically claims an application for an operator to prevent conflicting simultaneous claims.
     */
    public boolean claimApplication(String applicationId, String operatorId) {
        String sql = """
                UPDATE application_records
                SET assigned_operator_id = ?, last_updated_at = NOW(), updated_at = NOW(), version = version + 1
                WHERE id = ? AND (assigned_operator_id IS NULL OR assigned_operator_id = ?)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operatorId);
            ps.setString(2, applicationId);
            ps.setString(3, operatorId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to claim application: " + e.getMessage(), e);
        }
    }

    /**
     * Explicit administrator override / reassignment (must always be accompanied by audit + history).
     */
    public boolean forceReassignApplication(String applicationId, String operatorId) {
        String sql = """
                UPDATE application_records
                SET assigned_operator_id = ?, last_updated_at = NOW(), updated_at = NOW(), version = version + 1
                WHERE id = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            if (operatorId == null || operatorId.isBlank()) {
                ps.setNull(1, Types.VARCHAR);
            } else {
                ps.setString(1, operatorId.trim());
            }
            ps.setString(2, applicationId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to reassign application: " + e.getMessage(), e);
        }
    }

    public void setAdditionalInfoRequest(String applicationId, String message) {
        String sql = "UPDATE application_records SET additional_info_request = ?, last_updated_at = NOW(), updated_at = NOW() WHERE id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            if (message == null || message.isBlank()) ps.setNull(1, Types.VARCHAR); else ps.setString(1, message.trim());
            ps.setString(2, applicationId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update additional info request: " + e.getMessage(), e);
        }
    }

    private OperatorAssignmentDto mapAssignment(ResultSet rs) throws SQLException {
        String csv = rs.getString("permissions");
        List<String> perms = (csv == null || csv.isBlank())
                ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return new OperatorAssignmentDto(
                rs.getString("id"),
                rs.getString("operator_id"),
                rs.getString("operator_name"),
                rs.getString("operator_email"),
                rs.getString("service_code"),
                perms,
                rs.getBoolean("active"),
                rs.getString("assigned_by"),
                ts(rs.getTimestamp("assigned_at")),
                ts(rs.getTimestamp("deactivated_at")),
                ts(rs.getTimestamp("updated_at"))
        );
    }

    private OperatorApplicationDto mapOperatorApplication(ResultSet rs) throws SQLException {
        String appId = rs.getString("id");
        List<DocumentMetadataDto> docs = List.of();
        try {
            var full = domainRepo.findApplicationById(appId);
            if (full != null && full.documents() != null) docs = full.documents();
        } catch (Exception ignored) {}
        return new OperatorApplicationDto(
                appId,
                rs.getString("application_reference"),
                rs.getString("service_operation_id"),
                rs.getString("service_request_id"),
                rs.getString("request_reference"),
                rs.getString("citizen_id"),
                rs.getString("citizen_name"),
                rs.getString("citizen_email"),
                rs.getString("service_code"),
                rs.getString("operation_type"),
                rs.getString("application_status"),
                rs.getString("external_portal_reference"),
                rs.getString("assigned_operator_id"),
                rs.getString("assigned_operator_name"),
                rs.getString("additional_info_request"),
                ts(rs.getTimestamp("submitted_at")),
                ts(rs.getTimestamp("last_updated_at")),
                ts(rs.getTimestamp("decision_at")),
                ts(rs.getTimestamp("created_at")),
                rs.getInt("version"),
                docs
        );
    }

    private String ts(Timestamp t) {
        return t != null ? t.toInstant().toString() : null;
    }
}
