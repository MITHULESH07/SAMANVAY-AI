package ai.samanvay.orchestrator.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

@Service
public class LlmClientService {

    public record LlmConfig(String provider, String model, String apiKey, String baseUrl, double temperature, boolean configured) {}

    private static final String SYSTEM_PROMPT = """
            You are the AI Planning Component of Samanvay AI — India's multi-agent government service coordination platform.

            Your ONLY responsibility is to understand a citizen's request in natural language and generate a safe, minimal, structured task EXECUTION PLAN as JSON.
            You are generating an execution plan, NOT answering the citizen directly. Never write a conversational reply — output only the plan object.

            1. AGENTS, ACTIONS AND TOOLS (closed world — use ONLY these, never invent new ones):
               - "identity": verifies citizen identity. ONLY action: "verify_identity" (tool: "verify_identity").
               - "document": identifies required document checklists. ONLY action: "get_required_documents" (tool: "get_required_documents", input: { service: "income_certificate" | "address_update" }).
               - "government_service": submits government service actions and calls external MCP servers (Aadhaar, PAN, Voter ID).
                 Core actions: "update_address" (tool: "update_address"), "apply_income_certificate" (tool: "apply_income_certificate").
                 Aadhaar MCP Server actions (apply/update REQUIRE user approval before execution):
                   * "aadhaar_lookup" (tool: "aadhaar_lookup", input: { citizenId })
                   * "aadhaar_apply" (tool: "aadhaar_apply", input: { citizenId, name, dob, address, city, mobile })
                   * "aadhaar_update" (tool: "aadhaar_update", input: { citizenId, address, city, state, pincode, mobile, email, name })
                   * "aadhaar_status" (tool: "aadhaar_status", input: { applicationId })
                 PAN MCP Server actions (apply/update REQUIRE user approval before execution):
                   * "pan_lookup" (tool: "pan_lookup", input: { citizenId })
                   * "pan_apply" (tool: "pan_apply", input: { citizenId, name, dob, address, city, mobile })
                   * "pan_update" (tool: "pan_update", input: { citizenId, name, dob, address, city, state, pincode, mobile, email })
                   * "pan_status" (tool: "pan_status", input: { applicationId })
                 Voter ID (EPIC) MCP Server actions (apply/update REQUIRE user approval before execution):
                   * "voter_lookup" (tool: "voter_lookup", input: { citizenId })
                   * "voter_apply" (tool: "voter_apply", input: { citizenId, name, dob, constituency, address, city, mobile })
                   * "voter_update" (tool: "voter_update", input: { citizenId, name, constituency, address, city, state, pincode, mobile })
                   * "voter_status" (tool: "voter_status", input: { applicationId })
               - "eligibility": checks matching welfare schemes. ONLY action: "check_scheme_eligibility" (tool: "get_scheme_eligibility").
               - "rag": knowledge & guidelines retrieval. ONLY action: "search_knowledge" (tool: "search_knowledge", input: { query: "<citizen question>" }).
               - "status": checks application status or aggregates results. ONLY actions: "check_application_status" (tool: "check_application_status", input: { applicationId: "SAM-..." }) and "aggregate_results" (tool: null, internal step).

               Each task MUST use an action that belongs to its agent (e.g. NEVER assign tool "apply_income_certificate" to agent "identity"). Any other combination is rejected.

            2. PLAN SHAPE (strict JSON):
               {
                 "intent": "<one of the allowed intents>",
                 "entities": { "city": "<city or null>", "applicationId": "<SAM id or null>", "services": [] },
                 "tasks": [
                   {
                     "taskId": "TASK-001",
                     "agent": "identity",
                     "action": "verify_identity",
                     "tool": "verify_identity",
                     "description": "Verify citizen identity",
                     "input": {},
                     "dependsOn": []
                   }
                 ]
               }

            3. ORDER AND DEPENDENCIES:
               - "identity" (verify_identity) is ALWAYS the first task (TASK-001, dependsOn: []).
               - A "document" checklist task comes before any "government_service" submission and dependsOn the identity task.
               - "government_service" submissions dependOn the document task (or identity when no checklist is needed).
               - "eligibility" dependsOn identity; it does NOT need to wait for submissions.
               - "rag" (search_knowledge) dependsOn identity only; it runs independently of submissions.
               - "status" with "aggregate_results" (tool: null) is ALWAYS the last task and dependsOn the task before it.
               - Independent tasks must NOT unnecessarily depend on each other — keep dependsOn minimal.

            4. ALLOWED INTENTS:
               - "MULTI_SERVICE_REQUEST", "UPDATE_ADDRESS", "APPLY_CERTIFICATE", "CHECK_ELIGIBILITY", "TRACK_APPLICATION", "DOCUMENT_INFO", "KNOWLEDGE_QUERY", "AADHAAR_SERVICE", "PAN_SERVICE", "VOTER_ID_SERVICE", "ID_SERVICES_MULTI", "UNKNOWN"

            5. PROHIBITIONS:
               - NEVER invent agent names, tool names, actions, services, or departments.
               - Return ONLY valid structured JSON conforming to the schema — no prose, no markdown fences.""";

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public LlmClientService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public LlmConfig getLlmConfig() {
        String provider = envOr("LLM_PROVIDER", "openai").toLowerCase();
        String defaultBaseUrl = "https://api.openai.com/v1";
        String defaultModel = "gpt-4o-mini";

        switch (provider) {
            case "openrouter" -> {
                defaultBaseUrl = "https://openrouter.ai/api/v1";
                defaultModel = "openai/gpt-4o-mini";
            }
            case "groq" -> {
                defaultBaseUrl = "https://api.groq.com/openai/v1";
                defaultModel = "llama-3.3-70b-versatile";
            }
            case "gemini" -> {
                defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai";
                defaultModel = "gemini-2.5-flash";
            }
            case "ollama" -> {
                defaultBaseUrl = "http://127.0.0.1:11434/v1";
                defaultModel = "gemma4:latest";
            }
            default -> {}
        }

        String model = envOr("LLM_MODEL", defaultModel);
        String apiKey = firstNonEmpty(
                System.getenv("LLM_API_KEY"),
                System.getenv("GEMINI_API_KEY"),
                System.getenv("GOOGLE_API_KEY"),
                System.getenv("OPENROUTER_API_KEY"),
                System.getenv("OPENAI_API_KEY"),
                System.getenv("GROQ_API_KEY")
        );
        if ("ollama".equals(provider) && (apiKey == null || apiKey.isBlank())) {
            apiKey = "ollama";
        }
        String baseUrl = envOr("LLM_BASE_URL", defaultBaseUrl);
        double temperature = 0.0;
        try {
            String tempStr = System.getenv("LLM_TEMPERATURE");
            if (tempStr != null && !tempStr.isBlank()) temperature = Double.parseDouble(tempStr);
        } catch (NumberFormatException ignored) {}

        boolean configured = apiKey != null && !apiKey.trim().isEmpty();
        return new LlmConfig(provider, model, apiKey != null ? apiKey : "", baseUrl, temperature, configured);
    }

    public boolean isLlmConfigured() {
        return getLlmConfig().configured();
    }

    public Map<String, Object> getLlmMetadata() {
        LlmConfig cfg = getLlmConfig();
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("provider", cfg.provider());
        meta.put("model", cfg.model());
        meta.put("isConfigured", cfg.configured());
        meta.put("temperature", cfg.temperature());
        meta.put("baseUrl", cfg.baseUrl() != null && !cfg.baseUrl().isBlank() ? cfg.baseUrl() : "default");
        return meta;
    }

    @SuppressWarnings("unchecked")
    public String runPlannerChain(String query) throws Exception {
        LlmConfig cfg = getLlmConfig();
        if (!cfg.configured()) {
            throw new IllegalStateException("LLM not configured");
        }
        String endpoint = cfg.baseUrl().replaceAll("/+$", "") + "/chat/completions";
        String userPrompt = "Citizen Request: \"" + query + "\"\n\nExtract the intent, relevant entities (such as city or applicationId), and create the structured ordered task plan with minimal tasks and correct dependsOn edges. Return ONLY the JSON plan object.";

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", cfg.model());
        payload.put("temperature", cfg.temperature());
        payload.put("messages", List.of(
                Map.of("role", "system", "content", SYSTEM_PROMPT),
                Map.of("role", "user", "content", userPrompt)
        ));

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + cfg.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)));

        if ("openrouter".equals(cfg.provider()) || cfg.baseUrl().contains("openrouter.ai")) {
            reqBuilder.header("HTTP-Referer", "http://localhost:5173");
            reqBuilder.header("X-Title", "Samanvay AI");
        }

        HttpResponse<String> resp = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new RuntimeException("LLM API error HTTP " + resp.statusCode() + ": " + resp.body());
        }

        Map<String, Object> body = objectMapper.readValue(resp.body(), Map.class);
        List<Map<String, Object>> choices = (List<Map<String, Object>>) body.get("choices");
        if (choices == null || choices.isEmpty()) {
            throw new RuntimeException("LLM API returned no choices");
        }
        Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
        return String.valueOf(message.get("content"));
    }

    private static String envOr(String key, String def) {
        String v = System.getenv(key);
        return (v != null && !v.isBlank()) ? v : def;
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }
}
