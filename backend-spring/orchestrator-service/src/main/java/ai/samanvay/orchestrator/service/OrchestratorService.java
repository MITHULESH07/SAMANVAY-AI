package ai.samanvay.orchestrator.service;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.ai.AiPlannerService;
import ai.samanvay.orchestrator.data.RequestHistoryStore;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.events.OrchestrationEventBus;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class OrchestratorService {

    private static final Map<String, String> AGENT_LABELS = Map.of(
            "identity", "Identity Agent",
            "document", "Document Agent",
            "government_service", "Government Service Agent",
            "eligibility", "Eligibility Agent",
            "status", "Status Agent",
            "rag", "RAG Agent"
    );

    private static final Set<String> TERMINAL_FAILURE_STATES = Set.of("failed", "blocked", "skipped");
    private static final Set<String> RETRYABLE_ERROR_CODES = Set.of(
            "TOOL_TEMPORARILY_UNAVAILABLE", "SERVICE_UNAVAILABLE", "TEMPORARY_FAILURE",
            "TIMEOUT", "TOOL_TIMEOUT", "GATEWAY_TIMEOUT", "CONNECTOR_TIMEOUT", "RATE_LIMITED"
    );
    private static final Set<String> NON_RETRYABLE_ACTIONS = Set.of("update_address", "apply_income_certificate");

    private final AiPlannerService aiPlanner;
    private final ApprovalService approvalService;
    private final ExternalMcpClientService mcpClient;
    private final SafetyAndDocumentGateService safetyGate;
    private final OrchestrationEventBus eventBus;
    private final RequestHistoryStore historyStore;
    private final SamanvayDatabaseService databaseService;
    private final RestClient govClient;
    private final RestClient ragClient;

    public OrchestratorService(
            AiPlannerService aiPlanner,
            ApprovalService approvalService,
            ExternalMcpClientService mcpClient,
            SafetyAndDocumentGateService safetyGate,
            OrchestrationEventBus eventBus,
            RequestHistoryStore historyStore,
            SamanvayDatabaseService databaseService,
            @Value("${samanvay.gov-connector-url:http://127.0.0.1:8082}") String govUrl,
            @Value("${samanvay.rag-service-url:http://127.0.0.1:8084}") String ragUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken) {
        this.aiPlanner = aiPlanner;
        this.approvalService = approvalService;
        this.mcpClient = mcpClient;
        this.safetyGate = safetyGate;
        this.eventBus = eventBus;
        this.historyStore = historyStore;
        this.databaseService = databaseService;
        RestClient.Builder govBuilder = RestClient.builder().baseUrl(govUrl);
        RestClient.Builder ragBuilder = RestClient.builder().baseUrl(ragUrl);
        if (internalToken != null && !internalToken.isBlank()) {
            String tok = internalToken.trim();
            govBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, tok);
            ragBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, tok);
        }
        this.govClient = govBuilder.build();
        this.ragClient = ragBuilder.build();
    }

    @Async
    public void startOrchestrationAsync(String query, String requestId, Map<String, Object> citizenOverride) {
        startOrchestrationAsync(query, requestId, citizenOverride, List.of());
    }

    @Async
    public void startOrchestrationAsync(String query, String requestId, Map<String, Object> citizenOverride, List<String> providedDocuments) {
        try {
            orchestrate(query, requestId, citizenOverride, providedDocuments);
        } catch (Exception ignored) {}
    }

    public Map<String, Object> orchestrate(String query, String providedRequestId, Map<String, Object> citizenOverride) {
        return orchestrate(query, providedRequestId, citizenOverride, List.of());
    }

    public Map<String, Object> orchestrate(String query, String providedRequestId, Map<String, Object> citizenOverride, List<String> providedDocuments) {
        String requestId = (providedRequestId != null && !providedRequestId.isBlank()) ? providedRequestId : IdGenerator.genRequestId();
        CitizenProfile activeCitizen = CitizenProfile.resolveActiveCitizen(citizenOverride);
        try {
            databaseService.saveProfile(activeCitizen);
        } catch (Exception ignored) {}
        long orchStart = System.currentTimeMillis();
        String timestamp = IdGenerator.nowIso();

        eventBus.emitEvent(requestId, Map.of(
                "type", "orchestration_started",
                "requestId", requestId,
                "query", query,
                "timestamp", timestamp
        ));

        Map<String, Object> initialRecord = new LinkedHashMap<>();
        initialRecord.put("requestId", requestId);
        initialRecord.put("status", "RUNNING");
        initialRecord.put("citizen", activeCitizen);
        initialRecord.put("request", Map.of("text", query));
        initialRecord.put("timestamp", timestamp);
        initialRecord.put("tasks", List.of());
        initialRecord.put("toolCalls", List.of());
        initialRecord.put("agentActivities", List.of(Map.of("time", IdGenerator.nowTime(), "message", "Orchestrator started (" + requestId + ")")));
        initialRecord.put("applications", List.of());
        initialRecord.put("eligibleSchemes", List.of());
        initialRecord.put("requiredDocuments", Map.of("income", List.of(), "address", List.of()));
        historyStore.addRequest(initialRecord);

        try {
            long plannerStart = System.currentTimeMillis();
            eventBus.emitEvent(requestId, Map.of("type", "planner_started", "requestId", requestId, "status", "RUNNING"));

            PlanModels.ExecutionPlan plan = aiPlanner.planRequestWithAi(query, requestId);
            if (Boolean.FALSE.equals(plan.getSuccess()) && "planning".equals(plan.getStage())) {
                eventBus.emitEvent(requestId, Map.of(
                        "type", "planner_failed",
                        "requestId", requestId,
                        "status", "FAILED",
                        "errorCode", String.valueOf(plan.getErrorCode()),
                        "error", String.valueOf(plan.getMessage())
                ));
                throw new RuntimeException(plan.getErrorCode() + ": " + plan.getMessage());
            }

            long plannerDurationMs = System.currentTimeMillis() - plannerStart;
            String city = (plan.getEntities() != null && plan.getEntities().getCity() != null)
                    ? plan.getEntities().getCity() : activeCitizen.getCity();

            Map<String, Object> plannerCompletedEv = new LinkedHashMap<>();
            plannerCompletedEv.put("type", "planner_completed");
            plannerCompletedEv.put("requestId", requestId);
            plannerCompletedEv.put("planId", plan.getPlanId());
            plannerCompletedEv.put("intent", plan.getIntent());
            plannerCompletedEv.put("city", city);
            plannerCompletedEv.put("tasksCount", plan.getTasks().size());
            plannerCompletedEv.put("durationMs", plannerDurationMs);
            plannerCompletedEv.put("tasks", plan.getTasks());
            plannerCompletedEv.put("plannerMeta", plan.getPlannerMeta());
            plannerCompletedEv.put("status", "COMPLETED");
            eventBus.emitEvent(requestId, plannerCompletedEv);

            ExecutionState state = new ExecutionState(requestId, query, city, plan.getPlanId(), activeCitizen);
            state.log("Orchestrator started (" + requestId + ")");
            state.log("Planner: intent=" + plan.getIntent() + ", city=" + city + ", " + plan.getTasks().size() + " tasks");

            // ---- STAGE 1: AI SAFETY & EXECUTABILITY ANALYSIS ----
            List<String> plannedActions = plan.getTasks().stream().map(PlanModels.PlanTask::getAction).toList();
            SafetyAndDocumentGateService.SafetyReport safety = safetyGate.analyzeSafety(query, plannedActions);
            state.safetyReport = safety;
            state.log("Safety Check: safe=" + safety.safe() + ", executableByAi=" + safety.executableByAi() + ", risk=" + safety.riskLevel());
            eventBus.emitEvent(requestId, Map.of(
                    "type", "safety_analysis_completed",
                    "requestId", requestId,
                    "safe", safety.safe(),
                    "executableByAi", safety.executableByAi(),
                    "riskLevel", safety.riskLevel(),
                    "summary", safety.summary(),
                    "flags", safety.flags(),
                    "status", (safety.safe() && safety.executableByAi()) ? "PASSED" : "BLOCKED"
            ));

            if (!safety.safe() || !safety.executableByAi()) {
                long durationMs = System.currentTimeMillis() - orchStart;
                Map<String, Object> blockedResult = new LinkedHashMap<>();
                blockedResult.put("success", true);
                blockedResult.put("requestId", requestId);
                blockedResult.put("status", "BLOCKED_BY_SAFETY");
                blockedResult.put("request", Map.of("text", query, "city", city));
                blockedResult.put("citizen", activeCitizen);
                blockedResult.put("safetyAnalysis", safety);
                blockedResult.put("plan", Map.of("intent", plan.getIntent(), "entities", plan.getEntities(), "tasks", plan.getTasks(), "plannerMeta", plan.getPlannerMeta()));
                blockedResult.put("agentActivities", state.agentActivities);
                blockedResult.put("summary", Map.of("message", "⛔ " + safety.summary(), "completed", 0, "pending", 0, "failed", List.of(safety.summary()), "nextSteps", List.of(safety.summary()), "intent", plan.getIntent(), "city", city));
                blockedResult.put("durationMs", durationMs);
                blockedResult.put("timestamp", IdGenerator.nowIso());
                historyStore.addRequest(blockedResult);
                eventBus.emitEvent(requestId, Map.of("type", "orchestration_completed", "requestId", requestId, "status", "BLOCKED_BY_SAFETY", "durationMs", durationMs, "result", blockedResult, "summary", blockedResult.get("summary")));
                eventBus.cleanup(requestId, 120000L);
                return blockedResult;
            }

            // ---- STAGE 2: OFFICIAL DOCUMENT AVAILABILITY CHECK (Aadhaar / PAN / Voter ID) ----
            List<SafetyAndDocumentGateService.DocumentCheckReport> docChecks = new ArrayList<>();
            List<String> allMissing = new ArrayList<>();
            for (String act : plannedActions) {
                if (mcpClient.isMutatingTool(act)) {
                    SafetyAndDocumentGateService.DocumentCheckReport chk = safetyGate.checkDocuments(query, act, providedDocuments);
                    docChecks.add(chk);
                    state.log("Document Check (" + act + "): ready=" + chk.ready() + " — " + chk.message());
                    if (!chk.ready()) {
                        allMissing.addAll(chk.missingCategories());
                    }
                }
            }
            if (!docChecks.isEmpty()) {
                boolean allReady = allMissing.isEmpty();
                eventBus.emitEvent(requestId, Map.of(
                        "type", "document_readiness_checked",
                        "requestId", requestId,
                        "ready", allReady,
                        "checks", docChecks,
                        "missingDocuments", allMissing,
                        "status", allReady ? "READY" : "DOCUMENTS_REQUIRED"
                ));
                if (!allReady) {
                    long durationMs = System.currentTimeMillis() - orchStart;
                    String msg = "Cannot execute yet: missing required official document(s): " + String.join("; ", allMissing) + ".";
                    List<String> nextSteps = docChecks.stream().filter(c -> !c.ready()).map(SafetyAndDocumentGateService.DocumentCheckReport::message).toList();
                    Map<String, Object> docResult = new LinkedHashMap<>();
                    docResult.put("success", true);
                    docResult.put("requestId", requestId);
                    docResult.put("status", "DOCUMENTS_REQUIRED");
                    docResult.put("request", Map.of("text", query, "city", city));
                    docResult.put("citizen", activeCitizen);
                    docResult.put("safetyAnalysis", safety);
                    docResult.put("documentChecks", docChecks);
                    docResult.put("missingDocuments", allMissing);
                    docResult.put("plan", Map.of("intent", plan.getIntent(), "entities", plan.getEntities(), "tasks", plan.getTasks(), "plannerMeta", plan.getPlannerMeta()));
                    docResult.put("agentActivities", state.agentActivities);
                    docResult.put("summary", Map.of("message", "📄 " + msg, "completed", 0, "pending", allMissing.size(), "failed", List.of(), "nextSteps", nextSteps, "intent", plan.getIntent(), "city", city));
                    docResult.put("durationMs", durationMs);
                    docResult.put("timestamp", IdGenerator.nowIso());
                    historyStore.addRequest(docResult);
                    eventBus.emitEvent(requestId, Map.of("type", "orchestration_completed", "requestId", requestId, "status", "DOCUMENTS_REQUIRED", "durationMs", durationMs, "result", docResult, "summary", docResult.get("summary")));
                    eventBus.cleanup(requestId, 120000L);
                    return docResult;
                }
            }
            state.documentChecks = docChecks;

            List<String> executionOrder = runDependencyScheduler(plan.getTasks(), state);
            state.log("Execution order: " + String.join(" -> ", executionOrder));
            state.log("Orchestration completed");

            boolean awaitingApproval = state.pendingIncome != null || !state.pendingMcpActions.isEmpty();
            Map<String, Object> pendingApplication = null;
            if (!state.pendingMcpActions.isEmpty()) {
                pendingApplication = approvalService.buildPendingMcpPlan(activeCitizen, state.pendingMcpActions, state.pendingIncome, state.requiredDocuments, state.eligibleSchemes, query, city);
            } else if (state.pendingIncome != null) {
                pendingApplication = approvalService.buildPendingApplication(activeCitizen, state.requiredDocuments, state.eligibleSchemes, query, city);
            }

            String status = awaitingApproval ? "READY_FOR_REVIEW"
                    : state.failed.isEmpty() ? "COMPLETED"
                    : state.failed.size() < plan.getTasks().size() ? "PARTIAL" : "FAILED";

            Map<String, Object> summary = buildSummary(plan.getIntent(), city, state);
            long durationMs = System.currentTimeMillis() - orchStart;

            List<Map<String, Object>> taskSummaries = new ArrayList<>();
            for (PlanModels.PlanTask t : plan.getTasks()) {
                Map<String, Object> ts = new LinkedHashMap<>();
                ts.put("id", t.getId());
                ts.put("agent", t.getAgentLabel());
                ts.put("action", t.getAction());
                ts.put("tool", t.getTool());
                ts.put("status", t.getStatus());
                ts.put("dependsOn", t.getDependsOn());
                ts.put("attempts", t.getAttempts() != null ? t.getAttempts() : 1);
                if (Boolean.TRUE.equals(t.getDeferred())) ts.put("deferred", true);
                if (t.getErrorCode() != null) ts.put("errorCode", t.getErrorCode());
                if (t.getBlockedReason() != null) ts.put("blockedReason", t.getBlockedReason());
                if (Boolean.TRUE.equals(t.getRecovered())) ts.put("recovered", true);
                taskSummaries.add(ts);
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("success", true);
            result.put("requestId", requestId);
            result.put("status", status);
            result.put("approvalState", awaitingApproval ? "READY_FOR_REVIEW" : null);
            result.put("pendingApplication", pendingApplication);
            result.put("request", Map.of("text", query, "city", city));
            result.put("planner", plan.getPlannerMeta());
            result.put("plan", Map.of(
                    "intent", plan.getIntent(),
                    "entities", plan.getEntities(),
                    "tasks", plan.getTasks(),
                    "plannerMeta", plan.getPlannerMeta()
            ));
            result.put("tasks", taskSummaries);
            result.put("executionOrder", executionOrder);
            result.put("citizen", activeCitizen);
            result.put("agentActivities", state.agentActivities);
            result.put("toolCalls", state.toolCalls);
            result.put("applications", state.applications);
            result.put("eligibleSchemes", state.eligibleSchemes);
            result.put("requiredDocuments", state.requiredDocuments);
            result.put("taskResults", state.taskResults);
            result.put("knowledge", state.knowledgeResponse);
            result.put("summary", summary);
            result.put("safetyAnalysis", state.safetyReport);
            result.put("documentChecks", state.documentChecks);
            result.put("durationMs", durationMs);
            result.put("timestamp", IdGenerator.nowIso());

            historyStore.addRequest(result);

            if (awaitingApproval) {
                eventBus.emitEvent(requestId, Map.of(
                        "type", "application_ready_for_review",
                        "requestId", requestId,
                        "applicationType", pendingApplication.get("type"),
                        "status", "READY_FOR_REVIEW",
                        "pendingApplication", pendingApplication
                ));
            }

            Map<String, Object> completedEv = new LinkedHashMap<>();
            completedEv.put("type", "orchestration_completed");
            completedEv.put("requestId", requestId);
            completedEv.put("status", status);
            completedEv.put("durationMs", durationMs);
            completedEv.put("applicationsCreated", state.applications.size());
            completedEv.put("eligibleSchemesCount", state.eligibleSchemes.size());
            completedEv.put("requiredDocumentsCount", state.requiredDocuments.get("income").size() + state.requiredDocuments.get("address").size());
            completedEv.put("knowledge", state.knowledgeResponse);
            completedEv.put("result", result);
            completedEv.put("summary", summary);
            eventBus.emitEvent(requestId, completedEv);

            eventBus.cleanup(requestId, 120000L);
            return result;
        } catch (Exception fatal) {
            long durationMs = System.currentTimeMillis() - orchStart;
            Map<String, Object> failEv = new LinkedHashMap<>();
            failEv.put("type", "orchestration_failed");
            failEv.put("requestId", requestId);
            failEv.put("status", "FAILED");
            failEv.put("error", fatal.getMessage() != null ? fatal.getMessage() : "Fatal orchestration error");
            failEv.put("durationMs", durationMs);
            eventBus.emitEvent(requestId, failEv);

            historyStore.addRequest(Map.of(
                    "requestId", requestId,
                    "status", "FAILED",
                    "request", Map.of("text", query),
                    "error", String.valueOf(fatal.getMessage()),
                    "durationMs", durationMs,
                    "timestamp", IdGenerator.nowIso()
            ));
            eventBus.cleanup(requestId, 120000L);
            throw fatal;
        }
    }

    private List<String> runDependencyScheduler(List<PlanModels.PlanTask> tasks, ExecutionState state) {
        Map<String, String> statuses = new LinkedHashMap<>();
        for (PlanModels.PlanTask t : tasks) statuses.put(t.getId(), "pending");
        List<String> order = new ArrayList<>();

        while (true) {
            List<PlanModels.PlanTask> pending = tasks.stream()
                    .filter(t -> "pending".equals(statuses.get(t.getId())))
                    .toList();
            if (pending.isEmpty()) return order;

            boolean blockedAny = false;
            for (PlanModels.PlanTask t : pending) {
                String key = t.getId();
                if (!"pending".equals(statuses.get(key))) continue;
                String failedDep = t.getDependsOn().stream()
                        .filter(d -> statuses.containsKey(d) && TERMINAL_FAILURE_STATES.contains(statuses.get(d)))
                        .findFirst()
                        .orElse(null);
                if (failedDep != null) {
                    statuses.put(key, "blocked");
                    order.add(key);
                    blockedAny = true;
                    String reason = "Dependency " + failedDep + " " + statuses.get(failedDep);
                    String agentLabel = AGENT_LABELS.getOrDefault(t.getAgent(), t.getAgent());
                    t.setStatus("blocked");
                    t.setBlockedReason(reason);
                    state.failed.add(t.getAction() + " (blocked: " + reason + ")");
                    state.taskResults.put(key, Map.of("status", "blocked", "action", t.getAction(), "agent", agentLabel, "reason", reason));
                    state.log("Task " + t.getAction() + " blocked: " + reason);
                    eventBus.emitEvent(state.requestId, Map.of(
                            "type", "agent_blocked",
                            "agent", agentLabel,
                            "action", t.getAction(),
                            "taskId", key,
                            "dependsOn", t.getDependsOn(),
                            "reason", reason,
                            "status", "BLOCKED"
                    ));
                }
            }

            List<PlanModels.PlanTask> ready = tasks.stream()
                    .filter(t -> "pending".equals(statuses.get(t.getId())))
                    .filter(t -> t.getDependsOn().stream().allMatch(d -> "completed".equals(statuses.get(d))))
                    .toList();

            for (PlanModels.PlanTask t : ready) {
                String key = t.getId();
                statuses.put(key, "running");
                order.add(key);
                String finalStatus = executeSingleTask(t, state);
                if (!"completed".equals(finalStatus) && !"skipped".equals(finalStatus)) finalStatus = "failed";
                statuses.put(key, finalStatus);
            }

            if (ready.isEmpty() && !blockedAny) {
                throw new RuntimeException("ORCHESTRATION_DEPENDENCY_DEADLOCK: remaining tasks cannot execute");
            }
        }
    }

    private String executeSingleTask(PlanModels.PlanTask task, ExecutionState state) {
        String agentLabel = AGENT_LABELS.getOrDefault(task.getAgent(), task.getAgent());
        long agentStart = System.currentTimeMillis();
        String taskKey = task.getId();

        if (!AGENT_LABELS.containsKey(task.getAgent())) {
            task.setStatus("failed");
            state.failed.add(task.getAction());
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", "agent_failed", "agent", agentLabel, "action", task.getAction(),
                    "taskId", taskKey, "dependsOn", task.getDependsOn(), "error", "Agent not found", "status", "FAILED"
            ));
            return "failed";
        }

        Map<String, Object> startedEv = new LinkedHashMap<>();
        startedEv.put("type", "agent_started");
        startedEv.put("agent", agentLabel);
        startedEv.put("action", task.getAction());
        startedEv.put("taskId", taskKey);
        if (task.getTool() != null) startedEv.put("tool", task.getTool());
        startedEv.put("dependsOn", task.getDependsOn());
        startedEv.put("status", "RUNNING");
        eventBus.emitEvent(state.requestId, startedEv);

        int maxAttempts = 3;
        int attemptsMade = 0;
        AttemptOutcome outcome = null;

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            attemptsMade = attempt;
            outcome = runSingleAttempt(task, agentLabel, agentStart, state);
            if (!"failed".equals(outcome.status())) break;
            boolean canRetry = outcome.retryable() && !NON_RETRYABLE_ACTIONS.contains(task.getAction()) && attempt < maxAttempts;
            if (!canRetry) break;

            state.log("Task " + task.getAction() + " attempt " + attempt + " failed (" + outcome.errorCode() + "); retrying (" + (attempt + 1) + "/" + maxAttempts + ")");
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", "agent_retrying",
                    "agent", agentLabel,
                    "action", task.getAction(),
                    "taskId", taskKey,
                    "dependsOn", task.getDependsOn(),
                    "attempt", attempt + 1,
                    "maxAttempts", maxAttempts,
                    "errorCode", outcome.errorCode(),
                    "retryable", true,
                    "status", "RETRYING"
            ));
        }

        task.setAttempts(attemptsMade);

        if ("completed".equals(outcome.status())) {
            task.setStatus("completed");
            if (attemptsMade > 1) task.setRecovered(true);

            Map<String, Object> tr = new LinkedHashMap<>();
            tr.put("status", "completed");
            tr.put("action", task.getAction());
            tr.put("agent", agentLabel);
            tr.putAll(outcome.extra());
            tr.put("attempts", attemptsMade);
            if (attemptsMade > 1) tr.put("recovered", true);
            state.taskResults.put(taskKey, tr);

            Map<String, Object> completedEv = new LinkedHashMap<>();
            completedEv.put("type", "agent_completed");
            completedEv.put("agent", agentLabel);
            completedEv.put("action", task.getAction());
            completedEv.put("taskId", taskKey);
            completedEv.put("dependsOn", task.getDependsOn());
            completedEv.put("attempts", attemptsMade);
            if (attemptsMade > 1) completedEv.put("recovered", true);
            completedEv.put("durationMs", System.currentTimeMillis() - agentStart);
            completedEv.put("status", "COMPLETED");
            eventBus.emitEvent(state.requestId, completedEv);
            return "completed";
        }

        if ("skipped".equals(outcome.status())) {
            return "skipped";
        }

        task.setStatus("failed");
        task.setErrorCode(outcome.errorCode());
        state.failed.add(outcome.failedLabel());
        state.taskResults.put(taskKey, Map.of(
                "status", "failed", "action", task.getAction(), "agent", agentLabel,
                "error", outcome.errorMessage(), "errorCode", outcome.errorCode(),
                "retryable", outcome.retryable(), "attempts", attemptsMade
        ));
        state.log("Task " + task.getAction() + " failed after " + attemptsMade + " attempt(s): " + outcome.errorMessage());
        Map<String, Object> failEv = new LinkedHashMap<>();
        failEv.put("type", "agent_failed");
        failEv.put("agent", agentLabel);
        failEv.put("action", task.getAction());
        failEv.put("taskId", taskKey);
        failEv.put("dependsOn", task.getDependsOn());
        failEv.put("error", outcome.errorMessage());
        failEv.put("errorCode", outcome.errorCode());
        failEv.put("retryable", outcome.retryable());
        failEv.put("attempts", attemptsMade);
        failEv.put("durationMs", System.currentTimeMillis() - agentStart);
        failEv.put("status", "FAILED");
        eventBus.emitEvent(state.requestId, failEv);
        return "failed";
    }

    private record AttemptOutcome(String status, Map<String, Object> extra, String failedLabel, String errorCode, String errorMessage, boolean retryable) {
        static AttemptOutcome ok(Map<String, Object> extra) {
            return new AttemptOutcome("completed", extra != null ? extra : Map.of(), null, null, null, false);
        }
        static AttemptOutcome fail(String label, String code, String msg) {
            return new AttemptOutcome("failed", Map.of(), label, code, msg, RETRYABLE_ERROR_CODES.contains(code));
        }
        static AttemptOutcome skipped() {
            return new AttemptOutcome("skipped", Map.of(), null, null, null, false);
        }
    }

    @SuppressWarnings("unchecked")
    private AttemptOutcome runSingleAttempt(PlanModels.PlanTask task, String agentLabel, long agentStart, ExecutionState state) {
        String agent = task.getAgent();
        String action = task.getAction();
        String citizenId = state.activeCitizen.getId();

        if ("identity".equals(agent) && "verify_identity".equals(action)) {
            state.log("Identity Agent → verify_identity via MCP");
            Map<String, Object> toolRes = executeGovMcpTool("verify_identity",
                    Map.of("citizenId", citizenId, "citizenProfile", state.activeCitizen), state, "identity");
            if (Boolean.TRUE.equals(toolRes.get("success"))) {
                state.identityOk = true;
                state.log("Identity verified (simulated)");
                return AttemptOutcome.ok(Map.of("verified", true, "citizenId", citizenId));
            }
            Map<String, Object> err = (Map<String, Object>) toolRes.getOrDefault("error", Map.of());
            return AttemptOutcome.fail("Identity verification", String.valueOf(err.getOrDefault("code", "IDENTITY_VERIFICATION_FAILED")),
                    String.valueOf(err.getOrDefault("message", "Verification failed")));
        }

        if ("document".equals(agent) && "get_required_documents".equals(action)) {
            state.log("Document Agent → get_required_documents via MCP");
            String svc = String.valueOf(task.getInput().getOrDefault("service", "income_certificate"));
            Map<String, Object> r1 = executeGovMcpTool("get_required_documents", Map.of("service", "income_certificate"), state, "document");
            Map<String, Object> r2 = executeGovMcpTool("get_required_documents", Map.of("service", "address_update"), state, "document");

            if (Boolean.TRUE.equals(r1.get("success"))) {
                Map<String, Object> inner = (Map<String, Object>) r1.get("result");
                state.requiredDocuments.put("income", (List<String>) inner.getOrDefault("documents", List.of()));
            }
            if (Boolean.TRUE.equals(r2.get("success"))) {
                Map<String, Object> inner = (Map<String, Object>) r2.get("result");
                state.requiredDocuments.put("address", (List<String>) inner.getOrDefault("documents", List.of()));
            }
            if (!"income_certificate".equals(svc) && !"address_update".equals(svc)) {
                executeGovMcpTool("get_required_documents", Map.of("service", svc), state, "document");
            }
            if (Boolean.TRUE.equals(r1.get("success")) || Boolean.TRUE.equals(r2.get("success"))) {
                int totalDocs = state.requiredDocuments.get("income").size() + state.requiredDocuments.get("address").size();
                state.log("Required documents identified: " + totalDocs + " items");
                return AttemptOutcome.ok(Map.of("documents", Map.of(
                        "income", new ArrayList<>(state.requiredDocuments.get("income")),
                        "address", new ArrayList<>(state.requiredDocuments.get("address"))
                )));
            }
            return AttemptOutcome.fail("Document checklist", "DOCUMENT_LOOKUP_FAILED", "Document lookup failed");
        }

        if ("government_service".equals(agent) && "update_address".equals(action)) {
            state.log("Government Service Agent → update_address via MCP → AddressConnector");
            Map<String, Object> r = executeGovMcpTool("update_address",
                    Map.of("citizenId", citizenId, "newAddress", Map.of("city", state.city, "state", state.activeCitizen.getState())),
                    state, "government_service");
            if (Boolean.TRUE.equals(r.get("success"))) {
                Map<String, Object> inner = (Map<String, Object>) r.get("result");
                String appId = String.valueOf(inner.get("applicationId"));
                String appStatus = capitalize(String.valueOf(inner.get("status")));
                state.applications.add(Map.of("id", appId, "service", "Address Update", "status", appStatus));
                state.log("Address update submitted: " + appId);
                eventBus.emitEvent(state.requestId, Map.of(
                        "type", "application_created", "applicationId", appId,
                        "service", "Address Update", "status", appStatus
                ));
                return AttemptOutcome.ok(Map.of("applicationId", appId));
            }
            Map<String, Object> err = (Map<String, Object>) r.getOrDefault("error", Map.of());
            return AttemptOutcome.fail("Address Update", String.valueOf(err.getOrDefault("code", "ADDRESS_UPDATE_FAILED")),
                    String.valueOf(err.getOrDefault("message", "Address update failed")));
        }

        if ("government_service".equals(agent) && "apply_income_certificate".equals(action)) {
            List<String> incomeDocs = new ArrayList<>(state.requiredDocuments.get("income"));
            task.setDeferred(true);
            state.pendingIncome = Map.of("citizenId", citizenId, "documents", incomeDocs);
            state.log("Income certificate prepared for citizen review (" + incomeDocs.size() + " documents); submission deferred until approval");
            return AttemptOutcome.ok(Map.of("deferred", true, "deferredReason", "AWAITING_CITIZEN_APPROVAL"));
        }

        if ("government_service".equals(agent) && mcpClient.isExternalIdTool(action)) {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("citizenId", citizenId);
            if (state.activeCitizen.getName() != null) args.put("name", state.activeCitizen.getName());
            if (state.activeCitizen.getDob() != null) args.put("dob", state.activeCitizen.getDob());
            if (state.activeCitizen.getAddress() != null && !state.activeCitizen.getAddress().isBlank()) args.put("address", state.activeCitizen.getAddress());
            if (state.city != null && !state.city.isBlank()) args.put("city", state.city);
            if (state.activeCitizen.getState() != null) args.put("state", state.activeCitizen.getState());
            if (state.activeCitizen.getPincode() != null) args.put("pincode", state.activeCitizen.getPincode());
            if (state.activeCitizen.getMobile() != null) args.put("mobile", state.activeCitizen.getMobile());
            if (state.activeCitizen.getEmail() != null) args.put("email", state.activeCitizen.getEmail());
            if (task.getInput() != null) {
                task.getInput().forEach((k, v) -> {
                    if (v != null && !String.valueOf(v).isBlank()) args.put(k, v);
                });
            }

            if (mcpClient.isMutatingTool(action)) {
                String serverName = mcpClient.serverNameForTool(action);
                String serverKey = mcpClient.serverKeyForTool(action);
                task.setDeferred(true);
                Map<String, Object> planned = new LinkedHashMap<>();
                planned.put("taskId", task.getId());
                planned.put("server", serverKey);
                planned.put("serverName", serverName);
                planned.put("tool", action);
                planned.put("action", action);
                planned.put("description", task.getDescription());
                planned.put("arguments", args);
                state.pendingMcpActions.add(planned);
                state.log(serverName + " → " + action + " staged for approval (NOT executed yet)");
                return AttemptOutcome.ok(Map.of(
                        "deferred", true,
                        "deferredReason", "AWAITING_CITIZEN_APPROVAL",
                        "mcpServer", serverName,
                        "tool", action
                ));
            }

            // Read-only MCP tool call (lookup / status)
            String serverName = mcpClient.serverNameForTool(action);
            state.log("MCP Client → " + serverName + " → " + action);
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", "tool_started", "tool", action, "agent", agentLabel, "connector", serverName, "status", "RUNNING"
            ));
            Map<String, Object> r = mcpClient.callTool(action, args);
            boolean ok = Boolean.TRUE.equals(r.get("success"));
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", ok ? "tool_completed" : "tool_failed",
                    "tool", action, "agent", agentLabel,
                    "connector", serverName,
                    "toolCallId", String.valueOf(r.getOrDefault("toolCallId", "")),
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", r.getOrDefault("durationMs", 0)
            ));
            state.toolCalls.add(Map.of(
                    "toolCallId", String.valueOf(r.getOrDefault("toolCallId", "")),
                    "tool", action,
                    "agent", agentLabel,
                    "connector", serverName,
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", r.getOrDefault("durationMs", 0),
                    "timestamp", String.valueOf(r.getOrDefault("timestamp", IdGenerator.nowIso()))
            ));
            if (ok) {
                Map<String, Object> inner = (Map<String, Object>) r.getOrDefault("result", Map.of());
                state.log(serverName + " " + action + " succeeded");
                return AttemptOutcome.ok(Map.of("mcpResult", inner, "mcpServer", serverName));
            }
            Map<String, Object> err = (Map<String, Object>) r.getOrDefault("error", Map.of());
            return AttemptOutcome.fail(action, String.valueOf(err.getOrDefault("code", "MCP_CALL_FAILED")),
                    String.valueOf(err.getOrDefault("message", "MCP call failed")));
        }

        if ("eligibility".equals(agent) && "check_scheme_eligibility".equals(action)) {
            state.log("Eligibility Agent → get_scheme_eligibility via MCP → WelfareConnector");
            Map<String, Object> r = executeGovMcpTool("get_scheme_eligibility", Map.of("citizenId", citizenId), state, "eligibility");
            if (Boolean.TRUE.equals(r.get("success"))) {
                Map<String, Object> inner = (Map<String, Object>) r.get("result");
                state.eligibleSchemes = (List<Map<String, Object>>) inner.getOrDefault("eligible", List.of());
                state.log(state.eligibleSchemes.size() + " schemes matched");
                return AttemptOutcome.ok(Map.of("eligibleCount", state.eligibleSchemes.size()));
            }
            Map<String, Object> err = (Map<String, Object>) r.getOrDefault("error", Map.of());
            return AttemptOutcome.fail("Scheme Eligibility", String.valueOf(err.getOrDefault("code", "ELIGIBILITY_CHECK_FAILED")),
                    String.valueOf(err.getOrDefault("message", "Eligibility check failed")));
        }

        if ("status".equals(agent) && "check_application_status".equals(action)) {
            String appId = task.getInput().get("applicationId") instanceof String s ? s
                    : (!state.applications.isEmpty() ? String.valueOf(state.applications.get(0).get("id")) : "SAM-INC-20491");
            state.log("Status Agent → check_application_status (" + appId + ") via MCP");
            Map<String, Object> r = executeGovMcpTool("check_application_status", Map.of("applicationId", appId), state, "status");
            if (Boolean.TRUE.equals(r.get("success"))) {
                Map<String, Object> inner = (Map<String, Object>) r.get("result");
                state.log("Status for " + appId + ": " + inner.get("displayStatus"));
                return AttemptOutcome.ok(Map.of("applicationId", appId));
            }
            Map<String, Object> err = (Map<String, Object>) r.getOrDefault("error", Map.of());
            return AttemptOutcome.fail("Application status lookup", String.valueOf(err.getOrDefault("code", "STATUS_LOOKUP_FAILED")),
                    String.valueOf(err.getOrDefault("message", "Status lookup failed")));
        }

        if ("rag".equals(agent) && "search_knowledge".equals(action)) {
            String ragQuery = task.getInput().get("query") instanceof String s ? s : state.query;
            state.log("RAG Agent → querying knowledge layer for \"" + ragQuery + "\"");
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", "rag_started", "agent", agentLabel, "action", action,
                    "taskId", task.getId(), "dependsOn", task.getDependsOn(), "query", ragQuery
            ));
            eventBus.emitEvent(state.requestId, Map.of("type", "rag_search_started", "query", ragQuery));

            long searchStart = System.currentTimeMillis();
            Map<String, Object> ragRes = ragClient.post().uri("/api/rag/search")
                    .body(Map.of("query", ragQuery)).retrieve().body(Map.class);
            long searchMs = System.currentTimeMillis() - searchStart;

            if (ragRes != null && Boolean.TRUE.equals(ragRes.get("success"))) {
                state.knowledgeResponse = ragRes;
                int chunks = ((Number) ragRes.getOrDefault("retrievedChunks", 0)).intValue();
                String provider = String.valueOf(ragRes.getOrDefault("provider", "LocalKnowledge"));
                List<?> sources = (List<?>) ragRes.getOrDefault("sources", List.of());

                eventBus.emitEvent(state.requestId, Map.of(
                        "type", "rag_search_completed", "query", ragQuery, "retrievedChunks", chunks,
                        "durationMs", searchMs, "provider", provider, "sourcesCount", sources.size()
                ));
                Map<String, Object> ragCompletedEv = new LinkedHashMap<>();
                ragCompletedEv.put("type", "rag_completed");
                ragCompletedEv.put("agent", agentLabel);
                ragCompletedEv.put("action", action);
                ragCompletedEv.put("taskId", task.getId());
                ragCompletedEv.put("dependsOn", task.getDependsOn());
                ragCompletedEv.put("answer", ragRes.get("answer"));
                ragCompletedEv.put("sources", sources);
                ragCompletedEv.put("grounded", ragRes.get("grounded"));
                ragCompletedEv.put("retrievalLatencyMs", ragRes.get("retrievalLatencyMs"));
                ragCompletedEv.put("provider", provider);
                ragCompletedEv.put("durationMs", System.currentTimeMillis() - agentStart);
                ragCompletedEv.put("status", "COMPLETED");
                eventBus.emitEvent(state.requestId, ragCompletedEv);

                state.toolCalls.add(Map.of(
                        "toolCallId", "TOOL-RAG-" + System.currentTimeMillis(),
                        "tool", "search_knowledge",
                        "agent", "RAG Agent",
                        "connector", "RagKnowledgeConnector",
                        "status", "COMPLETED",
                        "durationMs", searchMs,
                        "timestamp", IdGenerator.nowIso()
                ));
                state.log("RAG retrieved " + chunks + " chunks (" + provider + ", " + searchMs + "ms)");
                return AttemptOutcome.ok(Map.of());
            }
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", "rag_failed", "agent", agentLabel, "action", action,
                    "taskId", task.getId(), "error", "Knowledge retrieval failed", "status", "FAILED"
            ));
            return AttemptOutcome.fail("Knowledge retrieval", "KNOWLEDGE_RETRIEVAL_FAILED", "Knowledge retrieval failed");
        }

        if ("status".equals(agent) && "aggregate_results".equals(action)) {
            state.log("Status Agent aggregating results");
            return AttemptOutcome.ok(Map.of());
        }

        task.setStatus("skipped");
        state.taskResults.put(task.getId(), Map.of("status", "skipped", "action", action, "agent", agentLabel, "attempts", 1));
        task.setAttempts(1);
        state.log("Skipped unknown task " + action);
        return AttemptOutcome.skipped();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> executeGovMcpTool(String toolName, Map<String, Object> input, ExecutionState state, String agentKey) {
        String agentLabel = AGENT_LABELS.getOrDefault(agentKey, agentKey);
        eventBus.emitEvent(state.requestId, Map.of(
                "type", "tool_started", "tool", toolName, "agent", agentLabel, "status", "RUNNING"
        ));
        Map<String, Object> toolRes = govClient.post()
                .uri("/internal/mcp/execute/{toolName}", toolName)
                .body(input)
                .retrieve()
                .body(Map.class);
        if (toolRes != null) {
            boolean ok = Boolean.TRUE.equals(toolRes.get("success"));
            eventBus.emitEvent(state.requestId, Map.of(
                    "type", ok ? "tool_completed" : "tool_failed",
                    "tool", toolName, "agent", agentLabel,
                    "connector", String.valueOf(toolRes.getOrDefault("connector", "")),
                    "toolCallId", String.valueOf(toolRes.getOrDefault("toolCallId", "")),
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", toolRes.getOrDefault("durationMs", 0)
            ));
            state.toolCalls.add(Map.of(
                    "toolCallId", String.valueOf(toolRes.getOrDefault("toolCallId", "")),
                    "tool", toolName,
                    "agent", agentLabel,
                    "connector", String.valueOf(toolRes.getOrDefault("connector", "")),
                    "status", ok ? "COMPLETED" : "FAILED",
                    "durationMs", toolRes.getOrDefault("durationMs", 0),
                    "timestamp", String.valueOf(toolRes.getOrDefault("timestamp", IdGenerator.nowIso()))
            ));
        }
        return toolRes != null ? toolRes : Map.of("success", false, "error", Map.of("code", "TOOL_EXECUTION_FAILED", "message", "No response"));
    }

    private Map<String, Object> buildSummary(String intent, String city, ExecutionState state) {
        List<String> lines = new ArrayList<>();
        lines.add("Your request has been coordinated successfully.");
        lines.add("");
        if (!state.pendingMcpActions.isEmpty()) {
            lines.add("⏸ " + state.pendingMcpActions.size() + " external ID service action(s) planned and awaiting your approval before execution.");
        }
        if (state.identityOk) lines.add("✓ Your identity was verified.");
        for (Map<String, Object> a : state.applications) {
            lines.add("✓ " + a.get("service") + " application submitted (ID: " + a.get("id") + ", Status: " + a.get("status") + ").");
        }
        if (!state.eligibleSchemes.isEmpty()) {
            lines.add("✓ " + state.eligibleSchemes.size() + " government schemes matched your profile.");
        }
        if (!state.failed.isEmpty()) {
            lines.add("");
            for (String f : state.failed) lines.add("⚠ " + f + " needs attention (partial).");
        }

        List<String> nextSteps = new ArrayList<>();
        List<String> incDocs = state.requiredDocuments.get("income");
        if (incDocs != null && !incDocs.isEmpty()) nextSteps.add("Keep ready: " + incDocs.get(0) + ".");
        state.applications.stream()
                .filter(a -> String.valueOf(a.get("service")).toLowerCase().contains("income"))
                .findFirst()
                .ifPresent(a -> nextSteps.add("Track application " + a.get("id") + " from Applications."));
        if (!state.eligibleSchemes.isEmpty()) nextSteps.add("Review the " + state.eligibleSchemes.size() + " eligible schemes.");
        if (nextSteps.isEmpty()) nextSteps.add("Track your applications from the Applications page.");

        int completed = (state.identityOk ? 1 : 0) + state.applications.size() + (!state.eligibleSchemes.isEmpty() ? 1 : 0);
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("message", String.join("\n", lines));
        summary.put("completed", completed);
        summary.put("pending", state.failed.size());
        summary.put("failed", state.failed);
        summary.put("nextSteps", nextSteps);
        summary.put("intent", intent);
        summary.put("city", city);
        return summary;
    }

    private String capitalize(String s) {
        if (s == null || s.isEmpty()) return "";
        String[] parts = s.toLowerCase().replace('_', ' ').split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
            }
        }
        return sb.toString();
    }

    private static class ExecutionState {
        final String requestId;
        final String query;
        final String city;
        final String planId;
        final CitizenProfile activeCitizen;
        final List<Map<String, Object>> agentActivities = new ArrayList<>();
        final List<Map<String, Object>> toolCalls = new ArrayList<>();
        final List<Map<String, Object>> applications = new ArrayList<>();
        final List<String> failed = new ArrayList<>();
        final Map<String, Object> taskResults = new LinkedHashMap<>();
        final Map<String, List<String>> requiredDocuments = new LinkedHashMap<>(Map.of("income", new ArrayList<>(), "address", new ArrayList<>()));
        List<Map<String, Object>> eligibleSchemes = new ArrayList<>();
        Map<String, Object> knowledgeResponse = null;
        boolean identityOk = false;
        Map<String, Object> pendingIncome = null;
        final List<Map<String, Object>> pendingMcpActions = new ArrayList<>();
        SafetyAndDocumentGateService.SafetyReport safetyReport = null;
        List<SafetyAndDocumentGateService.DocumentCheckReport> documentChecks = List.of();

        ExecutionState(String requestId, String query, String city, String planId, CitizenProfile activeCitizen) {
            this.requestId = requestId;
            this.query = query;
            this.city = city;
            this.planId = planId;
            this.activeCitizen = activeCitizen;
        }

        void log(String msg) {
            agentActivities.add(Map.of("time", IdGenerator.nowTime(), "message", msg));
        }
    }
}
