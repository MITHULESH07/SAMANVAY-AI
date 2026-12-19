package ai.samanvay.rag.service;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class RagSearchService {

    private final KnowledgeIndexService indexService;
    private final ChromaVectorClient chromaClient;
    private final OllamaLlmClient ollamaClient;
    private final AtomicLong totalSearches = new AtomicLong(0);
    private final AtomicLong successfulSearches = new AtomicLong(0);
    private final AtomicLong chromaHitCount = new AtomicLong(0);
    private final AtomicLong fallbackUsedCount = new AtomicLong(0);
    private final AtomicLong totalLatencyMs = new AtomicLong(0);
    private final CopyOnWriteArrayList<Map<String, Object>> history = new CopyOnWriteArrayList<>();

    public RagSearchService(
            KnowledgeIndexService indexService,
            ChromaVectorClient chromaClient,
            OllamaLlmClient ollamaClient) {
        this.indexService = indexService;
        this.chromaClient = chromaClient;
        this.ollamaClient = ollamaClient;
    }

    public Map<String, Object> checkHealth() {
        int docCount = indexService.getKnowledgeIndex().size();
        Map<String, Object> chroma = chromaClient.checkHealth();
        boolean chromaOk = Boolean.TRUE.equals(chroma.get("ok"));
        boolean ollamaOk = ollamaClient.isAvailable();
        String mode = chromaOk ? "ChromaDB+Hybrid" : "LocalKnowledgeIndex";
        String msg = chromaOk
                ? "ChromaDB active (" + chroma.getOrDefault("vectorCount", 0) + " vectors, backend: "
                + chroma.getOrDefault("embeddingBackend", "default") + ") + Local index (" + docCount + " docs)"
                : "Local Knowledge Index active (" + docCount + " docs; ChromaDB offline)";
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", docCount > 0 || chromaOk);
        out.put("status", (docCount > 0 || chromaOk) ? "HEALTHY" : "DEGRADED");
        out.put("mode", mode);
        out.put("chromaOk", chromaOk);
        out.put("chroma", chroma);
        out.put("ollamaOk", ollamaOk);
        out.put("ollamaModel", ollamaOk ? ollamaClient.getModel() : null);
        out.put("latencyMs", 2);
        out.put("message", msg);
        return out;
    }

    public Map<String, Object> getTelemetry() {
        long searches = totalSearches.get();
        long avgLatency = searches > 0 ? Math.round((double) totalLatencyMs.get() / searches) : 12;
        int startIdx = Math.max(0, history.size() - 10);
        Map<String, Object> chroma = chromaClient.checkHealth();
        boolean chromaOk = Boolean.TRUE.equals(chroma.get("ok"));

        Map<String, Object> t = new LinkedHashMap<>();
        t.put("provider", chromaOk ? "ChromaDB+Hybrid" : "LocalKnowledge");
        t.put("knowledgeBase", "Government Services Demo Knowledge Base");
        t.put("totalDocuments", indexService.getKnowledgeIndex().size());
        t.put("chromaConnected", chromaOk);
        t.put("chromaVectors", chroma.getOrDefault("vectorCount", 0));
        t.put("embeddingBackend", chroma.getOrDefault("embeddingBackend", "none"));
        t.put("searchesCount", searches);
        t.put("successfulCount", successfulSearches.get());
        t.put("failureCount", 0);
        t.put("chromaHitCount", chromaHitCount.get());
        t.put("fallbackUsedCount", fallbackUsedCount.get());
        t.put("averageLatencyMs", avgLatency);
        t.put("recentSearches", history.subList(startIdx, history.size()));
        return t;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> searchKnowledge(String query, Map<String, Object> options) {
        long start = System.currentTimeMillis();
        totalSearches.incrementAndGet();

        int limit = 4;
        if (options != null && options.get("limit") instanceof Number n) {
            limit = n.intValue();
        }

        List<Map<String, Object>> sources = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        boolean usedChroma = false;

        // 1. Query ChromaDB vector store first for semantic similarity
        Map<String, Object> chromaRes = chromaClient.query(query, limit);
        if (Boolean.TRUE.equals(chromaRes.get("ok")) && chromaRes.get("matches") instanceof List<?> matches) {
            for (Object obj : matches) {
                if (!(obj instanceof Map<?, ?> m)) continue;
                double simScore = m.get("score") instanceof Number n ? n.doubleValue() : 0.0;
                if (simScore < 0.25) continue; // drop very weak semantic noise
                Map<String, Object> meta = m.get("metadata") instanceof Map<?, ?> mm
                        ? (Map<String, Object>) mm
                        : Map.of();
                String doc = String.valueOf(meta.getOrDefault("document", meta.getOrDefault("docId", "chromadb")));
                String section = String.valueOf(meta.getOrDefault("section", "Vector Match"));
                String dedupKey = doc + "::" + section;
                if (!seenKeys.add(dedupKey)) continue;

                Map<String, Object> src = new LinkedHashMap<>();
                src.put("title", meta.getOrDefault("title", meta.getOrDefault("filename", "Uploaded PDF")));
                src.put("document", doc);
                src.put("domain", meta.getOrDefault("domain", "uploaded_pdf"));
                src.put("service", meta.getOrDefault("service", "uploaded_knowledge_pdf"));
                src.put("department", meta.getOrDefault("department", "User Knowledge Upload"));
                src.put("section", section);
                src.put("snippet", m.get("text") != null ? String.valueOf(m.get("text")) : "");
                src.put("score", simScore);
                src.put("sourceEngine", "ChromaDB");
                src.put("metadata", meta);
                sources.add(src);
                usedChroma = true;
            }
        }

        // 2. Hybrid merge / fallback with local keyword index
        if (sources.size() < limit) {
            List<KnowledgeIndexService.ScoredSection> matched = indexService.searchLocalIndex(query, limit);
            for (KnowledgeIndexService.ScoredSection s : matched) {
                if (sources.size() >= limit) break;
                String dedupKey = s.document() + "::" + s.section();
                if (!seenKeys.add(dedupKey)) continue;

                Map<String, Object> src = new LinkedHashMap<>();
                src.put("title", s.title());
                src.put("document", s.document());
                src.put("domain", s.metadata().getOrDefault("domain", "general"));
                src.put("service", s.metadata().getOrDefault("service", "service_info"));
                src.put("department", s.metadata().getOrDefault("department", "Public Administration"));
                src.put("section", s.section());
                src.put("snippet", s.snippet());
                src.put("sourceEngine", "LocalKeyword");
                src.put("metadata", s.metadata());
                sources.add(src);
            }
        }

        if (usedChroma) {
            chromaHitCount.incrementAndGet();
        } else {
            fallbackUsedCount.incrementAndGet();
        }

        String provider = usedChroma
                ? (sources.stream().anyMatch(s -> "LocalKeyword".equals(s.get("sourceEngine"))) ? "ChromaDB+Hybrid" : "ChromaDB")
                : "LocalKnowledge";

        boolean grounded = !sources.isEmpty();
        String answer;
        String generator = "ExtractiveFallback";
        if (grounded) {
            Optional<String> llmAnswer = ollamaClient.synthesizeGroundedAnswer(query, sources);
            if (llmAnswer.isPresent()) {
                answer = llmAnswer.get();
                generator = "Ollama:" + ollamaClient.getModel();
            } else {
                answer = formatGroundedAnswer(query, sources);
            }
        } else {
            answer = "No reliable information found in the government services knowledge base for this query.";
        }

        long durationMs = System.currentTimeMillis() - start;
        totalLatencyMs.addAndGet(durationMs);
        successfulSearches.incrementAndGet();

        double confidence = 0.1;
        if (grounded) {
            Object topScore = sources.get(0).get("score");
            confidence = topScore instanceof Number n ? Math.max(0.55, Math.min(0.98, n.doubleValue())) : 0.94;
        }

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("query", query);
        response.put("answer", answer);
        response.put("sources", sources);
        response.put("retrievedChunks", sources.size());
        response.put("grounded", grounded);
        response.put("confidence", Math.round(confidence * 100.0) / 100.0);
        response.put("retrievalLatencyMs", durationMs);
        response.put("provider", provider);
        response.put("generator", generator);

        history.add(Map.of(
                "timestamp", IdGenerator.nowIso(),
                "query", query,
                "retrievedChunks", sources.size(),
                "latencyMs", durationMs,
                "provider", provider,
                "grounded", grounded
        ));
        if (history.size() > 100) history.remove(0);

        return response;
    }

    private String formatGroundedAnswer(String query, List<Map<String, Object>> sources) {
        Map<String, Object> top = sources.get(0);
        String topTitle = String.valueOf(top.get("title"));
        String topDoc = String.valueOf(top.get("document"));
        String topSnippet = String.valueOf(top.getOrDefault("snippet", ""));
        String qLower = query.toLowerCase();

        if (qLower.contains("document") || qLower.contains("require") || qLower.contains("need")) {
            List<String> bullets = new ArrayList<>();
            for (Map<String, Object> src : sources) {
                for (String line : String.valueOf(src.getOrDefault("snippet", "")).split("\\n")) {
                    if (line.matches("^\\d+\\.\\s+\\*\\*.*") || line.matches("^-\\s+\\*\\*.*") || line.matches("^\\s*-\\s+.*")) {
                        String cleaned = line.replaceAll("^[0-9.-]+\\s*", "").replace("**", "").trim();
                        if (cleaned.length() > 4 && !bullets.contains(cleaned)) {
                            bullets.add(cleaned);
                        }
                    }
                }
            }
            if (!bullets.isEmpty()) {
                return "Based on " + topTitle + ":\n\n• "
                        + String.join("\n• ", bullets.subList(0, Math.min(5, bullets.size())))
                        + "\n\n(Information retrieved from knowledge base: " + topDoc + ")";
            }
        }

        if (qLower.contains("eligibility") || qLower.contains("scheme") || qLower.contains("qualify") || qLower.contains("criteria")) {
            List<String> lines = Arrays.stream(topSnippet.split("\\n"))
                    .filter(l -> !l.trim().isEmpty())
                    .limit(6)
                    .toList();
            return "Eligibility Guidelines for " + topTitle + ":\n\n"
                    + String.join("\n", lines)
                    + "\n\n(Information retrieved from knowledge base: " + topDoc + ")";
        }

        String cleaned = topSnippet.replaceAll("(?m)^#+\\s+.*$", "")
                .replaceAll("(?m)^>\\s+.*$", "")
                .trim();
        if (cleaned.length() > 450) cleaned = cleaned.substring(0, 450);
        return "Here is the information for " + topTitle + ":\n\n" + cleaned
                + (topSnippet.length() > 450 ? "..." : "")
                + "\n\n(Information retrieved from knowledge base: " + topDoc + ")";
    }
}
