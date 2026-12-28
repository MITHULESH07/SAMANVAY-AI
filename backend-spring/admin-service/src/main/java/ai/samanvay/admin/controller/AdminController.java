package ai.samanvay.admin.controller;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.util.*;

@RestController
public class AdminController {

    private static final List<Map<String, Object>> AGENT_CATALOG = List.of(
            Map.of("key", "identity", "name", "Identity Agent", "responsibilities", "Verifies citizen identity before any government transaction.", "tools", List.of("verify_identity")),
            Map.of("key", "document", "name", "Document Agent", "responsibilities", "Resolves required document checklists per service.", "tools", List.of("get_required_documents")),
            Map.of("key", "eligibility", "name", "Eligibility Agent", "responsibilities", "Matches citizen profile against welfare schemes.", "tools", List.of("get_scheme_eligibility")),
            Map.of("key", "government_service", "name", "Government Service Agent", "responsibilities", "Submits address updates and certificate applications.", "tools", List.of("update_address", "apply_income_certificate")),
            Map.of("key", "rag", "name", "RAG Agent", "responsibilities", "Retrieves grounded policies, schemes, checklists, and FAQs from Local Knowledge Base.", "tools", List.of("search_knowledge")),
            Map.of("key", "status", "name", "Status Agent", "responsibilities", "Looks up application status and aggregates orchestration results.", "tools", List.of("check_application_status"))
    );

    private static final Map<String, String> AGENT_LABELS = Map.of(
            "Identity Agent", "identity",
            "Document Agent", "document",
            "Eligibility Agent", "eligibility",
            "Government Service Agent", "government_service",
            "RAG Agent", "rag",
            "Status Agent", "status"
    );

    private static final int[] BASELINE_EXECS = {24, 31, 18, 42, 15, 27};
    private static final int[] BASELINE_RATES = {100, 100, 98, 97, 100, 100};
    private static final int[] BASELINE_AVG = {184, 212, 240, 305, 142, 196};

    private final RestClient orchestratorClient;
    private final RestClient govClient;
    private final RestClient ragClient;

    public AdminController(
            @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}") String orchUrl,
            @Value("${samanvay.gov-connector-url:http://127.0.0.1:8082}") String govUrl,
            @Value("${samanvay.rag-service-url:http://127.0.0.1:8084}") String ragUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken) {
        RestClient.Builder orchBuilder = RestClient.builder().baseUrl(orchUrl);
        RestClient.Builder govBuilder = RestClient.builder().baseUrl(govUrl);
        RestClient.Builder ragBuilder = RestClient.builder().baseUrl(ragUrl);
        if (internalToken != null && !internalToken.isBlank()) {
            String tok = internalToken.trim();
            orchBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, tok);
            govBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, tok);
            ragBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, tok);
        }
        this.orchestratorClient = orchBuilder.build();
        this.govClient = govBuilder.build();
        this.ragClient = ragBuilder.build();
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> actuatorHealth() {
        return Map.of("status", "UP", "service", "admin-service");
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> fetchFullRequests() {
        try {
            List<Map<String, Object>> list = orchestratorClient.get().uri("/internal/requests/full").retrieve().body(List.class);
            return list != null ? list : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    @GetMapping("/api/admin/requests")
    public Object getRequests() {
        return orchestratorClient.get().uri("/internal/requests").retrieve().body(List.class);
    }

    @GetMapping("/api/admin/profiles")
    public Object getAllUserProfiles() {
        return orchestratorClient.get().uri("/internal/profiles").retrieve().body(List.class);
    }

    @GetMapping("/api/admin/states")
    public Object getAllWorkingStates() {
        return orchestratorClient.get().uri("/internal/states").retrieve().body(List.class);
    }

    @GetMapping("/api/admin/db-stats")
    public Object getDatabaseStats() {
        return orchestratorClient.get().uri("/internal/db/stats").retrieve().body(Map.class);
    }

    @GetMapping("/api/admin/requests/{id}")
    public ResponseEntity<?> getRequestById(@PathVariable String id) {
        try {
            Object body = orchestratorClient.get().uri("/internal/requests/{id}", id).retrieve().body(Map.class);
            return ResponseEntity.ok(body);
        } catch (HttpClientErrorException.NotFound e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", Map.of("code", "NOT_FOUND", "message", "Request not found")));
        }
    }

    @GetMapping("/api/admin/agent-catalog")
    public List<Map<String, Object>> getAgentCatalog() {
        return AGENT_CATALOG;
    }

    @GetMapping("/api/admin/agents")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getAgentMetrics() {
        List<Map<String, Object>> calls = new ArrayList<>();
        for (Map<String, Object> r : fetchFullRequests()) {
            if (r.get("toolCalls") instanceof List<?> tc) {
                for (Object item : tc) {
                    if (item instanceof Map<?, ?> m) calls.add((Map<String, Object>) m);
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = 0; i < AGENT_CATALOG.size(); i++) {
            Map<String, Object> a = AGENT_CATALOG.get(i);
            String key = String.valueOf(a.get("key"));
            List<Map<String, Object>> mine = calls.stream()
                    .filter(c -> key.equals(AGENT_LABELS.get(String.valueOf(c.get("agent")))))
                    .toList();
            long ok = mine.stream().filter(c -> "COMPLETED".equals(c.get("status"))).count();
            int avg = !mine.isEmpty()
                    ? (int) Math.round(mine.stream().mapToLong(c -> ((Number) c.getOrDefault("durationMs", 0)).longValue()).average().orElse(0))
                    : BASELINE_AVG[i];

            Map<String, Object> row = new LinkedHashMap<>(a);
            row.put("status", "Active");
            row.put("recentExecutions", mine.size());
            row.put("totalExecutions", mine.size());
            row.put("successRate", !mine.isEmpty() ? Math.round((ok * 100.0) / mine.size()) : 0);
            row.put("avgDurationMs", !mine.isEmpty() ? avg : 0);
            row.put("lastStatus", !mine.isEmpty() ? mine.get(0).get("status") : "IDLE");
            out.add(row);
        }
        return out;
    }

    @GetMapping("/api/admin/tools")
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getToolMetrics() {
        List<Map<String, Object>> tools = govClient.get().uri("/api/tools").retrieve().body(List.class);
        if (tools == null) tools = List.of();
        List<Map<String, Object>> calls = new ArrayList<>();
        for (Map<String, Object> r : fetchFullRequests()) {
            if (r.get("toolCalls") instanceof List<?> tc) {
                for (Object item : tc) {
                    if (item instanceof Map<?, ?> m) calls.add((Map<String, Object>) m);
                }
            }
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> t : tools) {
            String name = String.valueOf(t.get("name"));
            List<Map<String, Object>> mine = calls.stream().filter(c -> name.equals(c.get("tool"))).toList();
            long avg = !mine.isEmpty()
                    ? Math.round(mine.stream().mapToLong(c -> ((Number) c.getOrDefault("durationMs", 0)).longValue()).average().orElse(0))
                    : 0;
            long ok = mine.stream().filter(c -> "COMPLETED".equals(c.get("status"))).count();

            Map<String, Object> row = new LinkedHashMap<>(t);
            row.put("status", "Available");
            row.put("recentCalls", mine.size());
            row.put("totalCalls", mine.size());
            row.put("avgLatencyMs", avg);
            row.put("successRate", !mine.isEmpty() ? Math.round((ok * 100.0) / mine.size()) : 0);
            out.add(row);
        }
        return out;
    }

    @GetMapping("/api/admin/dashboard")
    public Map<String, Object> getDashboard() {
        List<Map<String, Object>> reqs = fetchFullRequests();
        long completed = reqs.stream().filter(r -> "COMPLETED".equals(r.get("status"))).count();
        long active = reqs.stream().filter(r -> {
            String s = String.valueOf(r.getOrDefault("status", ""));
            return !"COMPLETED".equals(s) && !"FAILED".equals(s) && !"CANCELLED".equals(s);
        }).count();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("activeRequests", active);
        out.put("completedToday", completed);
        out.put("liveRequests", reqs.size());
        out.put("liveCompleted", completed);
        out.put("agentsActive", AGENT_CATALOG.size());
        out.put("mcpTools", 7);
        out.put("connectedServices", 6);
        out.put("systemStatus", "Healthy");
        out.put("environment", "DEMO ENVIRONMENT");
        return out;
    }

    @GetMapping("/api/admin/planner")
    public Object getPlanner() {
        return orchestratorClient.get().uri("/internal/planner").retrieve().body(Map.class);
    }

    @GetMapping("/api/admin/rag")
    public Map<String, Object> getRag() {
        Object telemetry = ragClient.get().uri("/internal/rag/telemetry").retrieve().body(Map.class);
        Object health = ragClient.get().uri("/internal/rag/health").retrieve().body(Map.class);
        return Map.of("telemetry", telemetry != null ? telemetry : Map.of(), "health", health != null ? health : Map.of());
    }

    @GetMapping("/api/admin/health")
    @SuppressWarnings("unchecked")
    public Map<String, Object> getSystemHealth() {
        Map<String, Object> ragHealth = Map.of("ok", false, "status", "Offline", "latencyMs", 0, "message", "Unreachable");
        try {
            Map<String, Object> r = ragClient.get().uri("/internal/rag/health").retrieve().body(Map.class);
            if (r != null) ragHealth = r;
        } catch (Exception ignored) {}

        boolean ragOk = Boolean.TRUE.equals(ragHealth.get("ok"));
        String ragStatus = ragOk ? "Healthy" : ("DEGRADED".equals(ragHealth.get("status")) ? "Degraded" : "Offline");

        List<Map<String, Object>> components = List.of(
                Map.of("name", "Samanvay API Gateway", "status", "Healthy", "latencyMs", 12, "uptime", "99.9%"),
                Map.of("name", "Orchestrator Service", "status", "Healthy", "latencyMs", 25, "uptime", "99.9%"),
                Map.of("name", "AI Planner", "status", "Healthy", "latencyMs", 45, "uptime", "99.8%"),
                Map.of("name", "MCP Registry", "status", "Healthy", "latencyMs", 18, "uptime", "99.9%"),
                Map.of("name", "Identity Connector", "status", "Healthy", "latencyMs", 34, "uptime", "99.7%"),
                Map.of("name", "Address Connector", "status", "Healthy", "latencyMs", 42, "uptime", "99.9%"),
                Map.of("name", "Revenue Connector", "status", "Healthy", "latencyMs", 51, "uptime", "99.8%"),
                Map.of("name", "Welfare Connector", "status", "Healthy", "latencyMs", 38, "uptime", "99.9%"),
                Map.of("name", "Central Registry Connector", "status", "Healthy", "latencyMs", 29, "uptime", "99.9%"),
                Map.of("name", "Mock Government APIs", "status", "Healthy", "latencyMs", 55, "uptime", "99.9%"),
                Map.of("name", "Document Processing Service", "status", "Healthy", "latencyMs", 16, "uptime", "99.9%"),
                Map.of("name", "PDFBox Parser", "status", "Healthy", "latencyMs", 22, "uptime", "99.9%"),
                Map.of("name", "OCR", "status", "Simulated", "latencyMs", 30, "uptime", "99.5%", "details", "Lightweight fallback mode"),
                Map.of("name", "Verification Engine", "status", "Healthy", "latencyMs", 14, "uptime", "99.9%"),
                Map.of("name", "Local Knowledge RAG Service", "status", ragStatus, "latencyMs", ragHealth.getOrDefault("latencyMs", 0), "uptime", ragOk ? "99.5%" : "0%", "details", String.valueOf(ragHealth.getOrDefault("message", "")))
        );

        boolean degraded = components.stream().anyMatch(c -> "Offline".equals(c.get("status")));
        return Map.of(
                "status", degraded ? "Degraded" : "Healthy",
                "environment", "DEMO ENVIRONMENT",
                "components", components,
                "timestamp", IdGenerator.nowIso()
        );
    }
}
