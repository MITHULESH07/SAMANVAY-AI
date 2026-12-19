package ai.samanvay.rag.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class OllamaLlmClient {

    private final String ollamaUrl;
    private final String model;
    private final boolean enabled;
    private final RestClient restClient;

    public OllamaLlmClient(
            @Value("${samanvay.ollama-url:http://127.0.0.1:11434}") String ollamaUrl,
            @Value("${samanvay.ollama-model:qwen3:4b}") String model,
            @Value("${samanvay.ollama-enabled:true}") boolean enabled) {
        this.ollamaUrl = ollamaUrl.replaceAll("/+$", "");
        this.model = model;
        this.enabled = enabled;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(30000);
        this.restClient = RestClient.builder()
                .baseUrl(this.ollamaUrl)
                .requestFactory(factory)
                .build();
    }

    public String getModel() {
        return model;
    }

    public boolean isEnabled() {
        return enabled;
    }

    @SuppressWarnings("unchecked")
    public boolean isAvailable() {
        if (!enabled) return false;
        try {
            Map<String, Object> res = restClient.get()
                    .uri("/api/tags")
                    .retrieve()
                    .body(Map.class);
            if (res == null || !(res.get("models") instanceof List<?> models)) return false;
            String baseName = model.split(":")[0];
            for (Object item : models) {
                if (item instanceof Map<?, ?> m) {
                    String name = m.get("name") != null ? String.valueOf(m.get("name")) : "";
                    if (name.equals(model) || name.startsWith(baseName)) {
                        return true;
                    }
                }
            }
        } catch (Exception ignored) {
            return false;
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    public Optional<String> synthesizeGroundedAnswer(String query, List<Map<String, Object>> sources) {
        if (!enabled || sources == null || sources.isEmpty()) {
            return Optional.empty();
        }

        StringBuilder context = new StringBuilder();
        for (int i = 0; i < sources.size(); i++) {
            Map<String, Object> s = sources.get(i);
            String title = String.valueOf(s.getOrDefault("title", "Source " + (i + 1)));
            String section = String.valueOf(s.getOrDefault("section", ""));
            String doc = String.valueOf(s.getOrDefault("document", ""));
            String snippet = String.valueOf(s.getOrDefault("snippet", ""));
            if (snippet.length() > 900) snippet = snippet.substring(0, 900);
            context.append("[").append(i + 1).append("] ")
                    .append(title);
            if (!section.isBlank()) context.append(" — ").append(section);
            context.append(" (").append(doc).append(")\n")
                    .append(snippet).append("\n\n");
        }

        String systemPrompt = "You are Samanvay AI's grounded government knowledge assistant. "
                + "Answer the user's question concisely and clearly using ONLY the provided context snippets. "
                + "Do NOT invent facts not present in the context. If the context does not contain the answer, say so clearly. "
                + "Cite the relevant source numbers like [1] when appropriate.";

        String userPrompt = "Context:\n" + context + "Question: " + query + "\n\nAnswer:";

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("stream", false);
        payload.put("think", false);
        payload.put("options", Map.of("temperature", 0.1));
        payload.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", userPrompt)
        ));

        try {
            Map<String, Object> res = restClient.post()
                    .uri("/api/chat")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            if (res != null && res.get("message") instanceof Map<?, ?> msg) {
                Object contentObj = msg.get("content");
                if (contentObj instanceof String content && !content.isBlank()) {
                    // Strip any residual <think>...</think> blocks defensively
                    String cleaned = content.replaceAll("(?s)<think>.*?</think>", "").trim();
                    if (!cleaned.isBlank()) {
                        return Optional.of(cleaned);
                    }
                }
            }
        } catch (Exception ignored) {
            return Optional.empty();
        }
        return Optional.empty();
    }
}
