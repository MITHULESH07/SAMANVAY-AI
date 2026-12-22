package ai.samanvay.orchestrator.ai;

import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.util.IdGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.*;

@Service
public class PlanValidatorService {

    public record ValidationResult(boolean isValid, List<String> errors, PlanModels.ExecutionPlan sanitizedPlan) {}

    private static final Set<String> ALLOWED_INTENTS = Set.of(
            "MULTI_SERVICE_REQUEST", "UPDATE_ADDRESS", "APPLY_CERTIFICATE",
            "CHECK_ELIGIBILITY", "TRACK_APPLICATION", "DOCUMENT_INFO",
            "KNOWLEDGE_QUERY", "AADHAAR_SERVICE", "PAN_SERVICE",
            "VOTER_ID_SERVICE", "ID_SERVICES_MULTI", "UNKNOWN"
    );

    private static final Map<String, List<String>> AGENT_TOOL_MAP = Map.of(
            "identity", List.of("verify_identity"),
            "document", List.of("get_required_documents"),
            "government_service", List.of(
                    "update_address", "apply_income_certificate",
                    "aadhaar_lookup", "aadhaar_apply", "aadhaar_update", "aadhaar_status",
                    "pan_lookup", "pan_apply", "pan_update", "pan_status",
                    "voter_lookup", "voter_apply", "voter_update", "voter_status"
            ),
            "eligibility", List.of("check_scheme_eligibility"),
            "status", List.of("check_application_status", "aggregate_results"),
            "rag", List.of("search_knowledge")
    );

    private static final Map<String, String> ACTION_TOOL_MAP = new HashMap<>() {{
        put("verify_identity", "verify_identity");
        put("get_required_documents", "get_required_documents");
        put("update_address", "update_address");
        put("apply_income_certificate", "apply_income_certificate");
        put("aadhaar_lookup", "aadhaar_lookup");
        put("aadhaar_apply", "aadhaar_apply");
        put("aadhaar_update", "aadhaar_update");
        put("aadhaar_status", "aadhaar_status");
        put("pan_lookup", "pan_lookup");
        put("pan_apply", "pan_apply");
        put("pan_update", "pan_update");
        put("pan_status", "pan_status");
        put("voter_lookup", "voter_lookup");
        put("voter_apply", "voter_apply");
        put("voter_update", "voter_update");
        put("voter_status", "voter_status");
        put("check_scheme_eligibility", "get_scheme_eligibility");
        put("check_application_status", "check_application_status");
        put("search_knowledge", "search_knowledge");
        put("aggregate_results", null);
    }};

    private static final Map<String, String> AGENT_LABELS = Map.of(
            "identity", "Identity Agent",
            "document", "Document Agent",
            "government_service", "Government Service Agent",
            "eligibility", "Eligibility Agent",
            "status", "Status Agent",
            "rag", "RAG Agent"
    );

    private final ObjectMapper objectMapper;

    public PlanValidatorService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @SuppressWarnings("unchecked")
    public ValidationResult validatePlan(Object rawInput) {
        PlanModels.ExecutionPlan plan;
        try {
            if (rawInput instanceof String str) {
                String text = str.replaceAll("(?i)^```(?:json)?\\s*", "").replaceAll("```\\s*$", "").trim();
                if (text.isEmpty()) {
                    return new ValidationResult(false, List.of("Plan output is an empty string"), null);
                }
                plan = objectMapper.readValue(text, PlanModels.ExecutionPlan.class);
            } else if (rawInput instanceof PlanModels.ExecutionPlan ep) {
                plan = ep;
            } else if (rawInput instanceof Map<?, ?>) {
                plan = objectMapper.convertValue(rawInput, PlanModels.ExecutionPlan.class);
            } else {
                return new ValidationResult(false, List.of("Plan output must be a non-null object"), null);
            }
        } catch (Exception e) {
            return new ValidationResult(false, List.of("Plan output is malformed JSON: " + e.getMessage()), null);
        }

        if (plan == null) {
            return new ValidationResult(false, List.of("Plan output must be a non-null object"), null);
        }

        List<String> errors = new ArrayList<>();
        if (plan.getIntent() == null || !ALLOWED_INTENTS.contains(plan.getIntent())) {
            errors.add("Invalid intent '" + plan.getIntent() + "'. Allowed: " + String.join(", ", ALLOWED_INTENTS));
        }

        if (plan.getTasks() == null || plan.getTasks().isEmpty()) {
            errors.add("Plan tasks must be a non-empty array");
            return new ValidationResult(false, errors, null);
        }

        Set<String> seenIds = new LinkedHashSet<>();
        Set<String> duplicateIds = new LinkedHashSet<>();
        Map<String, List<String>> depMap = new LinkedHashMap<>();

        for (int i = 0; i < plan.getTasks().size(); i++) {
            PlanModels.PlanTask task = plan.getTasks().get(i);
            if (task == null) {
                errors.add("Malformed task structure");
                continue;
            }
            String taskId = task.getTaskId() != null ? task.getTaskId() : String.format("TASK-%03d", i + 1);
            task.setTaskId(taskId);
            task.setId(taskId);

            if (!seenIds.add(taskId)) duplicateIds.add(taskId);

            String agent = task.getAgent();
            if (agent == null || !AGENT_TOOL_MAP.containsKey(agent)) {
                errors.add("Task " + taskId + " uses unknown agent '" + agent + "'.");
                continue;
            }

            String action = task.getAction();
            String tool = task.getTool();
            if (tool != null && !ACTION_TOOL_MAP.containsKey(tool) && !ACTION_TOOL_MAP.containsValue(tool)) {
                errors.add("Task " + taskId + " uses unknown tool '" + tool + "'.");
            }

            List<String> allowedActions = AGENT_TOOL_MAP.get(agent);
            if (action == null || !allowedActions.contains(action)) {
                errors.add("Task " + taskId + ": agent '" + agent + "' cannot perform action '" + action + "'");
            } else {
                String canonicalTool = ACTION_TOOL_MAP.get(action);
                boolean compatible = (tool == null) ? (canonicalTool == null)
                        : (canonicalTool != null ? (tool.equals(canonicalTool) || tool.equals(action)) : tool.equals(action));
                if (!compatible) {
                    errors.add("Task " + taskId + ": tool '" + tool + "' is not compatible with agent '" + agent + "' action '" + action + "'");
                }
            }

            List<String> deps = (task.getDependsOn() != null && !task.getDependsOn().isEmpty())
                    ? task.getDependsOn()
                    : (task.getDependencies() != null ? task.getDependencies() : List.of());
            for (String dep : deps) {
                if (taskId.equals(dep)) {
                    errors.add("Task " + taskId + " depends on itself (self-dependency is not allowed)");
                }
            }
            depMap.put(taskId, deps);
        }

        for (String dup : duplicateIds) {
            errors.add("Duplicate task ID '" + dup + "'");
        }
        for (Map.Entry<String, List<String>> entry : depMap.entrySet()) {
            for (String dep : entry.getValue()) {
                if (!seenIds.contains(dep)) {
                    errors.add("Task " + entry.getKey() + " depends on unknown task '" + dep + "'");
                }
            }
        }

        List<String> cycle = findDependencyCycle(seenIds, depMap);
        if (cycle != null) {
            errors.add("Circular dependency detected: " + String.join(" -> ", cycle));
        }

        if (!errors.isEmpty()) {
            return new ValidationResult(false, errors, null);
        }

        List<PlanModels.PlanTask> sanitizedTasks = new ArrayList<>();
        for (PlanModels.PlanTask t : plan.getTasks()) {
            PlanModels.PlanTask st = new PlanModels.PlanTask();
            st.setId(t.getTaskId());
            st.setTaskId(t.getTaskId());
            st.setAgent(t.getAgent());
            st.setAgentLabel(AGENT_LABELS.getOrDefault(t.getAgent(), t.getAgent()));
            st.setAction(t.getAction());
            st.setTool(t.getTool() != null ? t.getTool() : ("aggregate_results".equals(t.getAction()) ? null : t.getAction()));
            Map<String, Object> params = (t.getParams() != null && !t.getParams().isEmpty()) ? t.getParams() : t.getInput();
            if (params == null) params = new LinkedHashMap<>();
            st.setParams(new LinkedHashMap<>(params));
            st.setInput(new LinkedHashMap<>(params));
            st.setDescription(t.getDescription() != null ? t.getDescription() : "");
            List<String> deps = (t.getDependsOn() != null && !t.getDependsOn().isEmpty())
                    ? t.getDependsOn()
                    : (t.getDependencies() != null ? t.getDependencies() : List.of());
            st.setDependsOn(new ArrayList<>(deps));
            st.setDependencies(new ArrayList<>(deps));
            st.setStatus("pending");
            sanitizedTasks.add(st);
        }

        // Structural guarantee: identity first, status aggregation last
        Set<String> existingIds = new HashSet<>();
        sanitizedTasks.forEach(t -> existingIds.add(t.getId()));

        if (sanitizedTasks.stream().noneMatch(t -> "identity".equals(t.getAgent()))) {
            String id = freshId("TASK-001", existingIds);
            PlanModels.PlanTask idTask = new PlanModels.PlanTask();
            idTask.setId(id);
            idTask.setTaskId(id);
            idTask.setAgent("identity");
            idTask.setAgentLabel("Identity Agent");
            idTask.setAction("verify_identity");
            idTask.setTool("verify_identity");
            idTask.setDescription("Verify citizen identity");
            idTask.setStatus("pending");
            sanitizedTasks.add(0, idTask);
        }

        if (sanitizedTasks.stream().noneMatch(t -> "status".equals(t.getAgent()) && "aggregate_results".equals(t.getAction()))) {
            String prevId = sanitizedTasks.get(sanitizedTasks.size() - 1).getId();
            String id = freshId("TASK-AGG", existingIds);
            PlanModels.PlanTask aggTask = new PlanModels.PlanTask();
            aggTask.setId(id);
            aggTask.setTaskId(id);
            aggTask.setAgent("status");
            aggTask.setAgentLabel("Status Agent");
            aggTask.setAction("aggregate_results");
            aggTask.setTool(null);
            aggTask.setDescription("Aggregate results");
            aggTask.setDependsOn(new ArrayList<>(List.of(prevId)));
            aggTask.setDependencies(new ArrayList<>(List.of(prevId)));
            aggTask.setStatus("pending");
            sanitizedTasks.add(aggTask);
        }

        PlanModels.ExecutionPlan sanitized = new PlanModels.ExecutionPlan();
        sanitized.setPlanId(plan.getPlanId() != null ? plan.getPlanId() : IdGenerator.genPlanId());
        sanitized.setIntent(plan.getIntent());
        sanitized.setEntities(plan.getEntities() != null ? plan.getEntities() : new PlanModels.Entities());
        sanitized.setTasks(sanitizedTasks);
        return new ValidationResult(true, List.of(), sanitized);
    }

    private String freshId(String base, Set<String> existingIds) {
        String candidate = base;
        int i = 1;
        while (existingIds.contains(candidate)) {
            candidate = base + "-A" + (i++);
        }
        existingIds.add(candidate);
        return candidate;
    }

    private List<String> findDependencyCycle(Set<String> taskIds, Map<String, List<String>> depMap) {
        Set<String> visited = new HashSet<>();
        List<String> stack = new ArrayList<>();
        for (String id : taskIds) {
            List<String> cycle = dfs(id, depMap, visited, stack);
            if (cycle != null) return cycle;
        }
        return null;
    }

    private List<String> dfs(String id, Map<String, List<String>> depMap, Set<String> visited, List<String> stack) {
        int idx = stack.indexOf(id);
        if (idx >= 0) {
            List<String> c = new ArrayList<>(stack.subList(idx, stack.size()));
            c.add(id);
            return c;
        }
        if (visited.contains(id)) return null;
        visited.add(id);
        stack.add(id);
        for (String dep : depMap.getOrDefault(id, List.of())) {
            List<String> cycle = dfs(dep, depMap, visited, stack);
            if (cycle != null) return cycle;
        }
        stack.remove(stack.size() - 1);
        return null;
    }
}
