package ai.samanvay.orchestrator.service;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.data.RequestHistoryStore;
import ai.samanvay.orchestrator.events.OrchestrationEventBus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class ApprovalService {

    public static class ApprovalException extends RuntimeException {
        private final String code;
        private final int statusCode;

        public ApprovalException(String code, String message, int statusCode) {
            super(message);
            this.code = code;
            this.statusCode = statusCode;
        }
        public String getCode() { return code; }
        public int getStatusCode() { return statusCode; }
    }

    private static final Map<String, String> STAGE_DESCRIPTIONS = Map.ofEntries(
            Map.entry("REQUEST_RECEIVED", "Your request was received and registered."),
            Map.entry("IDENTITY_VERIFIED", "Your identity information has been successfully verified."),
            Map.entry("DOCUMENTS_CHECKED", "The required documents for your application have been checked."),
            Map.entry("ELIGIBILITY_VERIFIED", "Your eligibility for this service has been verified."),
            Map.entry("APPLICATION_PREPARED", "Your application was prepared using your verified details."),
            Map.entry("USER_APPROVAL", "You reviewed and approved the application for submission."),
            Map.entry("APPLICATION_APPROVED", "Your approval was recorded. The application is ready to submit."),
            Map.entry("APPLICATION_SUBMITTED", "Your application has been submitted to the department."),
            Map.entry("DEPARTMENT_REVIEW", "Your application is currently under department review."),
            Map.entry("DOCUMENT_VERIFICATION", "Department officers will verify your documents at this stage."),
            Map.entry("PROCESSING", "Your certificate will be processed after document verification."),
            Map.entry("ISSUED", "Your income certificate will be issued for download.")
    );

    private final RequestHistoryStore historyStore;
    private final OrchestrationEventBus eventBus;
    private final ExternalMcpClientService mcpClient;
    private final RestClient govClient;

    public ApprovalService(
            RequestHistoryStore historyStore,
            OrchestrationEventBus eventBus,
            ExternalMcpClientService mcpClient,
            @Value("${samanvay.gov-connector-url:http://127.0.0.1:8082}") String govUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken) {
        this.historyStore = historyStore;
        this.eventBus = eventBus;
        this.mcpClient = mcpClient;
        RestClient.Builder govBuilder = RestClient.builder().baseUrl(govUrl);
        if (internalToken != null && !internalToken.isBlank()) {
            govBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, internalToken.trim());
        }
        this.govClient = govBuilder.build();
    }

    public Map<String, Object> buildPendingMcpPlan(CitizenProfile activeCitizen,
                                                   List<Map<String, Object>> pendingMcpActions,
                                                   Map<String, Object> pendingIncome,
                                                   Map<String, List<String>> requiredDocuments,
                                                   List<?> eligibleSchemes,
                                                   String query,
                                                   String city) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", nonEmpty(activeCitizen.getName(), ""));
        details.put("dateOfBirth", nonEmpty(activeCitizen.getDob(), ""));
        details.put("address", nonEmpty(activeCitizen.getAddress(), ""));
        details.put("city", nonEmpty(activeCitizen.getCity(), city));
        details.put("state", nonEmpty(activeCitizen.getState(), ""));
        details.put("pinCode", nonEmpty(activeCitizen.getPincode(), ""));
        details.put("mobile", nonEmpty(activeCitizen.getMobile(), ""));
        details.put("citizenId", nonEmpty(activeCitizen.getId(), ""));

        List<String> services = pendingMcpActions.stream()
                .map(a -> String.valueOf(a.getOrDefault("serverName", a.get("tool"))))
                .distinct()
                .toList();

        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("type", "EXTERNAL_MCP_PLAN");
        pending.put("action", "execute_mcp_actions");
        pending.put("service", String.join(", ", services));
        pending.put("department", "External ID MCP Servers (Aadhaar / PAN / Voter ID)");
        pending.put("details", details);
        pending.put("pendingActions", new ArrayList<>(pendingMcpActions));
        if (pendingIncome != null) pending.put("pendingIncome", pendingIncome);
        pending.put("requiredDocuments", requiredDocuments != null ? requiredDocuments.getOrDefault("income", List.of()) : List.of());
        pending.put("query", query);
        pending.put("preparedAt", IdGenerator.nowIso());
        return pending;
    }

    public Map<String, Object> rejectRequest(String requestId) {
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            throw new ApprovalException("REQUEST_NOT_FOUND", "Request not found.", HttpStatus.NOT_FOUND.value());
        }
        String status = String.valueOf(record.get("status"));
        if (!"READY_FOR_REVIEW".equals(status)) {
            throw new ApprovalException("INVALID_APPROVAL_STATE",
                    "Request cannot be rejected from status \"" + status + "\".",
                    HttpStatus.CONFLICT.value());
        }
        String rejectedAt = IdGenerator.nowIso();
        record.put("status", "REJECTED");
        record.put("rejectedAt", rejectedAt);
        historyStore.addRequest(record);
        eventBus.emitEvent(requestId, Map.of(
                "type", "application_rejected",
                "requestId", requestId,
                "status", "REJECTED",
                "timestamp", rejectedAt
        ));
        return Map.of("requestId", requestId, "status", "REJECTED", "rejectedAt", rejectedAt);
    }

    public Map<String, Object> buildPendingApplication(CitizenProfile activeCitizen, Map<String, List<String>> requiredDocuments,
                                                      List<?> eligibleSchemes, String query, String city) {
        List<String> incomeDocs = requiredDocuments != null && requiredDocuments.get("income") != null
                ? new ArrayList<>(requiredDocuments.get("income"))
                : List.of();

        Map<String, Object> details = new LinkedHashMap<>();
        details.put("name", nonEmpty(activeCitizen.getName(), ""));
        details.put("dateOfBirth", nonEmpty(activeCitizen.getDob(), ""));
        details.put("address", nonEmpty(activeCitizen.getAddress(), ""));
        details.put("city", nonEmpty(activeCitizen.getCity(), city));
        details.put("state", nonEmpty(activeCitizen.getState(), ""));
        details.put("pinCode", nonEmpty(activeCitizen.getPincode(), ""));
        details.put("mobile", nonEmpty(activeCitizen.getMobile(), ""));
        details.put("citizenId", nonEmpty(activeCitizen.getId(), ""));

        int matched = eligibleSchemes != null ? eligibleSchemes.size() : 0;
        Map<String, Object> pending = new LinkedHashMap<>();
        pending.put("type", "INCOME_CERTIFICATE");
        pending.put("action", "apply_income_certificate");
        pending.put("service", "Income Certificate");
        pending.put("department", "Revenue Department");
        pending.put("details", details);
        pending.put("requiredDocuments", incomeDocs);
        pending.put("eligibility", Map.of("checked", true, "eligible", matched > 0, "matchedCount", matched));
        pending.put("query", query);
        pending.put("preparedAt", IdGenerator.nowIso());
        return pending;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> approveRequest(String requestId) {
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            throw new ApprovalException("REQUEST_NOT_FOUND", "Request not found.", HttpStatus.NOT_FOUND.value());
        }

        String status = String.valueOf(record.get("status"));
        if ("SUBMITTED".equals(status) && record.get("submittedApplication") != null) {
            return Map.of("alreadySubmitted", true, "application", record.get("submittedApplication"));
        }
        if ("SUBMITTING".equals(status) || "APPROVED".equals(status)) {
            if (record.get("submittedApplication") != null) {
                return Map.of("alreadySubmitted", true, "application", record.get("submittedApplication"));
            }
            throw new ApprovalException("APPROVAL_IN_PROGRESS", "Submission is already in progress for this request.", HttpStatus.CONFLICT.value());
        }
        if (!"READY_FOR_REVIEW".equals(status) || !(record.get("pendingApplication") instanceof Map<?, ?>)) {
            throw new ApprovalException("INVALID_APPROVAL_STATE",
                    "Request cannot be approved from status \"" + status + "\". Only requests awaiting review can be approved.",
                    HttpStatus.CONFLICT.value());
        }

        Map<String, Object> pending = (Map<String, Object>) record.get("pendingApplication");
        String appType = String.valueOf(pending.getOrDefault("type", "INCOME_CERTIFICATE"));
        String approvedAt = IdGenerator.nowIso();

        record.put("status", "APPROVED");
        record.put("approvedAt", approvedAt);
        historyStore.addRequest(record);
        eventBus.emitEvent(requestId, Map.of(
                "type", "application_approved",
                "requestId", requestId,
                "applicationType", appType,
                "status", "APPROVED",
                "timestamp", approvedAt
        ));

        record.put("status", "SUBMITTING");
        historyStore.addRequest(record);
        eventBus.emitEvent(requestId, Map.of(
                "type", "application_submitting",
                "requestId", requestId,
                "applicationType", appType,
                "status", "SUBMITTING",
                "timestamp", IdGenerator.nowIso()
        ));

        try {
            if ("EXTERNAL_MCP_PLAN".equals(appType) && pending.get("pendingActions") instanceof List<?> actionsList) {
                return executeApprovedMcpActions(requestId, record, pending, (List<Map<String, Object>>) actionsList, approvedAt);
            }

            Map<String, Object> details = (Map<String, Object>) pending.get("details");
            List<String> docs = (List<String>) pending.getOrDefault("requiredDocuments", List.of());

            Map<String, Object> toolResult = govClient.post()
                    .uri("/internal/mcp/execute/apply_income_certificate")
                    .body(Map.of(
                            "citizenId", details.get("citizenId"),
                            "documents", docs
                    ))
                    .retrieve()
                    .body(Map.class);

            if (toolResult == null || !Boolean.TRUE.equals(toolResult.get("success"))) {
                Map<String, Object> errMap = toolResult != null && toolResult.get("error") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of();
                throw new ApprovalException(
                        String.valueOf(errMap.getOrDefault("code", "SUBMISSION_FAILED")),
                        String.valueOf(errMap.getOrDefault("message", "Application submission failed.")),
                        500
                );
            }

            Map<String, Object> innerResult = (Map<String, Object>) toolResult.get("result");
            String applicationId = String.valueOf(innerResult.get("applicationId"));
            String submittedAt = IdGenerator.nowIso();

            Map<String, Object> timelineResult = buildSubmittedTimeline(
                    String.valueOf(pending.getOrDefault("preparedAt", approvedAt)),
                    approvedAt,
                    submittedAt
            );

            List<Map<String, Object>> docStatuses = docs.stream()
                    .map(d -> Map.<String, Object>of("name", d, "status", "Verified"))
                    .toList();

            Map<String, Object> submittedApplication = new LinkedHashMap<>();
            submittedApplication.put("id", applicationId);
            submittedApplication.put("service", "Income Certificate");
            submittedApplication.put("type", appType);
            submittedApplication.put("status", "Submitted");
            submittedApplication.put("statusDetail", "Department Review");
            submittedApplication.put("currentStage", "DEPARTMENT_REVIEW");
            submittedApplication.put("progress", timelineResult.get("progress"));
            submittedApplication.put("timeline", timelineResult.get("timeline"));
            submittedApplication.put("applicant", new LinkedHashMap<>(details));
            submittedApplication.put("documents", docStatuses);
            submittedApplication.put("eligibility", pending.get("eligibility"));
            submittedApplication.put("approvedAt", approvedAt);
            submittedApplication.put("submittedAt", submittedAt);

            try {
                govClient.put()
                        .uri("/internal/applications/{id}", applicationId)
                        .body(submittedApplication)
                        .retrieve()
                        .toBodilessEntity();
            } catch (Exception ignored) {}

            record.put("status", "SUBMITTED");
            record.put("submittedApplication", submittedApplication);
            if (record.get("applications") instanceof List<?> appsList) {
                List<Map<String, Object>> apps = (List<Map<String, Object>>) appsList;
                boolean exists = apps.stream().anyMatch(a -> applicationId.equals(a.get("id")));
                if (!exists) {
                    apps.add(Map.of("id", applicationId, "service", "Income Certificate", "status", "Submitted"));
                }
            }
            historyStore.addRequest(record);

            eventBus.emitEvent(requestId, Map.of(
                    "type", "application_submitted",
                    "requestId", requestId,
                    "applicationId", applicationId,
                    "applicationType", appType,
                    "status", "SUBMITTED",
                    "application", submittedApplication,
                    "timestamp", submittedAt
            ));

            return Map.of("alreadySubmitted", false, "application", submittedApplication);
        } catch (ApprovalException ae) {
            recordFailureState(requestId, record, appType, ae.getMessage());
            throw ae;
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : "Application submission failed.";
            recordFailureState(requestId, record, appType, msg);
            throw new ApprovalException("SUBMISSION_FAILED", msg, 500);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> executeApprovedMcpActions(String requestId,
                                                          Map<String, Object> record,
                                                          Map<String, Object> pending,
                                                          List<Map<String, Object>> actions,
                                                          String approvedAt) {
        List<Map<String, Object>> executed = new ArrayList<>();
        List<Map<String, Object>> toolCallRecords = new ArrayList<>();
        List<Map<String, Object>> createdApps = new ArrayList<>();

        for (Map<String, Object> act : actions) {
            String tool = String.valueOf(act.get("tool"));
            String serverName = String.valueOf(act.getOrDefault("serverName", mcpClient.serverNameForTool(tool)));
            Map<String, Object> args = act.get("arguments") instanceof Map<?, ?> m
                    ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();

            eventBus.emitEvent(requestId, Map.of(
                    "type", "tool_started", "tool", tool, "agent", "Government Service Agent",
                    "connector", serverName, "status", "RUNNING"
            ));

            Map<String, Object> res = mcpClient.callTool(tool, args);
            boolean ok = Boolean.TRUE.equals(res.get("success"));
            eventBus.emitEvent(requestId, Map.of(
                    "type", ok ? "tool_completed" : "tool_failed",
                    "tool", tool, "agent", "Government Service Agent",
                    "connector", serverName,
                    "toolCallId", String.valueOf(res.getOrDefault("toolCallId", "")),
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", res.getOrDefault("durationMs", 0)
            ));

            toolCallRecords.add(Map.of(
                    "toolCallId", String.valueOf(res.getOrDefault("toolCallId", "")),
                    "tool", tool,
                    "agent", "Government Service Agent",
                    "connector", serverName,
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", res.getOrDefault("durationMs", 0),
                    "timestamp", String.valueOf(res.getOrDefault("timestamp", IdGenerator.nowIso()))
            ));

            if (!ok) {
                Map<String, Object> err = (Map<String, Object>) res.getOrDefault("error", Map.of());
                throw new ApprovalException(
                        String.valueOf(err.getOrDefault("code", "MCP_SUBMISSION_FAILED")),
                        serverName + " " + tool + " failed: " + err.getOrDefault("message", "Unknown error"),
                        502
                );
            }

            Map<String, Object> inner = (Map<String, Object>) res.getOrDefault("result", Map.of());
            String appId = String.valueOf(inner.getOrDefault("applicationId", IdGenerator.genToolCallId()));
            String svcName = String.valueOf(inner.getOrDefault("service", serverName));
            String appStatus = String.valueOf(inner.getOrDefault("status", "SUBMITTED"));
            executed.add(inner);
            createdApps.add(Map.of("id", appId, "service", svcName, "status", appStatus, "tool", tool));
        }

        String submittedAt = IdGenerator.nowIso();
        Map<String, Object> submittedApplication = new LinkedHashMap<>();
        submittedApplication.put("id", createdApps.isEmpty() ? requestId : createdApps.get(0).get("id"));
        submittedApplication.put("type", "EXTERNAL_MCP_PLAN");
        submittedApplication.put("service", pending.get("service"));
        submittedApplication.put("status", "Submitted");
        submittedApplication.put("results", executed);
        submittedApplication.put("applications", createdApps);
        submittedApplication.put("approvedAt", approvedAt);
        submittedApplication.put("submittedAt", submittedAt);

        record.put("status", "SUBMITTED");
        record.put("submittedApplication", submittedApplication);
        if (record.get("toolCalls") instanceof List<?> existingCalls) {
            List<Map<String, Object>> merged = new ArrayList<>((List<Map<String, Object>>) existingCalls);
            merged.addAll(toolCallRecords);
            record.put("toolCalls", merged);
        }
        if (record.get("applications") instanceof List<?> existingApps) {
            List<Map<String, Object>> mergedApps = new ArrayList<>((List<Map<String, Object>>) existingApps);
            mergedApps.addAll(createdApps);
            record.put("applications", mergedApps);
        }
        historyStore.addRequest(record);

        eventBus.emitEvent(requestId, Map.of(
                "type", "application_submitted",
                "requestId", requestId,
                "applicationId", submittedApplication.get("id"),
                "applicationType", "EXTERNAL_MCP_PLAN",
                "status", "SUBMITTED",
                "application", submittedApplication,
                "timestamp", submittedAt
        ));

        return Map.of("alreadySubmitted", false, "application", submittedApplication, "results", executed);
    }

    private void recordFailureState(String requestId, Map<String, Object> record, String appType, String message) {
        record.put("status", "FAILED");
        record.put("approvalError", message);
        historyStore.addRequest(record);
        eventBus.emitEvent(requestId, Map.of(
                "type", "application_submission_failed",
                "requestId", requestId,
                "applicationType", appType,
                "status", "FAILED",
                "error", message,
                "timestamp", IdGenerator.nowIso()
        ));
    }

    private Map<String, Object> buildSubmittedTimeline(String preparedAt, String approvedAt, String submittedAt) {
        List<Map<String, Object>> list = List.of(
                stage("REQUEST_RECEIVED", "Request Received", "COMPLETED", preparedAt),
                stage("IDENTITY_VERIFIED", "Identity Verified", "COMPLETED", preparedAt),
                stage("DOCUMENTS_CHECKED", "Documents Checked", "COMPLETED", preparedAt),
                stage("ELIGIBILITY_VERIFIED", "Eligibility Verified", "COMPLETED", preparedAt),
                stage("APPLICATION_PREPARED", "Application Prepared", "COMPLETED", preparedAt),
                stage("USER_APPROVAL", "Approved by You", "COMPLETED", approvedAt),
                stage("APPLICATION_APPROVED", "Application Approved", "COMPLETED", approvedAt),
                stage("APPLICATION_SUBMITTED", "Application Submitted", "COMPLETED", submittedAt),
                stage("DEPARTMENT_REVIEW", "Department Review", "CURRENT", submittedAt),
                stage("DOCUMENT_VERIFICATION", "Document Verification", "UPCOMING", null),
                stage("PROCESSING", "Certificate Processing", "UPCOMING", null),
                stage("ISSUED", "Certificate Issued", "UPCOMING", null)
        );
        long completed = list.stream().filter(s -> "COMPLETED".equals(s.get("status"))).count();
        int progress = (int) Math.round((completed * 100.0) / list.size());
        return Map.of("timeline", list, "progress", progress);
    }

    private Map<String, Object> stage(String key, String label, String status, String timestamp) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("description", STAGE_DESCRIPTIONS.getOrDefault(key, ""));
        m.put("status", status);
        if (timestamp != null) m.put("timestamp", timestamp);
        return m;
    }

    private String nonEmpty(String v, String fallback) {
        return (v != null && !v.isEmpty()) ? v : (fallback != null ? fallback : "");
    }
}
