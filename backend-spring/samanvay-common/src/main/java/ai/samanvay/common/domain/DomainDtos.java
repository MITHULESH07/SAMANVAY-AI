package ai.samanvay.common.domain;

import java.util.List;
import java.util.Map;

/**
 * Clean DTOs for Module 2 Citizen Data & Multi-Service Application Architecture.
 */
public final class DomainDtos {

    private DomainDtos() {}

    public record CitizenProfileDto(
            String id,
            String userId,
            String fullName,
            String dateOfBirth,
            String email,
            String phone,
            String profileCompletionStatus,
            String createdAt,
            String updatedAt,
            int version,
            List<CitizenAddressDto> addresses,
            List<IdentityRecordDto> identityRecords
    ) {}

    public record CitizenAddressDto(
            String id,
            String citizenProfileId,
            String addressLine,
            String city,
            String district,
            String state,
            String postalCode,
            String country,
            String addressType,
            boolean isPrimary,
            String verificationStatus,
            String createdAt,
            String updatedAt
    ) {}

    public record IdentityRecordDto(
            String id,
            String citizenId,
            String identityType,
            String maskedIdentifier,
            String verificationState,
            String issuingService,
            String createdAt,
            String updatedAt
    ) {}

    public record ServiceRequestDto(
            String id,
            String requestReference,
            String citizenId,
            String requestType,
            String description,
            String source,
            String overallStatus,
            String createdAt,
            String updatedAt,
            String completedAt,
            int version,
            List<ServiceOperationDto> operations
    ) {}

    public record ServiceOperationDto(
            String id,
            String operationReference,
            String serviceRequestId,
            String serviceCode,
            String operationType,
            String operationStatus,
            String requestedData,
            String validatedData,
            String createdAt,
            String updatedAt,
            String completedAt,
            int version,
            ApplicationRecordDto application
    ) {}

    public record ApplicationRecordDto(
            String id,
            String applicationReference,
            String serviceOperationId,
            String serviceRequestId,
            String citizenId,
            String serviceCode,
            String externalPortalReference,
            String applicationStatus,
            String submittedAt,
            String lastUpdatedAt,
            String decisionAt,
            String createdAt,
            String updatedAt,
            int version,
            List<DocumentMetadataDto> documents
    ) {}

    public record ApplicationStatusHistoryDto(
            String id,
            String applicationId,
            String previousStatus,
            String newStatus,
            String changedByUserId,
            String changeSource,
            String remarks,
            String internalRemarks,
            String changedAt,
            String metadata
    ) {}

    public record DocumentMetadataDto(
            String id,
            String documentReference,
            String citizenId,
            String documentType,
            String originalFilename,
            String contentType,
            long fileSize,
            String storageProvider,
            String checksum,
            String uploadStatus,
            String verificationStatus,
            String uploadedAt,
            String createdAt
    ) {}

    public record ConsentRecordDto(
            String id,
            String citizenId,
            String serviceRequestId,
            String serviceOperationId,
            String consentType,
            String consentStatus,
            String consentVersion,
            String consentedAt,
            String revokedAt,
            String metadata
    ) {}

    public record ExecutionEventDto(
            String id,
            String serviceRequestId,
            String serviceOperationId,
            String applicationId,
            String eventType,
            String actorType,
            String actorId,
            String eventData,
            String occurredAt
    ) {}

    public record CreateRequestPayload(
            String requestType,
            String description,
            String source,
            List<CreateOperationPayload> operations
    ) {}

    public record CreateOperationPayload(
            String serviceCode,
            String operationType,
            Map<String, Object> requestedData
    ) {}
}
