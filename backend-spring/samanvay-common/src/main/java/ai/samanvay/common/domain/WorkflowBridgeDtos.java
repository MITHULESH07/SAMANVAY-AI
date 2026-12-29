package ai.samanvay.common.domain;

import java.util.List;
import java.util.Map;

/**
 * Shared DTOs for Phase 7.3 — AI Workspace to Structured Application Bridge.
 */
public final class WorkflowBridgeDtos {

    private WorkflowBridgeDtos() {}

    public record ProposedServiceDto(
            String serviceCode,
            String displayName,
            String operationType,
            boolean aiProposed,
            boolean backendValidated,
            boolean eligible,
            String eligibilitySummary,
            List<String> requiredDocuments,
            List<String> warnings,
            List<String> missingFields,
            String consentPurpose
    ) {}

    public record SelectedServicePayload(
            String serviceCode,
            String operationType,
            Boolean consentGranted,
            String consentVersion,
            Map<String, Object> requestedData
    ) {}

    public record SelectionUpdateRequest(
            List<SelectedServicePayload> selectedServices
    ) {}

    public record WorkflowConfirmRequest(
            String idempotencyKey,
            List<SelectedServicePayload> selectedServices
    ) {}

    public record CreatedApplicationSummary(
            String id,
            String applicationReference,
            String serviceOperationId,
            String serviceCode,
            String operationType,
            String applicationStatus,
            String consentId
    ) {}

    public record WorkflowConfirmResponse(
            boolean success,
            boolean replayed,
            String workflowId,
            String bridgeStatus,
            String serviceRequestId,
            String requestReference,
            String overallStatus,
            List<CreatedApplicationSummary> applications,
            String notice
    ) {}

    public record WorkflowReviewResponse(
            boolean success,
            String workflowId,
            String bridgeStatus,
            String queryText,
            String aiSummary,
            List<ProposedServiceDto> proposedServices,
            boolean alreadyConfirmed,
            WorkflowConfirmResponse confirmation
    ) {}
}
