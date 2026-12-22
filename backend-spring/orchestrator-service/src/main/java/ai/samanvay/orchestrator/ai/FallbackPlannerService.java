package ai.samanvay.orchestrator.ai;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.model.PlanModels;
import ai.samanvay.common.util.IdGenerator;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class FallbackPlannerService {

    private static final List<String> CITIES = List.of(
            "Chennai", "Mumbai", "Delhi", "Bengaluru", "Bangalore", "Hyderabad",
            "Kolkata", "Pune", "Ahmedabad", "Jaipur", "Lucknow", "Kochi", "Coimbatore",
            "Madurai", "Trichy", "Salem", "Noida", "Gurgaon", "Bhopal", "Patna"
    );

    private static final Map<String, String> AGENT_LABELS = Map.of(
            "identity", "Identity Agent",
            "document", "Document Agent",
            "government_service", "Government Service Agent",
            "eligibility", "Eligibility Agent",
            "status", "Status Agent",
            "rag", "RAG Agent"
    );

    private static final Pattern CITY_PATTERN = Pattern.compile("(?:moved?\\s+to|shifted?\\s+to|relocat\\w*\\s+to|in)\\s+([A-Z][a-z]+)");
    private static final Pattern APP_ID_PATTERN = Pattern.compile("SAM-[A-Z]+-\\d[\\d-]*", Pattern.CASE_INSENSITIVE);

    public PlanModels.ExecutionPlan planRequest(String query) {
        String safeQuery = query != null ? query : "";
        String q = safeQuery.toLowerCase();
        String city = extractCity(safeQuery);
        String applicationId = extractApplicationId(safeQuery);
        List<String> detected = detectServices(q);

        List<String> idServices = detected.stream()
                .filter(d -> d.startsWith("aadhaar_") || d.startsWith("pan_") || d.startsWith("voter_"))
                .toList();
        List<String> realServices = detected.stream()
                .filter(d -> d.equals("address_update") || d.equals("income_certificate") || d.equals("scheme_eligibility"))
                .toList();
        boolean wantsKnowledge = detected.contains("knowledge_query");
        boolean wantsTrack = detected.contains("track_status");

        String intent;
        if (detected.isEmpty()) {
            intent = "UNKNOWN";
        } else if (!idServices.isEmpty()) {
            long distinctDomains = idServices.stream().map(s -> s.split("_")[0]).distinct().count();
            intent = (distinctDomains > 1 || !realServices.isEmpty()) ? "ID_SERVICES_MULTI"
                    : idServices.get(0).startsWith("aadhaar_") ? "AADHAAR_SERVICE"
                    : idServices.get(0).startsWith("pan_") ? "PAN_SERVICE"
                    : "VOTER_ID_SERVICE";
        } else if (wantsTrack && realServices.isEmpty()) {
            intent = "TRACK_APPLICATION";
        } else if (wantsKnowledge && realServices.isEmpty()) {
            intent = "KNOWLEDGE_QUERY";
        } else if (realServices.size() >= 2 || (!realServices.isEmpty() && wantsKnowledge)) {
            intent = "MULTI_SERVICE_REQUEST";
        } else if (realServices.contains("address_update")) {
            intent = "UPDATE_ADDRESS";
        } else if (realServices.contains("income_certificate")) {
            intent = "APPLY_CERTIFICATE";
        } else if (realServices.contains("scheme_eligibility")) {
            intent = "CHECK_ELIGIBILITY";
        } else {
            intent = "KNOWLEDGE_QUERY";
        }

        CitizenProfile defCitizen = CitizenProfile.defaultDemoCitizen();
        PlanModels.Entities entities = new PlanModels.Entities();
        entities.setCity(city != null ? city : defCitizen.getCity());
        entities.setCityProvided(city != null);
        entities.setServices(detected);
        entities.setApplicationId(applicationId);

        List<PlanModels.PlanTask> tasks = new ArrayList<>();
        int[] counter = {0};

        String identityId = pushTask(tasks, counter, "identity", "verify_identity", "verify_identity",
                "Verify citizen identity", Map.of(), List.of());

        boolean needsDocs = detected.contains("address_update")
                || detected.contains("income_certificate")
                || detected.contains("documents_only")
                || "MULTI_SERVICE_REQUEST".equals(intent);

        String docsId = null;
        if (needsDocs) {
            String docService = detected.contains("income_certificate") ? "income_certificate"
                    : detected.contains("address_update") ? "address_update" : "income_certificate";
            docsId = pushTask(tasks, counter, "document", "get_required_documents", "get_required_documents",
                    "Identify required documents for " + docService, Map.of("service", docService), List.of(identityId));
        }

        boolean infoOnly = "DOCUMENT_INFO".equals(intent) || "TRACK_APPLICATION".equals(intent);
        List<String> submissionDep = docsId != null ? List.of(docsId) : List.of(identityId);

        if ((detected.contains("address_update") || "MULTI_SERVICE_REQUEST".equals(intent)) && !infoOnly && idServices.isEmpty()) {
            pushTask(tasks, counter, "government_service", "update_address", "update_address",
                    "Submit address update" + (city != null ? " to " + city : ""),
                    city != null ? Map.of("city", city) : Map.of(), submissionDep);
        }
        if ((detected.contains("income_certificate") || "MULTI_SERVICE_REQUEST".equals(intent)) && !infoOnly) {
            pushTask(tasks, counter, "government_service", "apply_income_certificate", "apply_income_certificate",
                    "Submit income certificate application", Map.of(), submissionDep);
        }
        for (String idAction : idServices) {
            Map<String, Object> params = new LinkedHashMap<>();
            params.put("citizenId", defCitizen.getId());
            if (city != null) params.put("city", city);
            if (applicationId != null && idAction.endsWith("_status")) params.put("applicationId", applicationId);
            String desc = switch (idAction) {
                case "aadhaar_lookup" -> "Lookup existing Aadhaar record via Aadhaar MCP Server";
                case "aadhaar_apply" -> "Prepare new Aadhaar enrolment application (awaits user approval)";
                case "aadhaar_update" -> "Prepare Aadhaar update" + (city != null ? " (city: " + city + ")" : "") + " (awaits user approval)";
                case "aadhaar_status" -> "Check Aadhaar application status via Aadhaar MCP Server";
                case "pan_lookup" -> "Lookup existing PAN record via PAN MCP Server";
                case "pan_apply" -> "Prepare new PAN card application (Form 49A) (awaits user approval)";
                case "pan_update" -> "Prepare PAN card update" + (city != null ? " (city: " + city + ")" : "") + " (awaits user approval)";
                case "pan_status" -> "Check PAN application status via PAN MCP Server";
                case "voter_lookup" -> "Lookup existing Voter ID (EPIC) record via Voter ID MCP Server";
                case "voter_apply" -> "Prepare new Voter ID registration (Form 6) (awaits user approval)";
                case "voter_update" -> "Prepare Voter ID update (Form 8)" + (city != null ? " (city: " + city + ")" : "") + " (awaits user approval)";
                case "voter_status" -> "Check Voter ID application status via Voter ID MCP Server";
                default -> "Execute " + idAction;
            };
            pushTask(tasks, counter, "government_service", idAction, idAction, desc, params, List.of(identityId));
        }
        if ((detected.contains("scheme_eligibility") || "MULTI_SERVICE_REQUEST".equals(intent) || "CHECK_ELIGIBILITY".equals(intent)) && !infoOnly) {
            pushTask(tasks, counter, "eligibility", "check_scheme_eligibility", "get_scheme_eligibility",
                    "Check matching welfare schemes", Map.of(), List.of(identityId));
        }
        if (detected.contains("track_status") || "TRACK_APPLICATION".equals(intent)) {
            pushTask(tasks, counter, "status", "check_application_status", "check_application_status",
                    applicationId != null ? "Check status of application " + applicationId : "Check application status",
                    applicationId != null ? Map.of("applicationId", applicationId) : Map.of(), List.of(identityId));
        }
        if (wantsKnowledge || "KNOWLEDGE_QUERY".equals(intent) || "DOCUMENT_INFO".equals(intent)) {
            pushTask(tasks, counter, "rag", "search_knowledge", "search_knowledge",
                    "Retrieve grounded government guidelines for \"" + safeQuery + "\"",
                    Map.of("query", safeQuery), List.of(identityId));
        }

        String lastTaskId = tasks.isEmpty() ? identityId : tasks.get(tasks.size() - 1).getTaskId();
        pushTask(tasks, counter, "status", "aggregate_results", null,
                "Aggregate execution results and summarize", Map.of(), List.of(lastTaskId));

        PlanModels.ExecutionPlan plan = new PlanModels.ExecutionPlan();
        plan.setPlanId(IdGenerator.genPlanId());
        plan.setIntent(intent);
        plan.setEntities(entities);
        plan.setTasks(tasks);
        plan.setPlannerSource("fallback");
        return plan;
    }

    private String pushTask(List<PlanModels.PlanTask> tasks, int[] counter, String agent, String action,
                            String tool, String description, Map<String, Object> input, List<String> dependsOn) {
        String taskId = String.format("TASK-%03d", ++counter[0]);
        PlanModels.PlanTask t = new PlanModels.PlanTask();
        t.setId(taskId);
        t.setTaskId(taskId);
        t.setAgent(agent);
        t.setAgentLabel(AGENT_LABELS.getOrDefault(agent, agent));
        t.setAction(action);
        t.setTool(tool);
        t.setParams(new LinkedHashMap<>(input));
        t.setInput(new LinkedHashMap<>(input));
        t.setDescription(description);
        t.setDependsOn(new ArrayList<>(dependsOn));
        t.setDependencies(new ArrayList<>(dependsOn));
        t.setStatus("pending");
        tasks.add(t);
        return taskId;
    }

    private String extractCity(String query) {
        String q = query.toLowerCase();
        for (String c : CITIES) {
            if (q.contains(c.toLowerCase())) return c;
        }
        Matcher m = CITY_PATTERN.matcher(query);
        return m.find() ? m.group(1) : null;
    }

    private String extractApplicationId(String query) {
        Matcher m = APP_ID_PATTERN.matcher(query);
        return m.find() ? m.group(0).toUpperCase() : null;
    }

    private List<String> detectServices(String q) {
        LinkedHashSet<String> s = new LinkedHashSet<>();
        boolean isApply = q.contains("apply") || q.contains("new") || q.contains("enrol") || q.contains("enroll") || q.contains("register") || q.contains("create");
        boolean isUpdate = q.contains("update") || q.contains("change") || q.contains("correct") || q.contains("modify") || q.contains("shift") || q.contains("moved") || q.contains("relocat");
        boolean isLookup = q.contains("lookup") || q.contains("fetch") || q.contains("view") || q.contains("check my") || q.contains("show my");
        boolean isStatus = q.contains("status") || q.contains("track");

        boolean mentionsAadhaar = q.contains("aadhaar") || q.contains("aadhar") || q.contains("uidai");
        boolean mentionsPan = q.contains("pan card") || q.matches(".*\\bpan\\b.*");
        boolean mentionsVoter = q.contains("voter") || q.contains("epic") || q.contains("election card");

        if (mentionsAadhaar) {
            if (isStatus && !isApply && !isUpdate) s.add("aadhaar_status");
            else if (isLookup && !isApply && !isUpdate) s.add("aadhaar_lookup");
            else if (isUpdate) s.add("aadhaar_update");
            else s.add("aadhaar_apply");
        }
        if (mentionsPan) {
            if (isStatus && !isApply && !isUpdate) s.add("pan_status");
            else if (isLookup && !isApply && !isUpdate) s.add("pan_lookup");
            else if (isUpdate) s.add("pan_update");
            else s.add("pan_apply");
        }
        if (mentionsVoter) {
            if (isStatus && !isApply && !isUpdate) s.add("voter_status");
            else if (isLookup && !isApply && !isUpdate) s.add("voter_lookup");
            else if (isUpdate) s.add("voter_update");
            else s.add("voter_apply");
        }

        if (!mentionsAadhaar && !mentionsPan && !mentionsVoter) {
            if (q.contains("address") || q.contains("moved") || q.contains("shifted") || q.contains("relocat")) s.add("address_update");
        }
        if (q.contains("income") || q.contains("certificate")) s.add("income_certificate");
        if (q.contains("scheme") || q.contains("eligible") || q.contains("eligibility") || q.contains("yojana") || q.contains("benefit")) s.add("scheme_eligibility");
        if (q.contains("document") || q.contains("what is") || q.contains("what are") || q.contains("how to") || q.contains("tell me") || q.contains("rules") || q.contains("guidelines")) s.add("knowledge_query");
        if ((q.contains("track") || q.contains("status") || q.contains("application") || APP_ID_PATTERN.matcher(q).find()) && !mentionsAadhaar && !mentionsPan && !mentionsVoter) s.add("track_status");
        return new ArrayList<>(s);
    }
}
