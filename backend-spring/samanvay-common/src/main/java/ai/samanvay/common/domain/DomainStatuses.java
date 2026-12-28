package ai.samanvay.common.domain;

import java.util.*;

/**
 * Controlled lifecycle statuses and transition/aggregation rules for Module 2.
 * Shared across orchestrator-service and downstream microservices.
 */
public final class DomainStatuses {

    private DomainStatuses() {}

    public enum RequestStatus {
        CREATED,
        IN_PROGRESS,
        PARTIALLY_COMPLETED,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    public enum OperationStatus {
        CREATED,
        VALIDATING,
        VALIDATION_FAILED,
        READY_FOR_SUBMISSION,
        SUBMISSION_RECORDED,
        UNDER_VERIFICATION,
        ADDITIONAL_INFO_REQUIRED,
        APPROVED,
        REJECTED,
        FAILED,
        CANCELLED
    }

    public enum ApplicationStatus {
        DRAFT,
        READY_FOR_SUBMISSION,
        SUBMITTED,
        UNDER_VERIFICATION,
        ADDITIONAL_INFO_REQUIRED,
        APPROVED,
        REJECTED,
        FAILED,
        CANCELLED
    }

    private static final Map<ApplicationStatus, Set<ApplicationStatus>> ALLOWED_APP_TRANSITIONS = Map.of(
            ApplicationStatus.DRAFT, EnumSet.of(
                    ApplicationStatus.READY_FOR_SUBMISSION,
                    ApplicationStatus.CANCELLED,
                    ApplicationStatus.FAILED
            ),
            ApplicationStatus.READY_FOR_SUBMISSION, EnumSet.of(
                    ApplicationStatus.SUBMITTED,
                    ApplicationStatus.CANCELLED,
                    ApplicationStatus.FAILED
            ),
            ApplicationStatus.SUBMITTED, EnumSet.of(
                    ApplicationStatus.UNDER_VERIFICATION,
                    ApplicationStatus.ADDITIONAL_INFO_REQUIRED,
                    ApplicationStatus.APPROVED,
                    ApplicationStatus.REJECTED,
                    ApplicationStatus.FAILED,
                    ApplicationStatus.CANCELLED
            ),
            ApplicationStatus.UNDER_VERIFICATION, EnumSet.of(
                    ApplicationStatus.ADDITIONAL_INFO_REQUIRED,
                    ApplicationStatus.APPROVED,
                    ApplicationStatus.REJECTED,
                    ApplicationStatus.FAILED,
                    ApplicationStatus.CANCELLED
            ),
            ApplicationStatus.ADDITIONAL_INFO_REQUIRED, EnumSet.of(
                    ApplicationStatus.UNDER_VERIFICATION,
                    ApplicationStatus.SUBMITTED,
                    ApplicationStatus.APPROVED,
                    ApplicationStatus.REJECTED,
                    ApplicationStatus.FAILED,
                    ApplicationStatus.CANCELLED
            ),
            // Terminal states — no silent reopening or backward transitions
            ApplicationStatus.APPROVED, EnumSet.noneOf(ApplicationStatus.class),
            ApplicationStatus.REJECTED, EnumSet.noneOf(ApplicationStatus.class),
            ApplicationStatus.FAILED, EnumSet.noneOf(ApplicationStatus.class),
            ApplicationStatus.CANCELLED, EnumSet.noneOf(ApplicationStatus.class)
    );

    public static boolean isValidTransition(ApplicationStatus from, ApplicationStatus to) {
        if (from == null || to == null) return false;
        Set<ApplicationStatus> allowed = ALLOWED_APP_TRANSITIONS.get(from);
        return allowed != null && allowed.contains(to);
    }

    public static OperationStatus mapToOperationStatus(ApplicationStatus appStatus) {
        return switch (appStatus) {
            case DRAFT -> OperationStatus.CREATED;
            case READY_FOR_SUBMISSION -> OperationStatus.READY_FOR_SUBMISSION;
            case SUBMITTED -> OperationStatus.SUBMISSION_RECORDED;
            case UNDER_VERIFICATION -> OperationStatus.UNDER_VERIFICATION;
            case ADDITIONAL_INFO_REQUIRED -> OperationStatus.ADDITIONAL_INFO_REQUIRED;
            case APPROVED -> OperationStatus.APPROVED;
            case REJECTED -> OperationStatus.REJECTED;
            case FAILED -> OperationStatus.FAILED;
            case CANCELLED -> OperationStatus.CANCELLED;
        };
    }

    /**
     * Derives parent ServiceRequest status purely from its independent child ServiceOperations.
     * Approval of one service NEVER implies completion or approval of another.
     */
    public static RequestStatus aggregateParentStatus(Collection<OperationStatus> childStatuses) {
        if (childStatuses == null || childStatuses.isEmpty()) {
            return RequestStatus.CREATED;
        }
        int total = childStatuses.size();
        int approved = 0;
        int failed = 0;
        int rejected = 0;
        int cancelled = 0;
        int active = 0;
        int createdOnly = 0;

        for (OperationStatus s : childStatuses) {
            switch (s) {
                case APPROVED -> approved++;
                case FAILED, VALIDATION_FAILED -> failed++;
                case REJECTED -> rejected++;
                case CANCELLED -> cancelled++;
                case CREATED -> createdOnly++;
                default -> active++;
            }
        }

        if (createdOnly == total) return RequestStatus.CREATED;
        if (approved == total) return RequestStatus.COMPLETED;
        if (cancelled == total) return RequestStatus.CANCELLED;
        if ((failed + rejected) == total) return RequestStatus.FAILED;

        int terminalCount = approved + failed + rejected + cancelled;
        if (approved > 0 && approved < total) return RequestStatus.PARTIALLY_COMPLETED;
        if (terminalCount > 0 && active > 0) return RequestStatus.PARTIALLY_COMPLETED;
        if (terminalCount == total) return RequestStatus.PARTIALLY_COMPLETED;
        return RequestStatus.IN_PROGRESS;
    }
}
