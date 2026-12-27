package ai.samanvay.orchestrator.controller;

import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.ai.AiPlannerService;
import ai.samanvay.orchestrator.ai.LlmClientService;
import ai.samanvay.orchestrator.ai.PlannerEvaluationService;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.data.RequestHistoryStore;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import ai.samanvay.orchestrator.events.OrchestrationEventBus;
import ai.samanvay.orchestrator.service.ApprovalService;
import ai.samanvay.orchestrator.service.ExternalMcpClientService;
import ai.samanvay.orchestrator.service.OrchestratorService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class OrchestratorController {

    private final OrchestratorService orchestratorService;
    private final ApprovalService approvalService;
    private final ExternalMcpClientService mcpClientService;
    private final AiPlannerService aiPlannerService;
    private final PlannerEvaluationService evaluationService;
    private final LlmClientService llmClientService;
    private final OrchestrationEventBus eventBus;
    private final RequestHistoryStore historyStore;
    private final SamanvayDatabaseService db;

    public OrchestratorController(
            OrchestratorService orchestratorService,
            ApprovalService approvalService,
            ExternalMcpClientService mcpClientService,
            AiPlannerService aiPlannerService,
            PlannerEvaluationService evaluationService,
            LlmClientService llmClientService,
            OrchestrationEventBus eventBus,
            RequestHistoryStore historyStore,
            SamanvayDatabaseService db) {
        this.orchestratorService = orchestratorService;
        this.approvalService = approvalService;
        this.mcpClientService = mcpClientService;
        this.aiPlannerService = aiPlannerService;
        this.evaluationService = evaluationService;
        this.llmClientService = llmClientService;
        this.eventBus = eventBus;
        this.historyStore = historyStore;
        this.db = db;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "orchestrator-service");
    }

    @PostMapping("/api/orchestrate")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> startOrchestration(@RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        Object qObj = body != null ? body.get("query") : null;
        if (!(qObj instanceof String query) || query.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(AuthDtos.ApiErrorResponse.of("INVALID_INPUT", "query (string) required"));
        }

        // Derive citizen identity STRICTLY from verified JWT principal.
        // Reject any attempt to impersonate another citizen via body.citizen.citizenId / id.
        Map<String, Object> suppliedCitizen = body.get("citizen") instanceof Map<?, ?> m
                ? new LinkedHashMap<>((Map<String, Object>) m) : new LinkedHashMap<>();
        String suppliedId = suppliedCitizen.get("citizenId") instanceof String s ? s.trim()
                : (suppliedCitizen.get("id") instanceof String s2 ? s2.trim() : "");
        if (!suppliedId.isEmpty() && !principal.isOwner(suppliedId)) {
            db.writeAuditLog(principal.userId(), "IMPERSONATION_ATTEMPT", "ORCHESTRATION", suppliedId, "DENIED",
                    Map.of("reason", "citizenId mismatch"));
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Cannot initiate workflow on behalf of another citizen."));
        }
        suppliedCitizen.put("citizenId", principal.userId());
        suppliedCitizen.put("id", principal.userId());
        if (!principal.fullName().isBlank()) suppliedCitizen.putIfAbsent("name", principal.fullName());
        if (!principal.email().isBlank()) suppliedCitizen.putIfAbsent("email", principal.email());

        List<String> providedDocuments = List.of();
        Object docsObj = body.get("documents") != null ? body.get("documents")
                : (body.get("providedDocuments") != null ? body.get("providedDocuments") : body.get("uploadedDocuments"));
        if (docsObj instanceof List<?> rawList) {
            providedDocuments = rawList.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
        }
        String requestId = IdGenerator.genRequestId();
        orchestratorService.startOrchestrationAsync(query, requestId, suppliedCitizen, providedDocuments);
        return ResponseEntity.ok(Map.of("success", true, "requestId", requestId, "status", "RUNNING"));
    }

    @GetMapping(value = "/api/orchestrate/{requestId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<?> streamEvents(@PathVariable String requestId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        Map<String, Object> record = historyStore.getById(requestId);
        if (record != null && !canReadRecord(principal, record)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Not authorized to view this request stream."));
        }
        SseEmitter emitter = eventBus.subscribe(requestId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    @GetMapping("/api/orchestrate/{requestId}")
    public ResponseEntity<?> getOrchestrationState(@PathVariable String requestId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Request not found"));
        }
        if (!canReadRecord(principal, record)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Not authorized to view this orchestration request."));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.putAll(record);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/orchestrate/{requestId}/approve")
    public ResponseEntity<?> approve(@PathVariable String requestId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Request not found"));
        }
        // Strictly owner-only: ADMIN role must NOT automatically approve citizen operations without citizen consent
        if (!isRecordOwner(principal, record)) {
            db.writeAuditLog(principal.userId(), "APPROVE_DENIED", "ORCHESTRATION", requestId, "FORBIDDEN",
                    Map.of("reason", "caller is not owning citizen"));
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Only the owning citizen may approve this request."));
        }
        try {
            Map<String, Object> res = approvalService.approveRequest(requestId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.put("alreadySubmitted", Boolean.TRUE.equals(res.get("alreadySubmitted")));
            out.put("application", res.get("application"));
            return ResponseEntity.ok(out);
        } catch (ApprovalService.ApprovalException ae) {
            return ResponseEntity.status(ae.getStatusCode())
                    .body(AuthDtos.ApiErrorResponse.of(ae.getCode(), ae.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(AuthDtos.ApiErrorResponse.of("APPROVAL_FAILED", e.getMessage() != null ? e.getMessage() : "Approval failed"));
        }
    }

    @PostMapping("/api/orchestrate/{requestId}/reject")
    public ResponseEntity<?> reject(@PathVariable String requestId) {
        AuthPrincipal principal = CitizenJwtFilter.currentPrincipal();
        if (principal == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
        }
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Request not found"));
        }
        if (!isRecordOwner(principal, record)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Only the owning citizen may reject this request."));
        }
        try {
            Map<String, Object> res = approvalService.rejectRequest(requestId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.putAll(res);
            return ResponseEntity.ok(out);
        } catch (ApprovalService.ApprovalException ae) {
            return ResponseEntity.status(ae.getStatusCode())
                    .body(AuthDtos.ApiErrorResponse.of(ae.getCode(), ae.getMessage()));
        }
    }

    @GetMapping("/api/mcp/servers")
    public Map<String, Object> listMcpServers() {
        List<Map<String, Object>> servers = mcpClientService.listAllServersAndTools();
        return Map.of("success", true, "servers", servers);
    }

    @PostMapping("/api/agents/plan")
    public ResponseEntity<?> plan(@RequestBody(required = false) Map<String, Object> body) {
        String query = body != null && body.get("query") instanceof String s ? s : "";
        PlanModels.ExecutionPlan plan = aiPlannerService.planRequestWithAi(query, null);
        PlanModels.ExecutionPlan legacy = aiPlannerService.planLegacyTasks(query);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("intent", plan.getIntent());
        out.put("entities", plan.getEntities());
        out.put("tasks", plan.getTasks());
        out.put("plannerMeta", plan.getPlannerMeta());
        out.put("legacyTasks", legacy);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/internal/events/{requestId}")
    @PreAuthorize("hasRole('INTERNAL')")
    public void emitInternalEvent(@PathVariable String requestId, @RequestBody Map<String, Object> event) {
        eventBus.emitEvent(requestId, event);
    }

    @GetMapping("/internal/requests")
    @PreAuthorize("hasRole('INTERNAL')")
    public List<Map<String, Object>> internalRequests() {
        return historyStore.getSummaries();
    }

    @GetMapping("/internal/requests/full")
    @PreAuthorize("hasRole('INTERNAL')")
    public List<Map<String, Object>> internalRequestsFull() {
        return historyStore.getAllFull();
    }

    @GetMapping("/internal/requests/{id}")
    @PreAuthorize("hasRole('INTERNAL')")
    public ResponseEntity<?> internalRequestById(@PathVariable String id) {
        Map<String, Object> r = historyStore.getById(id);
        if (r == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", "Request not found"));
        }
        return ResponseEntity.ok(r);
    }

    @GetMapping("/internal/planner")
    @PreAuthorize("hasRole('INTERNAL')")
    public Map<String, Object> internalPlanner() {
        return Map.of("stats", evaluationService.getPlannerStats(), "config", llmClientService.getLlmMetadata());
    }

    private boolean canReadRecord(AuthPrincipal principal, Map<String, Object> record) {
        return isRecordOwner(principal, record) || principal.isAdmin() || principal.isOperator();
    }

    @SuppressWarnings("unchecked")
    private boolean isRecordOwner(AuthPrincipal principal, Map<String, Object> record) {
        Object citizen = record.get("citizen");
        String ownerId = null;
        if (citizen instanceof ai.samanvay.common.model.CitizenProfile cp) {
            ownerId = cp.getId();
        } else if (citizen instanceof Map<?, ?> m) {
            Object idObj = ((Map<String, Object>) m).get("id");
            if (idObj == null) idObj = ((Map<String, Object>) m).get("citizenId");
            if (idObj != null) ownerId = String.valueOf(idObj);
        }
        return principal.isOwner(ownerId);
    }
}
