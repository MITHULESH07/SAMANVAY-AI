package ai.samanvay.rag.controller;

import ai.samanvay.rag.service.RagSearchService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class RagController {

    private final RagSearchService ragService;

    public RagController(RagSearchService ragService) {
        this.ragService = ragService;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "rag-service");
    }

    @PostMapping("/api/rag/search")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> search(@RequestBody(required = false) Map<String, Object> body) {
        Object qObj = body != null ? body.get("query") : null;
        if (!(qObj instanceof String query) || query.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("success", false, "error", "query required"));
        }
        Map<String, Object> options = body.get("options") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        Map<String, Object> result = ragService.searchKnowledge(query, options);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.putAll(result);
        return ResponseEntity.ok(out);
    }

    @GetMapping("/internal/rag/telemetry")
    public Map<String, Object> telemetry() {
        return ragService.getTelemetry();
    }

    @GetMapping("/internal/rag/health")
    public Map<String, Object> ragHealth() {
        return ragService.checkHealth();
    }
}
