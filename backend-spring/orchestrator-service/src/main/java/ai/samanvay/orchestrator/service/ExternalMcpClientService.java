package ai.samanvay.orchestrator.service;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * MCP Client for Samanvay AI.
 * Communicates with external Aadhaar, PAN, and Voter ID MCP servers
 * using JSON-RPC 2.0 over HTTP (/mcp).
 */
@Service
public class ExternalMcpClientService {

    public record ServerSpec(String key, String name, String baseUrl, String description) {}

    private static final Map<String, String> TOOL_TO_SERVER = Map.ofEntries(
            Map.entry("aadhaar_lookup", "aadhaar"),
            Map.entry("aadhaar_apply", "aadhaar"),
            Map.entry("aadhaar_update", "aadhaar"),
            Map.entry("aadhaar_status", "aadhaar"),
            Map.entry("pan_lookup", "pan"),
            Map.entry("pan_apply", "pan"),
            Map.entry("pan_update", "pan"),
            Map.entry("pan_status", "pan"),
            Map.entry("voter_lookup", "voter"),
            Map.entry("voter_apply", "voter"),
            Map.entry("voter_update", "voter"),
            Map.entry("voter_status", "voter")
    );

    private static final Set<String> MUTATING_TOOLS = Set.of(
            "aadhaar_apply", "aadhaar_update",
            "pan_apply", "pan_update",
            "voter_apply", "voter_update"
    );

    private final Map<String, ServerSpec> servers = new LinkedHashMap<>();
    private final Map<String, RestClient> clients = new LinkedHashMap<>();
    private final AtomicInteger rpcId = new AtomicInteger(1);
    private final String internalToken;

    public ExternalMcpClientService(
            @Value("${samanvay.mcp.aadhaar-url:http://127.0.0.1:8091}") String aadhaarUrl,
            @Value("${samanvay.mcp.pan-url:http://127.0.0.1:8092}") String panUrl,
            @Value("${samanvay.mcp.voter-url:http://127.0.0.1:8093}") String voterUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken) {
        this.internalToken = internalToken != null ? internalToken.trim() : "";
        register(new ServerSpec("aadhaar", "Aadhaar MCP Server", aadhaarUrl, "Simulated UIDAI Aadhaar API & MCP Server"));
        register(new ServerSpec("pan", "PAN MCP Server", panUrl, "Simulated NSDL/Income Tax PAN API & MCP Server"));
        register(new ServerSpec("voter", "Voter ID MCP Server", voterUrl, "Simulated Election Commission EPIC API & MCP Server"));
    }

    private void register(ServerSpec spec) {
        String normalized = spec.baseUrl().replaceAll("/+$", "");
        ServerSpec clean = new ServerSpec(spec.key(), spec.name(), normalized, spec.description());
        servers.put(clean.key(), clean);
        RestClient.Builder builder = RestClient.builder().baseUrl(normalized);
        if (!internalToken.isBlank()) {
            builder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, internalToken);
        }
        clients.put(clean.key(), builder.build());
    }

    public boolean isExternalIdTool(String toolOrAction) {
        return toolOrAction != null && TOOL_TO_SERVER.containsKey(toolOrAction);
    }

    public boolean isMutatingTool(String toolOrAction) {
        return toolOrAction != null && MUTATING_TOOLS.contains(toolOrAction);
    }

    public String serverKeyForTool(String toolName) {
        return TOOL_TO_SERVER.get(toolName);
    }

    public String serverNameForTool(String toolName) {
        String key = TOOL_TO_SERVER.get(toolName);
        if (key == null) return "External MCP Server";
        ServerSpec spec = servers.get(key);
        return spec != null ? spec.name() : "External MCP Server";
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> listAllServersAndTools() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ServerSpec spec : servers.values()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", spec.key());
            entry.put("name", spec.name());
            entry.put("url", spec.baseUrl());
            entry.put("mcpEndpoint", spec.baseUrl() + "/mcp");
            entry.put("description", spec.description());
            try {
                Map<String, Object> rpcRes = clients.get(spec.key()).post()
                        .uri("/mcp")
                        .body(Map.of(
                                "jsonrpc", "2.0",
                                "id", rpcId.getAndIncrement(),
                                "method", "tools/list",
                                "params", Map.of()
                        ))
                        .retrieve()
                        .body(Map.class);
                Map<String, Object> result = rpcRes != null && rpcRes.get("result") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m : Map.of();
                entry.put("status", "ONLINE");
                entry.put("tools", result.getOrDefault("tools", List.of()));
            } catch (Exception e) {
                entry.put("status", "OFFLINE");
                entry.put("tools", List.of());
                entry.put("error", e.getMessage());
            }
            out.add(entry);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> callTool(String toolName, Map<String, Object> arguments) {
        String serverKey = TOOL_TO_SERVER.get(toolName);
        String toolCallId = IdGenerator.genToolCallId();
        String timestamp = IdGenerator.nowIso();
        long start = System.currentTimeMillis();

        if (serverKey == null) {
            return Map.of(
                    "success", false,
                    "tool", toolName,
                    "toolCallId", toolCallId,
                    "connector", "UnknownMcpServer",
                    "durationMs", 0,
                    "timestamp", timestamp,
                    "error", Map.of("code", "UNKNOWN_MCP_TOOL", "message", "No external MCP server registered for tool: " + toolName)
            );
        }

        ServerSpec spec = servers.get(serverKey);
        try {
            Map<String, Object> rpcPayload = new LinkedHashMap<>();
            rpcPayload.put("jsonrpc", "2.0");
            rpcPayload.put("id", rpcId.getAndIncrement());
            rpcPayload.put("method", "tools/call");
            rpcPayload.put("params", Map.of(
                    "name", toolName,
                    "arguments", arguments != null ? arguments : Map.of()
            ));

            Map<String, Object> rpcResp = clients.get(serverKey).post()
                    .uri("/mcp")
                    .body(rpcPayload)
                    .retrieve()
                    .body(Map.class);

            long durationMs = System.currentTimeMillis() - start;

            if (rpcResp == null) {
                return fail(toolName, toolCallId, spec.name(), durationMs, timestamp, "EMPTY_MCP_RESPONSE", "Empty response from " + spec.name());
            }
            if (rpcResp.get("error") instanceof Map<?, ?> err) {
                return fail(toolName, toolCallId, spec.name(), durationMs, timestamp,
                        "MCP_RPC_ERROR", String.valueOf(((Map<String, Object>) err).getOrDefault("message", "RPC error")));
            }

            Map<String, Object> result = rpcResp.get("result") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            Map<String, Object> structured = result.get("structuredContent") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : result;
            boolean ok = !Boolean.TRUE.equals(result.get("isError")) && !Boolean.FALSE.equals(structured.get("success"));

            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", ok);
            out.put("tool", toolName);
            out.put("server", spec.key());
            out.put("mcpEndpoint", spec.baseUrl() + "/mcp");
            out.put("toolCallId", toolCallId);
            out.put("connector", spec.name());
            out.put("durationMs", durationMs);
            out.put("timestamp", timestamp);
            out.put("result", structured);
            if (!ok) {
                out.put("error", Map.of(
                        "code", String.valueOf(structured.getOrDefault("errorCode", "MCP_TOOL_ERROR")),
                        "message", String.valueOf(structured.getOrDefault("error", structured.getOrDefault("message", "MCP tool call failed")))
                ));
            }
            return out;
        } catch (Exception e) {
            long durationMs = System.currentTimeMillis() - start;
            return fail(toolName, toolCallId, spec.name(), durationMs, timestamp,
                    "SERVICE_UNAVAILABLE", "Failed to reach " + spec.name() + " (" + spec.baseUrl() + "): " + e.getMessage());
        }
    }

    private Map<String, Object> fail(String toolName, String toolCallId, String connector,
                                     long durationMs, String timestamp, String code, String message) {
        return Map.of(
                "success", false,
                "tool", toolName,
                "toolCallId", toolCallId,
                "connector", connector,
                "durationMs", durationMs,
                "timestamp", timestamp,
                "error", Map.of("code", code, "message", message)
        );
    }
}
