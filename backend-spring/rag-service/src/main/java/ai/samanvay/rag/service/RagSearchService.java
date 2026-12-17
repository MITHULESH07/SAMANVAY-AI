package ai.samanvay.rag.service;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Service
public class RagSearchService {

    private final KnowledgeIndexService indexService;
    private final AtomicLong totalSearches = new AtomicLong(0);
    private final AtomicLong successfulSearches = new AtomicLong(0);
    private final AtomicLong fallbackUsedCount = new AtomicLong(0);
    private final AtomicLong totalLatencyMs = new AtomicLong(0);
    private final CopyOnWriteArrayList<Map<String, Object>> history = new CopyOnWriteArrayList<>();

    public RagSearchService(KnowledgeIndexService indexService) {
        this.indexService = indexService;
    }

    public Map<String, Object> checkHealth() {
        int docCount = indexService.getKnowledgeIndex().size();
        return Map.of(
                "ok", docCount > 0,
                "status", docCount > 0 ? "HEALTHY" : "DEGRADED",
                "mode", "LocalKnowledgeIndex",
                "latencyMs", 2,
                "message", "Local Knowledge Index active (" + docCount + " documents; ready for custom RAG)"
        );
    }

    public Map<String, Object> getTelemetry() {
        long searches = totalSearches.get();
        long avgLatency = searches > 0 ? Math.round((double) totalLatencyMs.get() / searches) : 12;
        int startIdx = Math.max(0, history.size() - 10);

        Map<String, Object> t = new LinkedHashMap<>();
        t.put("provider", "LocalKnowledge");
        t.put("knowledgeBase", "Government Services Demo Knowledge Base");
        t.put("totalDocuments", indexService.getKnowledgeIndex().size());
        t.put("searchesCount", searches);
        t.put("successfulCount", successfulSearches.get());
        t.put("failureCount", 0);
        t.put("openragSuccessCount", 0);
        t.put("fallbackUsedCount", fallbackUsedCount.get());
        t.put("averageLatencyMs", avgLatency);
        t.put("recentSearches", history.subList(startIdx, history.size()));
        return t;
    }

    public Map<String, Object> searchKnowledge(String query, Map<String, Object> options) {
        long start = System.currentTimeMillis();
        totalSearches.incrementAndGet();
        fallbackUsedCount.incrementAndGet();

        int limit = 4;
        if (options != null && options.get("limit") instanceof Number n) {
            limit = n.intValue();
        }

        List<KnowledgeIndexService.ScoredSection> matched = indexService.searchLocalIndex(query, limit);
        List<Map<String, Object>> sources = new ArrayList<>();
        for (KnowledgeIndexService.ScoredSection s : matched) {
            Map<String, Object> src = new LinkedHashMap<>();
            src.put("title", s.title());
            src.put("document", s.document());
            src.put("domain", s.metadata().getOrDefault("domain", "general"));
            src.put("service", s.metadata().getOrDefault("service", "service_info"));
            src.put("department", s.metadata().getOrDefault("department", "Public Administration"));
            src.put("section", s.section());
            src.put("snippet", s.snippet());
            src.put("metadata", s.metadata());
            sources.add(src);
        }

        boolean grounded = !sources.isEmpty();
        long durationMs = System.currentTimeMillis() - start;
        totalLatencyMs.addAndGet(durationMs);
        successfulSearches.incrementAndGet();

        String answer = grounded
                ? formatGroundedAnswer(query, sources)
                : "No reliable information found in the government services knowledge base for this query.";

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("query", query);
        response.put("answer", answer);
        response.put("sources", sources);
        response.put("retrievedChunks", sources.size());
        response.put("grounded", grounded);
        response.put("confidence", grounded ? 0.94 : 0.1);
        response.put("retrievalLatencyMs", durationMs);
        response.put("provider", "LocalKnowledge");

        history.add(Map.of(
                "timestamp", IdGenerator.nowIso(),
                "query", query,
                "retrievedChunks", sources.size(),
                "latencyMs", durationMs,
                "provider", "LocalKnowledge",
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
                        + "\n\n(Information retrieved from demo knowledge base: " + topDoc + ")";
            }
        }

        if (qLower.contains("eligibility") || qLower.contains("scheme") || qLower.contains("qualify") || qLower.contains("criteria")) {
            List<String> lines = Arrays.stream(topSnippet.split("\\n"))
                    .filter(l -> !l.trim().isEmpty())
                    .limit(6)
                    .toList();
            return "Eligibility Guidelines for " + topTitle + ":\n\n"
                    + String.join("\n", lines)
                    + "\n\n(Information retrieved from demo knowledge base: " + topDoc + ")";
        }

        String cleaned = topSnippet.replaceAll("(?m)^#+\\s+.*$", "")
                .replaceAll("(?m)^>\\s+.*$", "")
                .trim();
        if (cleaned.length() > 450) cleaned = cleaned.substring(0, 450);
        return "Here is the information for " + topTitle + ":\n\n" + cleaned
                + "...\n\n(Information retrieved from demo knowledge base: " + topDoc + ")";
    }
}
