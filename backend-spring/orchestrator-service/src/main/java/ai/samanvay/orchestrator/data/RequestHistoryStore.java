package ai.samanvay.orchestrator.data;

import org.springframework.stereotype.Component;

import java.util.*;

/**
 * DB-backed store for all orchestration requests and user working states.
 */
@Component
public class RequestHistoryStore {

    private final SamanvayDatabaseService db;

    public RequestHistoryStore(SamanvayDatabaseService db) {
        this.db = db;
    }

    public synchronized Map<String, Object> addRequest(Map<String, Object> record) {
        if (record == null || record.get("requestId") == null) return record;
        String reqId = String.valueOf(record.get("requestId"));
        Map<String, Object> existing = db.getWorkflowStateById(reqId);
        Map<String, Object> merged = existing != null ? new LinkedHashMap<>(existing) : new LinkedHashMap<>();
        merged.putAll(record);
        db.saveWorkflowState(merged);
        return merged;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getSummaries() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.loadAllWorkflowStates(200)) {
            Map<String, Object> reqObj = r.get("request") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            Map<String, Object> planObj = r.get("plan") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            List<Map<String, Object>> apps = r.get("applications") instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
            List<?> toolCalls = r.get("toolCalls") instanceof List<?> l ? l : List.of();
            List<?> tasks = planObj.get("tasks") instanceof List<?> l ? l : List.of();

            List<Map<String, Object>> appSummaries = new ArrayList<>();
            for (Map<String, Object> a : apps) {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("id", a.get("id"));
                s.put("service", a.get("service"));
                s.put("status", a.get("status"));
                appSummaries.add(s);
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("requestId", r.get("requestId"));
            item.put("query", reqObj.getOrDefault("text", r.get("query")));
            item.put("city", reqObj.get("city"));
            item.put("intent", planObj.get("intent"));
            item.put("status", r.get("status"));
            item.put("durationMs", r.getOrDefault("durationMs", 0));
            item.put("timestamp", r.get("timestamp"));
            item.put("applications", appSummaries);
            item.put("toolCalls", toolCalls.size());
            item.put("tasks", tasks.size());
            out.add(item);
        }
        return out;
    }

    public List<Map<String, Object>> getAllFull() {
        return db.loadAllWorkflowStates(200);
    }

    public Map<String, Object> getById(String requestId) {
        return db.getWorkflowStateById(requestId);
    }
}
