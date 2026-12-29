package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.SlaDtos.UpdateSlaPolicyRequest;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Strictly ADMIN-only REST APIs for Phase 7.4:
 *  - Eligible operators & reassignment history for an application
 *  - Configurable SLA policies
 *  - Live SQL-backed SLA analytics dashboard
 */
@RestController
public class SlaAndReassignmentController {

    private final SlaAnalyticsService slaService;

    public SlaAndReassignmentController(SlaAnalyticsService slaService) {
        this.slaService = slaService;
    }

    @GetMapping("/api/admin/applications/{applicationId}/eligible-operators")
    public ResponseEntity<?> getEligibleOperators(@PathVariable String applicationId) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(Map.of("success", true,
                    "operators", slaService.listEligibleOperators(applicationId)));
        } catch (SlaAnalyticsService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        }
    }

    @GetMapping("/api/admin/applications/{applicationId}/reassignment-history")
    public ResponseEntity<?> getReassignmentHistory(@PathVariable String applicationId) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(Map.of("success", true,
                    "history", slaService.getReassignmentHistory(applicationId)));
        } catch (SlaAnalyticsService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        }
    }

    @GetMapping("/api/admin/analytics/sla")
    public ResponseEntity<?> getSlaAnalytics(
            @RequestParam(required = false) String serviceCode,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(slaService.computeAnalytics(serviceCode, fromDate, toDate, page, size));
        } catch (SlaAnalyticsService.BadRequestException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage());
        }
    }

    @GetMapping("/api/admin/sla/policies")
    public ResponseEntity<?> listPolicies() {
        AuthPrincipal p = requireAdmin();
        if (p == null) return authError();
        return ResponseEntity.ok(Map.of("success", true, "policies", slaService.listPolicies()));
    }

    @PutMapping("/api/admin/sla/policies")
    public ResponseEntity<?> upsertPolicy(@RequestBody(required = false) UpdateSlaPolicyRequest body) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(Map.of("success", true, "policy", slaService.upsertPolicy(body, p)));
        } catch (SlaAnalyticsService.BadRequestException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage());
        }
    }

    private AuthPrincipal requireAdmin() {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        return (p != null && p.isAdmin()) ? p : null;
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> authError() {
        if (CitizenJwtFilter.currentPrincipal() == null) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Administrator privileges required.");
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> error(HttpStatus status, String code, String msg) {
        return ResponseEntity.status(status).body(AuthDtos.ApiErrorResponse.of(code, msg));
    }
}
