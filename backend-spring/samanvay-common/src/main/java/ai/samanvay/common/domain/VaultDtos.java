package ai.samanvay.common.domain;

import java.util.List;

/**
 * Shared DTOs for Phase 7.2 — Secure Document Vault.
 * Citizen DTOs intentionally omit storageKey, internalRemarks, and raw scanner details.
 */
public final class VaultDtos {

    private VaultDtos() {}

    public record DocumentRequirementDto(
            String requirementCode,
            String displayName,
            String description,
            boolean required,
            List<String> allowedContentTypes,
            long maxFileSizeBytes,
            String source
    ) {}

    public record CitizenDocumentDto(
            String id,
            String documentReference,
            String applicationId,
            String requirementCode,
            String documentType,
            String originalFilename,
            String contentType,
            long fileSize,
            String checksumSha256,
            String uploadStatus,
            String scanStatus,
            String verificationStatus,
            String associationStatus,
            String rejectionReason,
            String replacedByDocumentId,
            String uploadedAt,
            String verifiedAt
    ) {}

    public record OperatorDocumentDto(
            String id,
            String documentReference,
            String applicationId,
            String requirementCode,
            String documentType,
            String originalFilename,
            String contentType,
            long fileSize,
            String checksumSha256,
            String storageProvider,
            String uploadStatus,
            String scanStatus,
            String scanDetail,
            String verificationStatus,
            String associationStatus,
            String rejectionReason,
            String internalRemarks,
            String verifiedByOperatorId,
            String replacedByDocumentId,
            String uploadedAt,
            String scannedAt,
            String verifiedAt
    ) {}

    public record DocumentVerificationRequest(
            String remarks,
            String reason,
            String internalRemarks,
            String applicationId
    ) {}

    public record DocumentHistoryDto(
            String id,
            String documentId,
            String applicationId,
            String action,
            String previousStatus,
            String newStatus,
            String actorId,
            String actorRole,
            String citizenReason,
            String internalRemarks,
            String createdAt
    ) {}
}
