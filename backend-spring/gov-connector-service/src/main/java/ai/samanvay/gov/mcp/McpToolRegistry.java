package ai.samanvay.gov.mcp;

import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.gov.service.MockGovApiService;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.function.Function;

@Service
public class McpToolRegistry {

    public record ToolDefinition(
            String name,
            String description,
            Map<String, String> inputSchema,
            String connector,
            String systemName,
            List<String> requiredFields,
            Function<Map<String, Object>, Map<String, Object>> executor
    ) {}

    private final Map<String, ToolDefinition> tools = new LinkedHashMap<>();

    public McpToolRegistry(MockGovApiService gov) {
        register(new ToolDefinition(
                "verify_identity",
                "Verify citizen identity (simulated Aadhaar check)",
                Map.of("citizenId", "string"),
                "IdentityConnector",
                "Mock Identity Service",
                List.of("citizenId"),
                gov::mockVerifyIdentity
        ));
        register(new ToolDefinition(
                "get_required_documents",
                "Get required documents for a service",
                Map.of("service", "string"),
                "DocumentConnector",
                "Mock Document Registry",
                List.of("service"),
                gov::mockGetRequiredDocuments
        ));
        register(new ToolDefinition(
                "update_address",
                "Submit address update application",
                Map.of("citizenId", "string", "newAddress", "object"),
                "AddressConnector",
                "Mock Address Service",
                List.of("citizenId", "newAddress"),
                gov::mockUpdateAddress
        ));
        register(new ToolDefinition(
                "apply_income_certificate",
                "Submit an income certificate application",
                Map.of("citizenId", "string", "documents", "array"),
                "RevenueConnector",
                "Mock Revenue Service",
                List.of("citizenId"),
                gov::mockApplyIncomeCertificate
        ));
        register(new ToolDefinition(
                "get_scheme_eligibility",
                "Check eligibility for welfare schemes",
                Map.of("citizenId", "string"),
                "WelfareConnector",
                "Mock Welfare Service",
                List.of("citizenId"),
                gov::mockGetSchemeEligibility
        ));
        register(new ToolDefinition(
                "check_application_status",
                "Check status of an application",
                Map.of("applicationId", "string"),
                "CentralRegistryConnector",
                "Mock Central Registry",
                List.of("applicationId"),
                gov::mockGetApplicationStatus
        ));
    }

    private void register(ToolDefinition def) {
        tools.put(def.name(), def);
    }

    public List<Map<String, Object>> listTools() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ToolDefinition t : tools.values()) {
            list.add(Map.of(
                    "name", t.name(),
                    "description", t.description(),
                    "inputSchema", t.inputSchema(),
                    "connector", t.connector()
            ));
        }
        // Include search_knowledge tool metadata for parity with Node.js registry
        list.add(Map.of(
                "name", "search_knowledge",
                "description", "Search grounded government regulations, document checklists, and schemes via Local Knowledge RAG",
                "inputSchema", Map.of("query", "string"),
                "connector", "RagKnowledgeConnector"
        ));
        return list;
    }

    public Map<String, Object> executeTool(String name, Map<String, Object> input) {
        ToolDefinition tool = tools.get(name);
        String toolCallId = IdGenerator.genToolCallId();
        String timestamp = IdGenerator.nowIso();

        if (tool == null) {
            return Map.of(
                    "success", false,
                    "tool", name,
                    "toolCallId", toolCallId,
                    "connector", "Unknown",
                    "durationMs", 0,
                    "timestamp", timestamp,
                    "error", Map.of("code", "TOOL_NOT_FOUND", "message", "Tool " + name + " not found")
            );
        }

        long start = System.currentTimeMillis();
        Map<String, Object> safeInput = input != null ? input : Map.of();

        for (String f : tool.requiredFields()) {
            Object val = safeInput.get(f);
            if (val == null || (val instanceof String s && s.isEmpty())) {
                long durationMs = System.currentTimeMillis() - start;
                return Map.of(
                        "success", false,
                        "tool", name,
                        "toolCallId", toolCallId,
                        "connector", tool.connector(),
                        "system", tool.systemName(),
                        "durationMs", durationMs,
                        "timestamp", timestamp,
                        "error", Map.of("code", "INVALID_INPUT", "message", "Field '" + f + "' is required")
                );
            }
        }

        try {
            Map<String, Object> result = tool.executor().apply(safeInput);
            long durationMs = System.currentTimeMillis() - start;
            if (result != null && Boolean.FALSE.equals(result.get("success"))) {
                Map<String, Object> out = new LinkedHashMap<>();
                out.put("success", false);
                out.put("tool", name);
                out.put("toolCallId", toolCallId);
                out.put("connector", tool.connector());
                out.put("system", tool.systemName());
                out.put("durationMs", durationMs);
                out.put("timestamp", timestamp);
                out.put("error", result.get("error"));
                out.put("result", result);
                return out;
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.put("tool", name);
            out.put("toolCallId", toolCallId);
            out.put("connector", tool.connector());
            out.put("system", tool.systemName());
            out.put("durationMs", durationMs);
            out.put("timestamp", timestamp);
            out.put("result", result);
            return out;
        } catch (Exception e) {
            long durationMs = System.currentTimeMillis() - start;
            return Map.of(
                    "success", false,
                    "tool", name,
                    "toolCallId", toolCallId,
                    "connector", tool.connector(),
                    "system", tool.systemName(),
                    "durationMs", durationMs,
                    "timestamp", timestamp,
                    "error", Map.of("code", "TOOL_EXECUTION_FAILED", "message", e.getMessage() != null ? e.getMessage() : "Tool failed")
            );
        }
    }
}
