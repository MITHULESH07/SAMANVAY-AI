package ai.samanvay.orchestrator.controller;

import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.orchestrator.ai.AiPlannerService;
import ai.samanvay.orchestrator.ai.LlmClientService;
import ai.samanvay.orchestrator.ai.PlannerEvaluationService;
import ai.samanvay.orchestrator.data.RequestHistoryStore;
import ai.samanvay.orchestrator.events.OrchestrationEventBus;
import ai.samanvay.orchestrator.service.ApprovalService;
import ai.samanvay.orchestrator.service.ExternalMcpClientService;
import ai.samanvay.orchestrator.service.OrchestratorService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

    public OrchestratorController(
            OrchestratorService orchestratorService,
            ApprovalService approvalService,
            ExternalMcpClientService mcpClientService,
            AiPlannerService aiPlannerService,
            PlannerEvaluationService evaluationService,
            LlmClientService llmClientService,
            OrchestrationEventBus eventBus,
            RequestHistoryStore historyStore) {
        this.orchestratorService = orchestratorService;
        this.approvalService = approvalService;
        this.mcpClientService = mcpClientService;
        this.aiPlannerService = aiPlannerService;
        this.evaluationService = evaluationService;
        this.llmClientService = llmClientService;
        this.eventBus = eventBus;
        this.historyStore = historyStore;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "orchestrator-service");
    }

    @PostMapping("/api/orchestrate")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> startOrchestration(@RequestBody(required = false) Map<String, Object> body) {
        Object qObj = body != null ? body.get("query") : null;
        if (!(qObj instanceof String query) || query.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("success", false, "error", Map.of("code", "INVALID_INPUT", "message", "query (string) required")));
        }
        Map<String, Object> citizenOverride = body.get("citizen") instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
        List<String> providedDocuments = List.of();
        Object docsObj = body.get("documents") != null ? body.get("documents")
                : (body.get("providedDocuments") != null ? body.get("providedDocuments") : body.get("uploadedDocuments"));
        if (docsObj instanceof List<?> rawList) {
            providedDocuments = rawList.stream().filter(java.util.Objects::nonNull).map(String::valueOf).toList();
        }
        String requestId = IdGenerator.genRequestId();
        orchestratorService.startOrchestrationAsync(query, requestId, citizenOverride, providedDocuments);
        return ResponseEntity.ok(Map.of("success", true, "requestId", requestId, "status", "RUNNING"));
    }

    @GetMapping(value = "/api/orchestrate/{requestId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> streamEvents(@PathVariable String requestId) {
        SseEmitter emitter = eventBus.subscribe(requestId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-transform")
                .header("X-Accel-Buffering", "no")
                .body(emitter);
    }

    @GetMapping("/api/orchestrate/{requestId}")
    public ResponseEntity<?> getOrchestrationState(@PathVariable String requestId) {
        Map<String, Object> record = historyStore.getById(requestId);
        if (record == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", Map.of("code", "NOT_FOUND", "message", "Request not found")));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.putAll(record);
        return ResponseEntity.ok(out);
    }

    @PostMapping("/api/orchestrate/{requestId}/approve")
    public ResponseEntity<?> approve(@PathVariable String requestId) {
        try {
            Map<String, Object> res = approvalService.approveRequest(requestId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.put("alreadySubmitted", Boolean.TRUE.equals(res.get("alreadySubmitted")));
            out.put("application", res.get("application"));
            return ResponseEntity.ok(out);
        } catch (ApprovalService.ApprovalException ae) {
            return ResponseEntity.status(ae.getStatusCode())
                    .body(Map.of("success", false, "error", Map.of("code", ae.getCode(), "message", ae.getMessage())));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", Map.of("code", "APPROVAL_FAILED", "message", e.getMessage() != null ? e.getMessage() : "Approval failed")));
        }
    }

    @PostMapping("/api/orchestrate/{requestId}/reject")
    public ResponseEntity<?> reject(@PathVariable String requestId) {
        try {
            Map<String, Object> res = approvalService.rejectRequest(requestId);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.putAll(res);
            return ResponseEntity.ok(out);
        } catch (ApprovalService.ApprovalException ae) {
            return ResponseEntity.status(ae.getStatusCode())
                    .body(Map.of("success", false, "error", Map.of("code", ae.getCode(), "message", ae.getMessage())));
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
    public void emitInternalEvent(@PathVariable String requestId, @RequestBody Map<String, Object> event) {
        eventBus.emitEvent(requestId, event);
    }

    @GetMapping("/internal/requests")
    public List<Map<String, Object>> internalRequests() {
        return historyStore.getSummaries();
    }

    @GetMapping("/internal/requests/full")
    public List<Map<String, Object>> internalRequestsFull() {
        return historyStore.getAllFull();
    }

    @GetMapping("/internal/requests/{id}")
    public ResponseEntity<?> internalRequestById(@PathVariable String id) {
        Map<String, Object> r = historyStore.getById(id);
        if (r == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", Map.of("code", "NOT_FOUND", "message", "Request not found")));
        }
        return ResponseEntity.ok(r);
    }

    @GetMapping("/internal/planner")
    public Map<String, Object> internalPlanner() {
        return Map.of("stats", evaluationService.getPlannerStats(), "config", llmClientService.getLlmMetadata());
    }
}
