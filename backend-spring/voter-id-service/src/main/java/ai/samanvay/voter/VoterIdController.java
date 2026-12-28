package ai.samanvay.voter;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simulated External Election Commission / Voter ID (EPIC) Service exporting:
 * 1. REST API (/api/voter/**)
 * 2. MCP JSON-RPC 2.0 Server (/mcp, /mcp/tools)
 */
@RestController
public class VoterIdController {

    private final Map<String, Map<String, Object>> records = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> applications = new ConcurrentHashMap<>();
    private final AtomicInteger seq = new AtomicInteger(3001);

    public VoterIdController() {
        Map<String, Object> demo = new LinkedHashMap<>();
        demo.put("citizenId", "CIT-2026-8841");
        demo.put("epicNumber", "TNQ4821930");
        demo.put("name", "Aarav Sharma");
        demo.put("dob", "1995-06-14");
        demo.put("gender", "Male");
        demo.put("constituency", "Mylapore");
        demo.put("address", "14 Marina Road, Mylapore");
        demo.put("city", "Chennai");
        demo.put("state", "Tamil Nadu");
        demo.put("pincode", "600028");
        demo.put("mobile", "+91-98XXXXXX42");
        demo.put("status", "ACTIVE");
        demo.put("updatedAt", IdGenerator.nowIso());
        records.put("CIT-2026-8841", demo);
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "voter-id-service", "mcpServer", true, "protocolVersion", "2024-11-05");
    }

    // ==================== REST API ====================

    @GetMapping("/api/voter/records/{citizenId}")
    public ResponseEntity<?> getRecord(@PathVariable String citizenId, jakarta.servlet.http.HttpServletRequest request) {
        if (!canAccessCitizen(request, citizenId)) {
            return forbidden("Not authorized to view this Voter ID record.");
        }
        Map<String, Object> res = lookupRecord(Map.of("citizenId", citizenId));
        return Boolean.TRUE.equals(res.get("found"))
                ? ResponseEntity.ok(res)
                : ResponseEntity.status(HttpStatus.NOT_FOUND).body(res);
    }

    @PostMapping("/api/voter/apply")
    public ResponseEntity<?> apply(@RequestBody(required = false) Map<String, Object> body, jakarta.servlet.http.HttpServletRequest request) {
        Map<String, Object> payload = body != null ? new LinkedHashMap<>(body) : new LinkedHashMap<>();
        String target = resolveOwnedCitizenId(request, payload);
        if (target == null) {
            return forbidden("Cannot submit a Voter ID application for another citizen.");
        }
        if (!target.isEmpty()) payload.put("citizenId", target);
        return ResponseEntity.ok(applyVoterId(payload));
    }

    @PostMapping("/api/voter/update")
    public ResponseEntity<?> update(@RequestBody(required = false) Map<String, Object> body, jakarta.servlet.http.HttpServletRequest request) {
        Map<String, Object> payload = body != null ? new LinkedHashMap<>(body) : new LinkedHashMap<>();
        String target = resolveOwnedCitizenId(request, payload);
        if (target == null) {
            return forbidden("Cannot update another citizen's Voter ID record.");
        }
        if (!target.isEmpty()) payload.put("citizenId", target);
        return ResponseEntity.ok(updateVoterId(payload));
    }

    @GetMapping({"/api/voter/applications", "/api/voter-id/applications"})
    public List<Map<String, Object>> listApplications(jakarta.servlet.http.HttpServletRequest request) {
        ai.samanvay.common.security.AuthPrincipal p = principalOf(request);
        if (isInternal(request) || (p != null && (p.isAdmin() || p.isOperator()))) {
            return new ArrayList<>(applications.values());
        }
        if (p == null) return List.of();
        return applications.values().stream()
                .filter(a -> p.isOwner(String.valueOf(a.get("citizenId"))))
                .toList();
    }

    @GetMapping({"/api/voter/applications/{id}", "/api/voter-id/applications/{id}"})
    public ResponseEntity<?> getApplication(@PathVariable String id, jakarta.servlet.http.HttpServletRequest request) {
        Map<String, Object> app = applications.get(id);
        if (app == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Voter ID application not found: " + id));
        }
        if (!canAccessCitizen(request, String.valueOf(app.get("citizenId")))) {
            return forbidden("Not authorized to view this Voter ID application.");
        }
        return ResponseEntity.ok(app);
    }

    private boolean isInternal(jakarta.servlet.http.HttpServletRequest req) {
        return Boolean.TRUE.equals(req.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_INTERNAL_CALL));
    }

    private ai.samanvay.common.security.AuthPrincipal principalOf(jakarta.servlet.http.HttpServletRequest req) {
        Object o = req.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_AUTH_PRINCIPAL);
        return o instanceof ai.samanvay.common.security.AuthPrincipal p ? p : null;
    }

    private boolean canAccessCitizen(jakarta.servlet.http.HttpServletRequest req, String citizenId) {
        if (isInternal(req)) return true;
        ai.samanvay.common.security.AuthPrincipal p = principalOf(req);
        return p != null && (p.isOwner(citizenId) || p.isAdmin() || p.isOperator());
    }

    private String resolveOwnedCitizenId(jakarta.servlet.http.HttpServletRequest req, Map<String, Object> payload) {
        if (isInternal(req)) return str(payload.get("citizenId"), "");
        ai.samanvay.common.security.AuthPrincipal p = principalOf(req);
        if (p == null) return null;
        String supplied = str(payload.get("citizenId"), "");
        if (!supplied.isEmpty() && !p.isOwner(supplied)) return null;
        return p.userId();
    }

    private ResponseEntity<?> forbidden(String msg) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("success", false, "error", Map.of("code", "FORBIDDEN", "message", msg)));
    }

    // ==================== MCP SERVER (JSON-RPC 2.0) ====================

    @GetMapping("/mcp/tools")
    public Map<String, Object> mcpToolsRest() {
        return Map.of("server", "voter-id-mcp-server", "version", "1.0.0", "tools", toolDefinitions());
    }

    @PostMapping("/mcp")
    @SuppressWarnings("unchecked")
    public ResponseEntity<Map<String, Object>> handleMcp(@RequestBody(required = false) Map<String, Object> req) {
        if (req == null) {
            return ResponseEntity.badRequest().body(rpcError(null, -32600, "Invalid Request"));
        }
        Object id = req.get("id");
        String method = String.valueOf(req.getOrDefault("method", ""));
        Map<String, Object> params = req.get("params") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();

        return switch (method) {
            case "initialize" -> ResponseEntity.ok(rpcResult(id, Map.of(
                    "protocolVersion", "2024-11-05",
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", "voter-id-mcp-server", "version", "1.0.0")
            )));
            case "tools/list" -> ResponseEntity.ok(rpcResult(id, Map.of("tools", toolDefinitions())));
            case "tools/call" -> {
                String name = String.valueOf(params.getOrDefault("name", ""));
                Map<String, Object> args = params.get("arguments") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
                Map<String, Object> data = invokeTool(name, args);
                if (Boolean.FALSE.equals(data.get("success")) && "TOOL_NOT_FOUND".equals(data.get("errorCode"))) {
                    yield ResponseEntity.ok(rpcError(id, -32601, "Unknown MCP tool: " + name));
                }
                yield ResponseEntity.ok(rpcResult(id, Map.of(
                        "content", List.of(Map.of("type", "text", "text", data.toString())),
                        "structuredContent", data,
                        "isError", Boolean.FALSE.equals(data.get("success"))
                )));
            }
            default -> ResponseEntity.ok(rpcError(id, -32601, "Method not found: " + method));
        };
    }

    private List<Map<String, Object>> toolDefinitions() {
        return List.of(
                Map.of(
                        "name", "voter_lookup",
                        "description", "Lookup simulated Voter ID (EPIC) record by citizenId (read-only).",
                        "requiresApproval", false,
                        "inputSchema", Map.of(
                                "type", "object",
                                "properties", Map.of("citizenId", Map.of("type", "string")),
                                "required", List.of("citizenId")
                        )
                ),
                Map.of(
                        "name", "voter_apply",
                        "description", "Submit a new Voter ID registration (Form 6) (mutation — requires user approval).",
                        "requiresApproval", true,
                        "inputSchema", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "citizenId", Map.of("type", "string"),
                                        "name", Map.of("type", "string"),
                                        "dob", Map.of("type", "string"),
                                        "constituency", Map.of("type", "string"),
                                        "address", Map.of("type", "string"),
                                        "city", Map.of("type", "string"),
                                        "mobile", Map.of("type", "string")
                                ),
                                "required", List.of("citizenId")
                        )
                ),
                Map.of(
                        "name", "voter_update",
                        "description", "Update Voter ID (EPIC) details or shift constituency (Form 8) (mutation — requires user approval).",
                        "requiresApproval", true,
                        "inputSchema", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "citizenId", Map.of("type", "string"),
                                        "name", Map.of("type", "string"),
                                        "constituency", Map.of("type", "string"),
                                        "address", Map.of("type", "string"),
                                        "city", Map.of("type", "string"),
                                        "state", Map.of("type", "string"),
                                        "pincode", Map.of("type", "string"),
                                        "mobile", Map.of("type", "string")
                                ),
                                "required", List.of("citizenId")
                        )
                ),
                Map.of(
                        "name", "voter_status",
                        "description", "Check status of a Voter ID application by applicationId (read-only).",
                        "requiresApproval", false,
                        "inputSchema", Map.of(
                                "type", "object",
                                "properties", Map.of("applicationId", Map.of("type", "string")),
                                "required", List.of("applicationId")
                        )
                )
        );
    }

    private Map<String, Object> invokeTool(String name, Map<String, Object> args) {
        return switch (name) {
            case "voter_lookup" -> lookupRecord(args);
            case "voter_apply" -> applyVoterId(args);
            case "voter_update" -> updateVoterId(args);
            case "voter_status" -> checkStatus(args);
            default -> Map.of("success", false, "errorCode", "TOOL_NOT_FOUND", "error", "Unknown tool: " + name);
        };
    }

    // ==================== DOMAIN LOGIC (SIMULATED) ====================

    private Map<String, Object> lookupRecord(Map<String, Object> args) {
        String citizenId = str(args.get("citizenId"), "CIT-2026-8841");
        Map<String, Object> rec = records.get(citizenId);
        if (rec == null) {
            return Map.of("success", false, "found", false, "service", "Voter ID Service", "citizenId", citizenId, "message", "No Voter ID record found.");
        }
        return Map.of("success", true, "found", true, "service", "Voter ID Service", "record", new LinkedHashMap<>(rec), "simulated", true);
    }

    private Map<String, Object> applyVoterId(Map<String, Object> args) {
        String citizenId = str(args.get("citizenId"), "CIT-2026-8841");
        String appId = "EPIC-APP-" + seq.getAndIncrement();
        String now = IdGenerator.nowIso();

        Map<String, Object> rec = records.computeIfAbsent(citizenId, k -> new LinkedHashMap<>());
        rec.putIfAbsent("citizenId", citizenId);
        rec.putIfAbsent("epicNumber", "IND" + (1000000 + new Random().nextInt(8999999)));
        copyIfPresent(args, rec, "name", "dob", "gender", "constituency", "address", "city", "state", "pincode", "mobile");
        rec.put("status", "ENROLMENT_SUBMITTED");
        rec.put("updatedAt", now);

        Map<String, Object> app = new LinkedHashMap<>();
        app.put("applicationId", appId);
        app.put("service", "Voter ID Service");
        app.put("action", "APPLY");
        app.put("citizenId", citizenId);
        app.put("status", "SUBMITTED");
        app.put("displayStatus", "Form 6 Submitted (BLO Verification Pending)");
        app.put("epicNumber", rec.get("epicNumber"));
        app.put("submittedData", new LinkedHashMap<>(args));
        app.put("submittedAt", now);
        app.put("simulated", true);
        applications.put(appId, app);

        Map<String, Object> out = new LinkedHashMap<>(app);
        out.put("success", true);
        return out;
    }

    private Map<String, Object> updateVoterId(Map<String, Object> args) {
        String citizenId = str(args.get("citizenId"), "CIT-2026-8841");
        String appId = "EPIC-UPD-" + seq.getAndIncrement();
        String now = IdGenerator.nowIso();

        Map<String, Object> rec = records.computeIfAbsent(citizenId, k -> new LinkedHashMap<>());
        rec.putIfAbsent("citizenId", citizenId);
        rec.putIfAbsent("epicNumber", "TNQ4821930");
        List<String> updatedFields = new ArrayList<>();
        for (String field : List.of("name", "dob", "gender", "constituency", "address", "city", "state", "pincode", "mobile")) {
            if (args.containsKey(field) && args.get(field) != null && !String.valueOf(args.get(field)).isBlank()) {
                rec.put(field, args.get(field));
                updatedFields.add(field);
            }
        }
        rec.put("status", "ACTIVE");
        rec.put("updatedAt", now);

        Map<String, Object> app = new LinkedHashMap<>();
        app.put("applicationId", appId);
        app.put("service", "Voter ID Service");
        app.put("action", "UPDATE");
        app.put("citizenId", citizenId);
        app.put("status", "UPDATED");
        app.put("displayStatus", "Form 8 Update Accepted");
        app.put("epicNumber", rec.get("epicNumber"));
        app.put("updatedFields", updatedFields);
        app.put("record", new LinkedHashMap<>(rec));
        app.put("submittedAt", now);
        app.put("simulated", true);
        applications.put(appId, app);

        Map<String, Object> out = new LinkedHashMap<>(app);
        out.put("success", true);
        return out;
    }

    private Map<String, Object> checkStatus(Map<String, Object> args) {
        String appId = str(args.get("applicationId"), "");
        Map<String, Object> app = applications.get(appId);
        if (app == null) {
            return Map.of("success", false, "found", false, "service", "Voter ID Service", "applicationId", appId, "message", "Application not found.");
        }
        Map<String, Object> out = new LinkedHashMap<>(app);
        out.put("success", true);
        out.put("found", true);
        return out;
    }

    private void copyIfPresent(Map<String, Object> src, Map<String, Object> dst, String... fields) {
        for (String f : fields) {
            if (src.get(f) != null && !String.valueOf(src.get(f)).isBlank()) {
                dst.put(f, src.get(f));
            }
        }
    }

    private String str(Object o, String fallback) {
        return (o instanceof String s && !s.isBlank()) ? s : fallback;
    }

    private Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("jsonrpc", "2.0");
        res.put("id", id);
        res.put("result", result);
        return res;
    }

    private Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("jsonrpc", "2.0");
        res.put("id", id);
        res.put("error", Map.of("code", code, "message", message));
        return res;
    }
}
