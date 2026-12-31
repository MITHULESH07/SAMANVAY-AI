package ai.samanvay.admin.controller;

import ai.samanvay.common.util.IdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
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

    private static final Logger log = LoggerFactory.getLogger(AdminController.class);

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
    private final java.util.concurrent.ExecutorService healthExecutor = java.util.concurrent.Executors.newFixedThreadPool(12);
    @Value("${samanvay.health.probe-timeout-ms:2000}")
    private long probeTimeoutMs;
    @Value("${samanvay.health.overall-timeout-ms:3500}")
    private long overallTimeoutMs;
    private final java.net.http.HttpClient probeClient = java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(2))
            .build();
    private final Map<String, String> lastSuccessByService = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile Map<String, Object> cachedHealthResponse = null;
    private volatile long cachedHealthAtMs = 0L;
    private static final long HEALTH_CACHE_TTL_MS = 10_000L;

    @Value("${samanvay.gateway-url:http://127.0.0.1:3001}")
    private String gatewayUrl;
    @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}")
    private String orchestratorUrl;
    @Value("${samanvay.gov-connector-url:http://127.0.0.1:8082}")
    private String govConnectorUrl;
    @Value("${samanvay.document-service-url:http://127.0.0.1:8083}")
    private String documentServiceUrl;
    @Value("${samanvay.rag-service-url:http://127.0.0.1:8084}")
    private String ragServiceUrl;
    @Value("${samanvay.voice-service-url:http://127.0.0.1:8085}")
    private String voiceServiceUrl;
    @Value("${samanvay.aadhaar-service-url:http://127.0.0.1:8091}")
    private String aadhaarServiceUrl;
    @Value("${samanvay.pan-service-url:http://127.0.0.1:8092}")
    private String panServiceUrl;
    @Value("${samanvay.voter-id-service-url:http://127.0.0.1:8093}")
    private String voterIdServiceUrl;
    @Value("${samanvay.voice-python-url:http://127.0.0.1:8001}")
    private String voicePythonUrl;
    @Value("${samanvay.chroma-python-url:http://127.0.0.1:8002}")
    private String chromaPythonUrl;

    @Autowired
    public AdminController(
            @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}") String orchUrl,
            @Value("${samanvay.gov-connector-url:http://127.0.0.1:8082}") String govUrl,
            @Value("${samanvay.rag-service-url:http://127.0.0.1:8084}") String ragUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken,
            Environment env) {
        String[] profiles = env != null ? env.getActiveProfiles() : new String[0];
        String resolvedInternal = ai.samanvay.common.security.SecretValidation.resolveInternalServiceToken(
                internalToken, profiles, "admin-service", log::warn);
        RestClient.Builder orchBuilder = RestClient.builder().baseUrl(orchUrl);
        RestClient.Builder govBuilder = RestClient.builder().baseUrl(govUrl);
        RestClient.Builder ragBuilder = RestClient.builder().baseUrl(ragUrl);
        if (!resolvedInternal.isBlank()) {
            orchBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, resolvedInternal);
            govBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, resolvedInternal);
            ragBuilder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, resolvedInternal);
        }
        this.orchestratorClient = orchBuilder.build();
        this.govClient = govBuilder.build();
        this.ragClient = ragBuilder.build();
    }

    public AdminController(String orchUrl, String govUrl, String ragUrl, String internalToken) {
        this(orchUrl, govUrl, ragUrl, internalToken, null);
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
    public Map<String, Object> getSystemHealth() {
        long now = System.currentTimeMillis();
        Map<String, Object> cached = cachedHealthResponse;
        if (cached != null && (now - cachedHealthAtMs) < HEALTH_CACHE_TTL_MS) {
            return cached;
        }

        List<java.util.AbstractMap.SimpleEntry<String, String>> targets = List.of(
                new java.util.AbstractMap.SimpleEntry<>("API Gateway", gatewayUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Orchestrator Service", orchestratorUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Admin Service", "SELF"),
                new java.util.AbstractMap.SimpleEntry<>("Government Connector", govConnectorUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Document Service", documentServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("RAG Service", ragServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Voice Service", voiceServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Aadhaar Service (MCP)", aadhaarServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("PAN Service (MCP)", panServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Voter ID Service (MCP)", voterIdServiceUrl + "/actuator/health"),
                new java.util.AbstractMap.SimpleEntry<>("Python Voice Server", voicePythonUrl + "/health"),
                new java.util.AbstractMap.SimpleEntry<>("Python ChromaDB Server", chromaPythonUrl + "/health")
        );

        long probeStart = System.currentTimeMillis();
        List<java.util.concurrent.CompletableFuture<Map<String, Object>>> futures = targets.stream()
                .map(entry -> java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> "SELF".equals(entry.getValue())
                                ? selfHealthComponent(entry.getKey())
                                : probeService(entry.getKey(), entry.getValue()),
                        healthExecutor))
                .toList();

        try {
            java.util.concurrent.CompletableFuture
                    .allOf(futures.toArray(new java.util.concurrent.CompletableFuture[0]))
                    .get(Math.max(500L, overallTimeoutMs), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            // Individual incomplete probes are reported as UNKNOWN below without blocking the response
        }

        List<Map<String, Object>> components = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            java.util.concurrent.CompletableFuture<Map<String, Object>> f = futures.get(i);
            if (f.isDone() && !f.isCompletedExceptionally()) {
                components.add(f.join());
            } else {
                String name = targets.get(i).getKey();
                Map<String, Object> timeoutComp = new LinkedHashMap<>();
                timeoutComp.put("name", name);
                timeoutComp.put("status", "UNKNOWN");
                timeoutComp.put("latencyMs", System.currentTimeMillis() - probeStart);
                timeoutComp.put("lastChecked", IdGenerator.nowIso());
                timeoutComp.put("lastSuccess", lastSuccessByService.getOrDefault(name, ""));
                timeoutComp.put("error", "Probe exceeded overall timeout (" + overallTimeoutMs + "ms)");
                components.add(timeoutComp);
                f.cancel(true);
            }
        }

        long totalDurationMs = System.currentTimeMillis() - probeStart;
        long downCount = components.stream().filter(c -> "DOWN".equals(c.get("status"))).count();
        long degradedCount = components.stream().filter(c -> "DEGRADED".equals(c.get("status")) || "UNKNOWN".equals(c.get("status"))).count();
        String overall = downCount == components.size() ? "DOWN" : (downCount > 0 || degradedCount > 0 ? "DEGRADED" : "UP");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", overall);
        result.put("environment", "LOCAL / SIMULATED SERVICES");
        result.put("components", components);
        result.put("concurrent", true);
        result.put("totalProbeDurationMs", totalDurationMs);
        result.put("cachedTtlSeconds", HEALTH_CACHE_TTL_MS / 1000);
        result.put("timestamp", IdGenerator.nowIso());

        cachedHealthResponse = result;
        cachedHealthAtMs = now;
        return result;
    }

    private Map<String, Object> selfHealthComponent(String name) {
        String now = IdGenerator.nowIso();
        lastSuccessByService.put(name, now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("status", "UP");
        m.put("latencyMs", 0);
        m.put("lastChecked", now);
        m.put("lastSuccess", now);
        m.put("details", "Self health check responding");
        return m;
    }

    private Map<String, Object> probeService(String name, String url) {
        String checkedAt = IdGenerator.nowIso();
        long start = System.currentTimeMillis();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("endpoint", url);
        m.put("lastChecked", checkedAt);
        try {
            java.net.http.HttpRequest req = java.net.http.HttpRequest.newBuilder()
                    .uri(java.net.URI.create(url))
                    .timeout(java.time.Duration.ofMillis(Math.max(250L, probeTimeoutMs)))
                    .GET()
                    .build();
            java.net.http.HttpResponse<String> resp = probeClient.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            long latency = System.currentTimeMillis() - start;
            m.put("latencyMs", latency);
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                m.put("status", latency > 1500 ? "DEGRADED" : "UP");
                lastSuccessByService.put(name, checkedAt);
                m.put("lastSuccess", checkedAt);
                m.put("details", "HTTP " + resp.statusCode());
            } else {
                m.put("status", "DEGRADED");
                m.put("lastSuccess", lastSuccessByService.getOrDefault(name, ""));
                m.put("error", "Unexpected HTTP " + resp.statusCode());
            }
        } catch (Exception e) {
            long latency = System.currentTimeMillis() - start;
            m.put("status", "DOWN");
            m.put("latencyMs", latency);
            m.put("lastSuccess", lastSuccessByService.getOrDefault(name, ""));
            m.put("error", e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : ""));
        }
        return m;
    }
}
