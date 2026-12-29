package ai.samanvay.common.domain;

import java.util.List;

/**
 * Shared DTOs for Phase 7.4 — Admin Application Reassignment & SLA Analytics.
 * Exposes zero sensitive citizen identity numbers or internal operator remarks.
 */
public final class SlaDtos {

    private SlaDtos() {}

    public record SlaPolicyDto(
            String id,
            String serviceCode,
            String stage,
            int targetHours,
            int warningThresholdPct,
            boolean pauseOnAdditionalInfo,
            boolean active,
            String updatedBy,
            String updatedAt
    ) {}

    public record UpdateSlaPolicyRequest(
            String serviceCode,
            String stage,
            Integer targetHours,
            Integer warningThresholdPct,
            Boolean pauseOnAdditionalInfo,
            Boolean active
    ) {}

    public record EligibleOperatorDto(
            String operatorId,
            String name,
            String email,
            String serviceCode,
            List<String> permissions,
            long activeWorkloadCount
    ) {}

    public record ReassignmentHistoryDto(
            String id,
            String applicationId,
            String previousOperatorId,
            String newOperatorId,
            String changedByAdminId,
            String remarks,
            String changedAt
    ) {}

    public record ServiceSlaBreakdownDto(
            String serviceCode,
            long totalApplications,
            long excludedDraftCount,
            long withinSlaCount,
            long atRiskCount,
            long overdueCount,
            long completedWithinSlaCount,
            long completedOverdueCount,
            double completedWithinSlaPct
    ) {}

    public record StageSlaBreakdownDto(
            String stage,
            long enteredCount,
            long notEnteredCount,
            long missingTimestampCount,
            long inactivePolicyCount,
            long withinSlaCount,
            long atRiskCount,
            long overdueCount
    ) {}

    public record OperatorWorkloadDto(
            String operatorId,
            String operatorName,
            long activeAssignedCount,
            long overdueAssignedCount,
            long completedCount
    ) {}

    public record SlaApplicationItemDto(
            String applicationId,
            String applicationReference,
            String serviceCode,
            String applicationStatus,
            String assignedOperatorId,
            String assignedOperatorName,
            String slaState,
            double effectiveElapsedHours,
            double pausedHours,
            int targetHours,
            String startedAt
    ) {}

    public record SlaAnalyticsResponse(
            boolean success,
            String notice,
            long totalApplications,
            long excludedDraftCount,
            long withinSlaCount,
            long atRiskCount,
            long overdueCount,
            long completedWithinSlaCount,
            long completedOverdueCount,
            double completedWithinSlaPct,
            Double avgTimeToFirstActionHours,
            Double avgVerificationDurationHours,
            Double avgPlatformProcessingHours,
            List<ServiceSlaBreakdownDto> serviceBreakdown,
            List<StageSlaBreakdownDto> stageBreakdown,
            List<OperatorWorkloadDto> operatorWorkload,
            List<SlaApplicationItemDto> atRiskApplications,
            List<SlaApplicationItemDto> overdueApplications,
            int page,
            int size,
            long totalAtRisk,
            long totalOverdue,
            boolean datasetTruncated,
            long processedApplicationCount,
            long totalMatchingApplicationCount,
            String computedAt
    ) {}
}
