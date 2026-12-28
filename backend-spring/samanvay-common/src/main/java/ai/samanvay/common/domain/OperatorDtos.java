package ai.samanvay.common.domain;

import java.util.List;
import java.util.Set;

/**
 * Shared DTOs and permission constants for service-specific operator assignments
 * and manual verification workflows.
 */
public final class OperatorDtos {

    private OperatorDtos() {}

    public static final Set<String> VALID_SERVICE_CODES = Set.of("AADHAAR", "PAN", "VOTER_ID");

    public static final Set<String> VALID_PERMISSIONS = Set.of(
            "VIEW_APPLICATIONS",
            "VERIFY_DOCUMENTS",
            "UPDATE_STATUS",
            "APPROVE_APPLICATION",
            "REJECT_APPLICATION",
            "REQUEST_INFORMATION"
    );

    public record OperatorAssignmentDto(
            String id,
            String operatorId,
            String operatorName,
            String operatorEmail,
            String serviceCode,
            List<String> permissions,
            boolean active,
            String assignedBy,
            String assignedAt,
            String deactivatedAt,
            String updatedAt
    ) {}

    public record OperatorSummaryDto(
            String id,
            String fullName,
            String email,
            String phone,
            String accountStatus,
            List<OperatorAssignmentDto> assignments
    ) {}

    public record OperatorApplicationDto(
            String id,
            String applicationReference,
            String serviceOperationId,
            String serviceRequestId,
            String requestReference,
            String citizenId,
            String citizenName,
            String citizenEmail,
            String serviceCode,
            String operationType,
            String applicationStatus,
            String externalPortalReference,
            String assignedOperatorId,
            String assignedOperatorName,
            String additionalInfoRequest,
            String submittedAt,
            String lastUpdatedAt,
            String decisionAt,
            String createdAt,
            int version,
            List<DomainDtos.DocumentMetadataDto> documents
    ) {}

    public record CreateAssignmentRequest(
            String operatorId,
            String serviceCode,
            List<String> permissions
    ) {}

    public record UpdateAssignmentRequest(
            List<String> permissions,
            Boolean active
    ) {}

    public record OperatorActionRequest(
            String remarks,
            String internalRemarks,
            String externalPortalReference,
            String reason,
            Boolean confirmedExternalSubmission
    ) {}

    public record AdminReassignRequest(
            String operatorId,
            String reason
    ) {}
}
