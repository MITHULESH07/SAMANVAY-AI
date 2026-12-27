package ai.samanvay.gov.controller;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.gov.data.MockDataStore;
import ai.samanvay.gov.mcp.McpToolRegistry;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
public class GovController {

    private final McpToolRegistry registry;
    private final MockDataStore store;

    public GovController(McpToolRegistry registry, MockDataStore store) {
        this.registry = registry;
        this.store = store;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "gov-connector-service");
    }

    @PostMapping("/api/gov/identity/verify")
    public Map<String, Object> verifyIdentity(@RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool("verify_identity", body);
    }

    @PostMapping("/api/gov/address/update")
    public Map<String, Object> updateAddress(@RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool("update_address", body);
    }

    @PostMapping("/api/gov/income-certificate/apply")
    public Map<String, Object> applyIncomeCertificate(@RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool("apply_income_certificate", body);
    }

    @PostMapping("/api/gov/schemes/eligibility")
    public Map<String, Object> schemeEligibility(@RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool("get_scheme_eligibility", body);
    }

    @PostMapping("/api/gov/documents/requirements")
    public Map<String, Object> requiredDocuments(@RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool("get_required_documents", body);
    }

    @GetMapping("/api/gov/application/{id}")
    public Map<String, Object> applicationStatus(@PathVariable String id) {
        return registry.executeTool("check_application_status", Map.of("applicationId", id));
    }

    @PostMapping("/internal/mcp/execute/{toolName}")
    public Map<String, Object> executeMcpTool(@PathVariable String toolName, @RequestBody(required = false) Map<String, Object> body) {
        return registry.executeTool(toolName, body);
    }

    @GetMapping("/api/applications")
    public List<Map<String, Object>> getApplications(jakarta.servlet.http.HttpServletRequest request) {
        Object internal = request.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_INTERNAL_CALL);
        Object pObj = request.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_AUTH_PRINCIPAL);
        if (Boolean.TRUE.equals(internal)) {
            return store.getApplications();
        }
        if (pObj instanceof ai.samanvay.common.security.AuthPrincipal p) {
            if (p.isAdmin() || p.isOperator()) {
                return store.getApplications();
            }
            return store.getApplications().stream()
                    .filter(a -> p.isOwner(String.valueOf(a.get("citizenId"))))
                    .toList();
        }
        return List.of();
    }

    @GetMapping("/api/applications/{id}")
    public ResponseEntity<?> getApplicationById(@PathVariable String id, jakarta.servlet.http.HttpServletRequest request) {
        Map<String, Object> app = store.getApplicationById(id);
        if (app == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", Map.of("code", "NOT_FOUND", "message", "Application not found")));
        }
        Object internal = request.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_INTERNAL_CALL);
        Object pObj = request.getAttribute(ai.samanvay.common.security.SecurityConstants.ATTR_AUTH_PRINCIPAL);
        if (!Boolean.TRUE.equals(internal)) {
            if (!(pObj instanceof ai.samanvay.common.security.AuthPrincipal p)
                    || (!p.isAdmin() && !p.isOperator() && !p.isOwner(String.valueOf(app.get("citizenId"))))) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("success", false, "error", Map.of("code", "FORBIDDEN", "message", "Not authorized to view this application.")));
            }
        }
        return ResponseEntity.ok(app);
    }

    @PutMapping("/internal/applications/{id}")
    public ResponseEntity<?> updateApplication(@PathVariable String id, @RequestBody Map<String, Object> patch) {
        Map<String, Object> updated = store.updateApplication(id, patch);
        if (updated == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("success", false));
        }
        return ResponseEntity.ok(updated);
    }

    @GetMapping("/api/services")
    public List<Map<String, Object>> getServices() {
        return store.getServicesRegistry();
    }

    @GetMapping("/api/tools")
    public List<Map<String, Object>> getTools() {
        return registry.listTools();
    }

    @GetMapping("/api/schemes")
    public List<Map<String, Object>> getSchemes() {
        return store.getSchemes();
    }

    @GetMapping("/api/citizen")
    public CitizenProfile getCitizen() {
        return store.getCitizen();
    }
}
