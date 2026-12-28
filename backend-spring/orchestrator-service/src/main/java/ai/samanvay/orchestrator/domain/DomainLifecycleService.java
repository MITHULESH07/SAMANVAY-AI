package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.*;
import ai.samanvay.common.domain.DomainStatuses;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.DomainStatuses.OperationStatus;
import ai.samanvay.common.domain.DomainStatuses.RequestStatus;
import ai.samanvay.common.security.AuthPrincipal;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Domain orchestration service enforcing lifecycle invariants:
 * - One parent ServiceRequest can own N independent ServiceOperations.
 * - Each ServiceOperation owns its own independent ApplicationRecord.
 * - Every application status transition is validated against {@link DomainStatuses}.
 * - Immutable status history & safe execution events are recorded on every change.
 * - Parent request overall_status is strictly derived from child operation statuses.
 */
@Service
public class DomainLifecycleService {

    private final DomainDataRepository repo;

    public DomainLifecycleService(DomainDataRepository repo) {
        this.repo = repo;
    }

    public ServiceRequestDto createMultiServiceRequest(AuthPrincipal principal, CreateRequestPayload payload) {
        if (payload == null || payload.description() == null || payload.description().isBlank()) {
            throw new IllegalArgumentException("Request description is required.");
        }
        String requestType = (payload.requestType() == null || payload.requestType().isBlank())
                ? "MULTI_SERVICE_REQUEST" : payload.requestType().trim().toUpperCase();

        ServiceRequestDto req = repo.createRequest(
                principal.userId(),
                requestType,
                payload.description().trim(),
                payload.source()
        );

        repo.recordEvent(req.id(), null, null, "REQUEST_CREATED",
                principal.primaryRole(), principal.userId(),
                Map.of("requestType", requestType, "requestReference", req.requestReference()));

        if (payload.operations() != null && !payload.operations().isEmpty()) {
            for (CreateOperationPayload opPayload : payload.operations()) {
                if (opPayload.serviceCode() == null || opPayload.serviceCode().isBlank()) continue;
                String opType = (opPayload.operationType() == null || opPayload.operationType().isBlank())
                        ? "SERVICE_REQUEST" : opPayload.operationType().trim().toUpperCase();

                ServiceOperationDto op = repo.createOperation(
                        req.id(),
                        opPayload.serviceCode().trim().toUpperCase(),
                        opType,
                        opPayload.requestedData() != null ? opPayload.requestedData() : Map.of()
                );

                // Create independent internal DRAFT application record (NOT marked SUBMITTED!)
                ApplicationRecordDto app = repo.createApplication(op.id(), op.serviceCode(), ApplicationStatus.DRAFT);
                repo.insertStatusHistory(
                        app.id(), null, ApplicationStatus.DRAFT.name(),
                        principal.userId(), "CITIZEN",
                        "Application record initialized as draft. Manual portal submission not yet recorded.",
                        null, Map.of("serviceCode", op.serviceCode())
                );
                repo.recordEvent(req.id(), op.id(), app.id(), "OPERATION_CREATED",
                        principal.primaryRole(), principal.userId(),
                        Map.of("serviceCode", op.serviceCode(), "operationType", opType, "applicationRef", app.applicationReference()));
            }
            recalculateParentStatus(req.id(), principal.userId());
        }

        return repo.findRequestById(req.id(), true);
    }

    public ApplicationRecordDto transitionApplicationStatus(
            String applicationId,
            ApplicationStatus targetStatus,
            String externalPortalReference,
            String remarks,
            String internalRemarks,
            AuthPrincipal actor) {
        ApplicationRecordDto current = repo.findApplicationById(applicationId);
        if (current == null) {
            throw new NoSuchElementException("Application not found: " + applicationId);
        }

        ApplicationStatus fromStatus = ApplicationStatus.valueOf(current.applicationStatus());
        if (!DomainStatuses.isValidTransition(fromStatus, targetStatus)) {
            throw new IllegalStateException(
                    "Invalid status transition from " + fromStatus + " to " + targetStatus + " for " + current.applicationReference());
        }

        String changeSource = actor.isAdmin() ? "ADMIN" : (actor.isOperator() ? "OPERATOR" : "CITIZEN");

        repo.updateApplicationStatus(current.id(), targetStatus, externalPortalReference);
        repo.insertStatusHistory(
                current.id(), fromStatus.name(), targetStatus.name(),
                actor.userId(), changeSource, remarks, internalRemarks,
                externalPortalReference != null && !externalPortalReference.isBlank()
                        ? Map.of("externalPortalReference", externalPortalReference) : Map.of()
        );

        OperationStatus mappedOp = DomainStatuses.mapToOperationStatus(targetStatus);
        repo.updateOperationStatus(current.serviceOperationId(), mappedOp);

        String eventType = switch (targetStatus) {
            case SUBMITTED -> "MANUAL_SUBMISSION_RECORDED";
            case APPROVED -> "APPLICATION_APPROVED";
            case REJECTED -> "APPLICATION_REJECTED";
            default -> "STATUS_UPDATED";
        };
        repo.recordEvent(current.serviceRequestId(), current.serviceOperationId(), current.id(),
                eventType, changeSource, actor.userId(),
                Map.of("from", fromStatus.name(), "to", targetStatus.name(), "serviceCode", current.serviceCode()));

        recalculateParentStatus(current.serviceRequestId(), actor.userId());
        return repo.findApplicationById(current.id());
    }

    public RequestStatus recalculateParentStatus(String requestId, String actorId) {
        List<ServiceOperationDto> ops = repo.listOperationsByRequest(requestId);
        List<OperationStatus> statuses = ops.stream()
                .map(o -> OperationStatus.valueOf(o.operationStatus()))
                .toList();
        RequestStatus derived = DomainStatuses.aggregateParentStatus(statuses);
        repo.updateRequestStatus(requestId, derived);
        return derived;
    }

    public boolean hasActiveConsent(String requestId, String operationId, String consentType) {
        return repo.listConsentsByRequest(requestId).stream()
                .anyMatch(c -> "GRANTED".equals(c.consentStatus())
                        && (consentType == null || consentType.equalsIgnoreCase(c.consentType()))
                        && (c.serviceOperationId() == null || c.serviceOperationId().equals(operationId)));
    }
}
