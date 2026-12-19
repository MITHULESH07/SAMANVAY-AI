package ai.samanvay.rag.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;

@Service
public class ChromaVectorClient {

    private final String chromaUrl;
    private final RestClient restClient;

    public ChromaVectorClient(@Value("${samanvay.chroma-url:http://127.0.0.1:8002}") String chromaUrl) {
        this.chromaUrl = chromaUrl.replaceAll("/+$", "");
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(1500);
        factory.setReadTimeout(15000);
        this.restClient = RestClient.builder()
                .baseUrl(this.chromaUrl)
                .requestFactory(factory)
                .build();
    }

    public String getChromaUrl() {
        return chromaUrl;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> checkHealth() {
        try {
            Map<String, Object> res = restClient.get()
                    .uri("/health")
                    .retrieve()
                    .body(Map.class);
            if (res != null && Boolean.TRUE.equals(res.get("ok"))) {
                return res;
            }
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage() != null ? e.getMessage() : "unreachable");
        }
        return Map.of("ok", false, "error", "invalid response");
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> upsertDocument(String docId, List<Map<String, Object>> chunks) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("docId", docId);
            payload.put("chunks", chunks);
            Map<String, Object> res = restClient.post()
                    .uri("/upsert")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            return res != null ? res : Map.of("ok", false, "error", "empty response");
        } catch (Exception e) {
            return Map.of("ok", false, "error", e.getMessage() != null ? e.getMessage() : "ChromaDB upsert failed");
        }
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> query(String queryText, int topK) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("query", queryText);
            payload.put("topK", topK);
            Map<String, Object> res = restClient.post()
                    .uri("/query")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(Map.class);
            return res != null ? res : Map.of("ok", false, "matches", List.of());
        } catch (Exception e) {
            return Map.of("ok", false, "matches", List.of(), "error", e.getMessage() != null ? e.getMessage() : "unreachable");
        }
    }

    public boolean deleteDocument(String docId) {
        try {
            restClient.delete()
                    .uri("/documents/{docId}", docId)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
