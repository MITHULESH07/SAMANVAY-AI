package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.*;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.DomainStatuses.OperationStatus;
import ai.samanvay.common.domain.DomainStatuses.RequestStatus;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Repository;

import java.sql.*;
import java.util.*;

/**
 * Normalized PostgreSQL repository for Module 2 domain entities:
 * CitizenProfile, CitizenAddress, CitizenIdentityRecord, ServiceRequest,
 * ServiceOperation, ApplicationRecord, ApplicationStatusHistory,
 * DocumentMetadata, ApplicationDocument, ConsentRecord, and ApplicationExecutionEvent.
 */
@Repository
public class DomainDataRepository {

    private final SamanvayDatabaseService db;
    private final ObjectMapper objectMapper;

    public DomainDataRepository(SamanvayDatabaseService db, ObjectMapper objectMapper) {
        this.db = db;
        this.objectMapper = objectMapper;
    }

    // ==================== CITIZEN PROFILE & ADDRESSES ====================

    public CitizenProfileDto findProfileByUserId(String userId) {
        String sql = "SELECT id, user_id, full_name, date_of_birth, email, phone, profile_completion_status, created_at, updated_at, version FROM citizen_profiles WHERE user_id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String profileId = rs.getString("id");
                return new CitizenProfileDto(
                        profileId,
                        rs.getString("user_id"),
                        rs.getString("full_name"),
                        rs.getString("date_of_birth"),
                        rs.getString("email"),
                        rs.getString("phone"),
                        rs.getString("profile_completion_status"),
                        ts(rs.getTimestamp("created_at")),
                        ts(rs.getTimestamp("updated_at")),
                        rs.getInt("version"),
                        listAddresses(profileId),
                        listIdentityRecords(userId)
                );
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load citizen profile: " + e.getMessage(), e);
        }
    }

    public CitizenProfileDto upsertProfile(String userId, String fullName, String dateOfBirth, String email, String phone, String completionStatus) {
        String id = "PRF-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = """
                INSERT INTO citizen_profiles (id, user_id, full_name, date_of_birth, email, phone, profile_completion_status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, NOW(), NOW(), 1)
                ON CONFLICT (user_id) DO UPDATE SET
                    full_name = EXCLUDED.full_name,
                    date_of_birth = COALESCE(EXCLUDED.date_of_birth, citizen_profiles.date_of_birth),
                    email = EXCLUDED.email,
                    phone = COALESCE(EXCLUDED.phone, citizen_profiles.phone),
                    profile_completion_status = EXCLUDED.profile_completion_status,
                    updated_at = NOW(),
                    version = citizen_profiles.version + 1
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, userId);
            ps.setString(3, fullName);
            ps.setString(4, blankToNull(dateOfBirth));
            ps.setString(5, email);
            ps.setString(6, blankToNull(phone));
            ps.setString(7, completionStatus);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to upsert citizen profile: " + e.getMessage(), e);
        }
        return findProfileByUserId(userId);
    }

    public CitizenAddressDto addAddress(String profileId, String addressLine, String city, String district,
                                        String state, String postalCode, String country, String addressType) {
        return addAddress(profileId, addressLine, city, district, state, postalCode, country, addressType, false);
    }

    public CitizenAddressDto addAddress(String profileId, String addressLine, String city, String district,
                                        String state, String postalCode, String country, String addressType, boolean isPrimary) {
        String id = "ADR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String insertSql = """
                INSERT INTO citizen_addresses (id, citizen_profile_id, address_line, city, district, state, postal_code, country, address_type, is_primary, verification_status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNVERIFIED', NOW(), NOW())
                """;
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                if (isPrimary) {
                    try (PreparedStatement clr = conn.prepareStatement("UPDATE citizen_addresses SET is_primary = FALSE WHERE citizen_profile_id = ?")) {
                        clr.setString(1, profileId);
                        clr.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    ps.setString(1, id);
                    ps.setString(2, profileId);
                    ps.setString(3, addressLine);
                    ps.setString(4, city);
                    ps.setString(5, blankToNull(district));
                    ps.setString(6, state);
                    ps.setString(7, postalCode);
                    ps.setString(8, (country == null || country.isBlank()) ? "India" : country);
                    ps.setString(9, (addressType == null || addressType.isBlank()) ? "CURRENT" : addressType.toUpperCase());
                    ps.setBoolean(10, isPrimary);
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to add citizen address: " + e.getMessage(), e);
        }
        return findAddressById(id);
    }

    public CitizenAddressDto findAddressById(String addressId) {
        String sql = "SELECT id, citizen_profile_id, address_line, city, district, state, postal_code, country, address_type, is_primary, verification_status, created_at, updated_at FROM citizen_addresses WHERE id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, addressId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return mapAddressRow(rs);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load citizen address: " + e.getMessage(), e);
        }
    }

    public CitizenAddressDto updateAddress(String addressId, String profileId, String addressLine, String city,
                                           String district, String state, String postalCode, String country,
                                           String addressType, Boolean isPrimary) {
        boolean makePrimary = Boolean.TRUE.equals(isPrimary);
        String sql = """
                UPDATE citizen_addresses
                SET address_line = ?, city = ?, district = ?, state = ?, postal_code = ?, country = ?,
                    address_type = ?, is_primary = COALESCE(?, is_primary), updated_at = NOW()
                WHERE id = ? AND citizen_profile_id = ?
                """;
        try (Connection conn = db.openConnection()) {
            conn.setAutoCommit(false);
            try {
                if (makePrimary) {
                    try (PreparedStatement clr = conn.prepareStatement("UPDATE citizen_addresses SET is_primary = FALSE WHERE citizen_profile_id = ?")) {
                        clr.setString(1, profileId);
                        clr.executeUpdate();
                    }
                }
                int updated;
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    ps.setString(1, addressLine);
                    ps.setString(2, city);
                    ps.setString(3, blankToNull(district));
                    ps.setString(4, state);
                    ps.setString(5, postalCode);
                    ps.setString(6, (country == null || country.isBlank()) ? "India" : country);
                    ps.setString(7, (addressType == null || addressType.isBlank()) ? "CURRENT" : addressType.toUpperCase());
                    if (isPrimary == null) ps.setNull(8, Types.BOOLEAN); else ps.setBoolean(8, isPrimary);
                    ps.setString(9, addressId);
                    ps.setString(10, profileId);
                    updated = ps.executeUpdate();
                }
                conn.commit();
                if (updated == 0) return null;
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            } finally {
                conn.setAutoCommit(true);
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update citizen address: " + e.getMessage(), e);
        }
        return findAddressById(addressId);
    }

    public boolean deleteAddress(String addressId, String profileId) {
        String sql = "DELETE FROM citizen_addresses WHERE id = ? AND citizen_profile_id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, addressId);
            ps.setString(2, profileId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to delete citizen address: " + e.getMessage(), e);
        }
    }

    public List<CitizenAddressDto> listAddresses(String profileId) {
        List<CitizenAddressDto> out = new ArrayList<>();
        String sql = "SELECT id, citizen_profile_id, address_line, city, district, state, postal_code, country, address_type, is_primary, verification_status, created_at, updated_at FROM citizen_addresses WHERE citizen_profile_id = ? ORDER BY is_primary DESC, updated_at DESC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, profileId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapAddressRow(rs));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list citizen addresses: " + e.getMessage(), e);
        }
        return out;
    }

    private CitizenAddressDto mapAddressRow(ResultSet rs) throws SQLException {
        return new CitizenAddressDto(
                rs.getString("id"), rs.getString("citizen_profile_id"),
                rs.getString("address_line"), rs.getString("city"),
                rs.getString("district"), rs.getString("state"),
                rs.getString("postal_code"), rs.getString("country"),
                rs.getString("address_type"), rs.getBoolean("is_primary"),
                rs.getString("verification_status"),
                ts(rs.getTimestamp("created_at")), ts(rs.getTimestamp("updated_at"))
        );
    }

    public List<IdentityRecordDto> listIdentityRecords(String citizenId) {
        List<IdentityRecordDto> out = new ArrayList<>();
        String sql = "SELECT id, citizen_id, identity_type, masked_identifier, verification_state, issuing_service, created_at, updated_at FROM citizen_identity_records WHERE citizen_id = ? ORDER BY identity_type";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new IdentityRecordDto(
                            rs.getString("id"), rs.getString("citizen_id"),
                            rs.getString("identity_type"), rs.getString("masked_identifier"),
                            rs.getString("verification_state"), rs.getString("issuing_service"),
                            ts(rs.getTimestamp("created_at")), ts(rs.getTimestamp("updated_at"))
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list identity records: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== SERVICE REQUESTS & OPERATIONS ====================

    public ServiceRequestDto createRequest(String citizenId, String requestType, String description, String source) {
        String id = "REQ-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String ref = "SR-" + (System.currentTimeMillis() % 1000000) + "-" + id.substring(4, 8);
        String sql = """
                INSERT INTO service_requests (id, request_reference, citizen_id, request_type, description, source, overall_status, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, ?, 'CREATED', NOW(), NOW(), 1)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, ref);
            ps.setString(3, citizenId);
            ps.setString(4, requestType);
            ps.setString(5, description);
            ps.setString(6, normalizeSource(source));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create service request: " + e.getMessage(), e);
        }
        return findRequestById(id, true);
    }

    public ServiceOperationDto createOperation(String requestId, String serviceCode, String operationType, Object requestedData) {
        String id = "OPR-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String ref = "OP-" + serviceCode.toUpperCase() + "-" + id.substring(4, 8);
        String sql = """
                INSERT INTO service_operations (id, operation_reference, service_request_id, service_code, operation_type, operation_status, requested_data, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, 'CREATED', ?, NOW(), NOW(), 1)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, ref);
            ps.setString(3, requestId);
            ps.setString(4, serviceCode.toUpperCase());
            ps.setString(5, operationType.toUpperCase());
            ps.setString(6, toJson(requestedData));
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create service operation: " + e.getMessage(), e);
        }
        return findOperationById(id);
    }

    public ApplicationRecordDto createApplication(String operationId, String serviceCode, ApplicationStatus status) {
        String id = "APP-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String ref = "AP-" + serviceCode.toUpperCase() + "-" + id.substring(4, 8);
        String sql = """
                INSERT INTO application_records (id, application_reference, service_operation_id, service_code, application_status, last_updated_at, created_at, updated_at, version)
                VALUES (?, ?, ?, ?, ?, NOW(), NOW(), NOW(), 1)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, ref);
            ps.setString(3, operationId);
            ps.setString(4, serviceCode.toUpperCase());
            ps.setString(5, status.name());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to create application record: " + e.getMessage(), e);
        }
        return findApplicationById(id);
    }

    public ServiceRequestDto findRequestById(String requestId, boolean includeOperations) {
        String sql = "SELECT id, request_reference, citizen_id, request_type, description, source, overall_status, created_at, updated_at, completed_at, version FROM service_requests WHERE id = ? OR request_reference = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            ps.setString(2, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String id = rs.getString("id");
                return new ServiceRequestDto(
                        id, rs.getString("request_reference"), rs.getString("citizen_id"),
                        rs.getString("request_type"), rs.getString("description"),
                        rs.getString("source"), rs.getString("overall_status"),
                        ts(rs.getTimestamp("created_at")), ts(rs.getTimestamp("updated_at")),
                        ts(rs.getTimestamp("completed_at")), rs.getInt("version"),
                        includeOperations ? listOperationsByRequest(id) : List.of()
                );
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find service request: " + e.getMessage(), e);
        }
    }

    public List<ServiceRequestDto> listRequestsByCitizen(String citizenId) {
        List<ServiceRequestDto> out = new ArrayList<>();
        String sql = citizenId == null
                ? "SELECT id FROM service_requests ORDER BY created_at DESC LIMIT 200"
                : "SELECT id FROM service_requests WHERE citizen_id = ? ORDER BY created_at DESC LIMIT 200";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            if (citizenId != null) ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ServiceRequestDto dto = findRequestById(rs.getString("id"), true);
                    if (dto != null) out.add(dto);
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list service requests: " + e.getMessage(), e);
        }
        return out;
    }

    public List<ServiceOperationDto> listOperationsByRequest(String requestId) {
        List<ServiceOperationDto> out = new ArrayList<>();
        String sql = "SELECT id, operation_reference, service_request_id, service_code, operation_type, operation_status, requested_data, validated_data, created_at, updated_at, completed_at, version FROM service_operations WHERE service_request_id = ? ORDER BY created_at ASC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String opId = rs.getString("id");
                    out.add(new ServiceOperationDto(
                            opId, rs.getString("operation_reference"), rs.getString("service_request_id"),
                            rs.getString("service_code"), rs.getString("operation_type"),
                            rs.getString("operation_status"), rs.getString("requested_data"),
                            rs.getString("validated_data"), ts(rs.getTimestamp("created_at")),
                            ts(rs.getTimestamp("updated_at")), ts(rs.getTimestamp("completed_at")),
                            rs.getInt("version"), findApplicationByOperationId(opId)
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list operations: " + e.getMessage(), e);
        }
        return out;
    }

    public ServiceOperationDto findOperationById(String operationId) {
        String sql = "SELECT id, operation_reference, service_request_id, service_code, operation_type, operation_status, requested_data, validated_data, created_at, updated_at, completed_at, version FROM service_operations WHERE id = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, operationId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String opId = rs.getString("id");
                return new ServiceOperationDto(
                        opId, rs.getString("operation_reference"), rs.getString("service_request_id"),
                        rs.getString("service_code"), rs.getString("operation_type"),
                        rs.getString("operation_status"), rs.getString("requested_data"),
                        rs.getString("validated_data"), ts(rs.getTimestamp("created_at")),
                        ts(rs.getTimestamp("updated_at")), ts(rs.getTimestamp("completed_at")),
                        rs.getInt("version"), findApplicationByOperationId(opId)
                );
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find operation: " + e.getMessage(), e);
        }
    }

    // ==================== APPLICATIONS & HISTORY ====================

    public ApplicationRecordDto findApplicationByOperationId(String operationId) {
        String sql = """
                SELECT a.id, a.application_reference, a.service_operation_id, o.service_request_id, r.citizen_id,
                       a.service_code, a.external_portal_reference, a.application_status,
                       a.submitted_at, a.last_updated_at, a.decision_at, a.created_at, a.updated_at, a.version
                FROM application_records a
                JOIN service_operations o ON o.id = a.service_operation_id
                JOIN service_requests r ON r.id = o.service_request_id
                WHERE a.service_operation_id = ?
                """;
        return querySingleApplication(sql, operationId);
    }

    public ApplicationRecordDto findApplicationById(String applicationId) {
        String sql = """
                SELECT a.id, a.application_reference, a.service_operation_id, o.service_request_id, r.citizen_id,
                       a.service_code, a.external_portal_reference, a.application_status,
                       a.submitted_at, a.last_updated_at, a.decision_at, a.created_at, a.updated_at, a.version
                FROM application_records a
                JOIN service_operations o ON o.id = a.service_operation_id
                JOIN service_requests r ON r.id = o.service_request_id
                WHERE a.id = ? OR a.application_reference = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, applicationId);
            ps.setString(2, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapApplication(rs) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find application: " + e.getMessage(), e);
        }
    }

    public List<ApplicationRecordDto> listApplications(String citizenId) {
        List<ApplicationRecordDto> out = new ArrayList<>();
        String base = """
                SELECT a.id, a.application_reference, a.service_operation_id, o.service_request_id, r.citizen_id,
                       a.service_code, a.external_portal_reference, a.application_status,
                       a.submitted_at, a.last_updated_at, a.decision_at, a.created_at, a.updated_at, a.version
                FROM application_records a
                JOIN service_operations o ON o.id = a.service_operation_id
                JOIN service_requests r ON r.id = o.service_request_id
                """;
        String sql = citizenId == null
                ? base + " ORDER BY a.updated_at DESC LIMIT 300"
                : base + " WHERE r.citizen_id = ? ORDER BY a.updated_at DESC LIMIT 300";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            if (citizenId != null) ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(mapApplication(rs));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list applications: " + e.getMessage(), e);
        }
        return out;
    }

    public void updateApplicationStatus(String applicationId, ApplicationStatus newStatus, String externalPortalRef) {
        String sql = """
                UPDATE application_records
                SET application_status = ?,
                    external_portal_reference = COALESCE(?, external_portal_reference),
                    submitted_at = CASE WHEN ? = 'SUBMITTED' AND submitted_at IS NULL THEN NOW() ELSE submitted_at END,
                    decision_at = CASE WHEN ? IN ('APPROVED', 'REJECTED', 'FAILED', 'CANCELLED') THEN NOW() ELSE decision_at END,
                    last_updated_at = NOW(),
                    updated_at = NOW(),
                    version = version + 1
                WHERE id = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, newStatus.name());
            ps.setString(2, blankToNull(externalPortalRef));
            ps.setString(3, newStatus.name());
            ps.setString(4, newStatus.name());
            ps.setString(5, applicationId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update application status: " + e.getMessage(), e);
        }
    }

    public void updateOperationStatus(String operationId, OperationStatus status) {
        String sql = """
                UPDATE service_operations
                SET operation_status = ?,
                    completed_at = CASE WHEN ? IN ('APPROVED', 'REJECTED', 'FAILED', 'CANCELLED') THEN NOW() ELSE completed_at END,
                    updated_at = NOW(),
                    version = version + 1
                WHERE id = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setString(2, status.name());
            ps.setString(3, operationId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update operation status: " + e.getMessage(), e);
        }
    }

    public void updateRequestStatus(String requestId, RequestStatus status) {
        String sql = """
                UPDATE service_requests
                SET overall_status = ?,
                    completed_at = CASE WHEN ? IN ('COMPLETED', 'FAILED', 'CANCELLED') THEN NOW() ELSE NULL END,
                    updated_at = NOW(),
                    version = version + 1
                WHERE id = ?
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status.name());
            ps.setString(2, status.name());
            ps.setString(3, requestId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to update request status: " + e.getMessage(), e);
        }
    }

    public void insertStatusHistory(String applicationId, String previousStatus, String newStatus,
                                    String changedByUserId, String changeSource, String remarks,
                                    String internalRemarks, Map<String, Object> metadata) {
        String id = "HST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = """
                INSERT INTO application_status_history (id, application_id, previous_status, new_status, changed_by_user_id, change_source, remarks, internal_remarks, changed_at, metadata)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), ?)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, applicationId);
            ps.setString(3, previousStatus);
            ps.setString(4, newStatus);
            ps.setString(5, changedByUserId);
            ps.setString(6, changeSource);
            ps.setString(7, remarks);
            ps.setString(8, internalRemarks);
            ps.setString(9, metadata != null ? toJson(metadata) : "{}");
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to write status history: " + e.getMessage(), e);
        }
    }

    public List<ApplicationStatusHistoryDto> listApplicationHistory(String applicationId, boolean includeInternal) {
        List<ApplicationStatusHistoryDto> out = new ArrayList<>();
        String sql = "SELECT id, application_id, previous_status, new_status, changed_by_user_id, change_source, remarks, internal_remarks, changed_at, metadata FROM application_status_history WHERE application_id = ? ORDER BY changed_at DESC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ApplicationStatusHistoryDto(
                            rs.getString("id"), rs.getString("application_id"),
                            rs.getString("previous_status"), rs.getString("new_status"),
                            rs.getString("changed_by_user_id"), rs.getString("change_source"),
                            rs.getString("remarks"),
                            includeInternal ? rs.getString("internal_remarks") : null,
                            ts(rs.getTimestamp("changed_at")), rs.getString("metadata")
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list application history: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== DOCUMENTS ====================

    public DocumentMetadataDto createDocumentMetadata(String citizenId, String docType, String filename,
                                                      String contentType, long fileSize, String storageProvider,
                                                      String storageKey, String checksum) {
        String id = "DOC-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String ref = "DM-" + id.substring(4);
        String sql = """
                INSERT INTO document_metadata (id, document_reference, citizen_id, document_type, original_filename, content_type, file_size, storage_provider, storage_key, checksum, upload_status, verification_status, uploaded_at, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UPLOADED', 'UNVERIFIED', NOW(), NOW())
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, ref);
            ps.setString(3, citizenId);
            ps.setString(4, docType.toUpperCase());
            ps.setString(5, filename);
            ps.setString(6, contentType);
            ps.setLong(7, fileSize);
            ps.setString(8, (storageProvider == null || storageProvider.isBlank()) ? "LOCAL_ENCRYPTED" : storageProvider);
            ps.setString(9, storageKey);
            ps.setString(10, checksum);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to save document metadata: " + e.getMessage(), e);
        }
        return findDocumentById(id);
    }

    public DocumentMetadataDto findDocumentById(String documentId) {
        String sql = "SELECT id, document_reference, citizen_id, document_type, original_filename, content_type, file_size, storage_provider, checksum, upload_status, verification_status, uploaded_at, created_at FROM document_metadata WHERE id = ? OR document_reference = ?";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, documentId);
            ps.setString(2, documentId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapDocument(rs) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to find document metadata: " + e.getMessage(), e);
        }
    }

    public List<DocumentMetadataDto> listDocumentsByCitizen(String citizenId) {
        List<DocumentMetadataDto> out = new ArrayList<>();
        String sql = "SELECT id, document_reference, citizen_id, document_type, original_filename, content_type, file_size, storage_provider, checksum, upload_status, verification_status, uploaded_at, created_at FROM document_metadata WHERE citizen_id = ? ORDER BY uploaded_at DESC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, citizenId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(mapDocument(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list documents: " + e.getMessage(), e);
        }
        return out;
    }

    public void attachDocumentToApplication(String applicationId, String documentId, String purpose, String actorUserId) {
        String id = "APD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = """
                INSERT INTO application_documents (id, application_id, document_id, document_purpose, attached_at, attached_by_user_id)
                VALUES (?, ?, ?, ?, NOW(), ?)
                ON CONFLICT (application_id, document_id, document_purpose) DO NOTHING
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, applicationId);
            ps.setString(3, documentId);
            ps.setString(4, purpose.toUpperCase());
            ps.setString(5, actorUserId);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to attach document: " + e.getMessage(), e);
        }
    }

    public List<DocumentMetadataDto> listDocumentsForApplication(String applicationId) {
        List<DocumentMetadataDto> out = new ArrayList<>();
        String sql = """
                SELECT d.id, d.document_reference, d.citizen_id, d.document_type, d.original_filename, d.content_type,
                       d.file_size, d.storage_provider, d.checksum, d.upload_status, d.verification_status, d.uploaded_at, d.created_at
                FROM application_documents ad
                JOIN document_metadata d ON d.id = ad.document_id
                WHERE ad.application_id = ?
                ORDER BY ad.attached_at DESC
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, applicationId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(mapDocument(rs));
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list application documents: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== CONSENTS ====================

    public ConsentRecordDto recordConsent(String citizenId, String requestId, String operationId,
                                          String consentType, String consentVersion, Map<String, Object> metadata) {
        String id = "CNS-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = """
                INSERT INTO consent_records (id, citizen_id, service_request_id, service_operation_id, consent_type, consent_status, consent_version, consented_at, metadata)
                VALUES (?, ?, ?, ?, ?, 'GRANTED', ?, NOW(), ?)
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, citizenId);
            ps.setString(3, requestId);
            ps.setString(4, blankToNull(operationId));
            ps.setString(5, consentType.toUpperCase());
            ps.setString(6, (consentVersion == null || consentVersion.isBlank()) ? "v1.0" : consentVersion);
            ps.setString(7, metadata != null ? toJson(metadata) : "{}");
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to record consent: " + e.getMessage(), e);
        }
        return listConsentsByRequest(requestId).stream().filter(c -> c.id().equals(id)).findFirst().orElse(null);
    }

    public boolean revokeConsent(String consentId, String citizenId) {
        String sql = "UPDATE consent_records SET consent_status = 'REVOKED', revoked_at = NOW() WHERE id = ? AND citizen_id = ? AND consent_status = 'GRANTED'";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, consentId);
            ps.setString(2, citizenId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new RuntimeException("Failed to revoke consent: " + e.getMessage(), e);
        }
    }

    public List<ConsentRecordDto> listConsentsByRequest(String requestId) {
        List<ConsentRecordDto> out = new ArrayList<>();
        String sql = "SELECT id, citizen_id, service_request_id, service_operation_id, consent_type, consent_status, consent_version, consented_at, revoked_at, metadata FROM consent_records WHERE service_request_id = ? ORDER BY consented_at DESC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ConsentRecordDto(
                            rs.getString("id"), rs.getString("citizen_id"),
                            rs.getString("service_request_id"), rs.getString("service_operation_id"),
                            rs.getString("consent_type"), rs.getString("consent_status"),
                            rs.getString("consent_version"), ts(rs.getTimestamp("consented_at")),
                            ts(rs.getTimestamp("revoked_at")), rs.getString("metadata")
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list consents: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== EXECUTION EVENTS ====================

    public void recordEvent(String requestId, String operationId, String applicationId,
                            String eventType, String actorType, String actorId, Map<String, Object> eventData) {
        String id = "EVT-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String sql = """
                INSERT INTO application_execution_events (id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW())
                """;
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, id);
            ps.setString(2, requestId);
            ps.setString(3, blankToNull(operationId));
            ps.setString(4, blankToNull(applicationId));
            ps.setString(5, eventType);
            ps.setString(6, actorType);
            ps.setString(7, actorId);
            ps.setString(8, eventData != null ? toJson(eventData) : "{}");
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new RuntimeException("Failed to record execution event: " + e.getMessage(), e);
        }
    }

    public List<ExecutionEventDto> listEventsByRequest(String requestId) {
        List<ExecutionEventDto> out = new ArrayList<>();
        String sql = "SELECT id, service_request_id, service_operation_id, application_id, event_type, actor_type, actor_id, event_data, occurred_at FROM application_execution_events WHERE service_request_id = ? ORDER BY occurred_at DESC";
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, requestId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new ExecutionEventDto(
                            rs.getString("id"), rs.getString("service_request_id"),
                            rs.getString("service_operation_id"), rs.getString("application_id"),
                            rs.getString("event_type"), rs.getString("actor_type"),
                            rs.getString("actor_id"), rs.getString("event_data"),
                            ts(rs.getTimestamp("occurred_at"))
                    ));
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to list execution events: " + e.getMessage(), e);
        }
        return out;
    }

    // ==================== HELPERS ====================

    private ApplicationRecordDto querySingleApplication(String sql, String param) {
        try (Connection conn = db.openConnection(); PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapApplication(rs) : null;
            }
        } catch (SQLException e) {
            throw new RuntimeException("Failed to load application: " + e.getMessage(), e);
        }
    }

    private ApplicationRecordDto mapApplication(ResultSet rs) throws SQLException {
        String appId = rs.getString("id");
        return new ApplicationRecordDto(
                appId, rs.getString("application_reference"), rs.getString("service_operation_id"),
                rs.getString("service_request_id"), rs.getString("citizen_id"),
                rs.getString("service_code"), rs.getString("external_portal_reference"),
                rs.getString("application_status"), ts(rs.getTimestamp("submitted_at")),
                ts(rs.getTimestamp("last_updated_at")), ts(rs.getTimestamp("decision_at")),
                ts(rs.getTimestamp("created_at")), ts(rs.getTimestamp("updated_at")),
                rs.getInt("version"), listDocumentsForApplication(appId)
        );
    }

    private DocumentMetadataDto mapDocument(ResultSet rs) throws SQLException {
        return new DocumentMetadataDto(
                rs.getString("id"), rs.getString("document_reference"),
                rs.getString("citizen_id"), rs.getString("document_type"),
                rs.getString("original_filename"), rs.getString("content_type"),
                rs.getLong("file_size"), rs.getString("storage_provider"),
                rs.getString("checksum"), rs.getString("upload_status"),
                rs.getString("verification_status"), ts(rs.getTimestamp("uploaded_at")),
                ts(rs.getTimestamp("created_at"))
        );
    }

    private String normalizeSource(String source) {
        if (source == null) return "WEB";
        return switch (source.trim().toUpperCase()) {
            case "CHAT", "WEB", "ADMIN" -> source.trim().toUpperCase();
            default -> "WEB";
        };
    }

    private String ts(Timestamp t) {
        return t != null ? t.toInstant().toString() : null;
    }

    private String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private String toJson(Object obj) {
        if (obj == null) return "{}";
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (Exception e) {
            return "{}";
        }
    }
}
