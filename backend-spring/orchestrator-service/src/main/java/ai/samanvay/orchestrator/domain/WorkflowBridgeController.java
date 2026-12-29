package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.WorkflowBridgeDtos.SelectionUpdateRequest;
import ai.samanvay.common.domain.WorkflowBridgeDtos.WorkflowConfirmRequest;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * Citizen-only REST APIs for Phase 7.3 — AI Workspace to Structured Application Bridge.
 * Identity is strictly derived from the verified JWT principal.
 */
@RestController
public class WorkflowBridgeController {

    private final WorkflowBridgeService bridgeService;

    public WorkflowBridgeController(WorkflowBridgeService bridgeService) {
        this.bridgeService = bridgeService;
    }

    @GetMapping("/api/workflows/{workflowId}/review")
    public ResponseEntity<?> reviewWorkflow(@PathVariable String workflowId) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(bridgeService.reviewWorkflow(workflowId, p));
        } catch (WorkflowBridgeService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        } catch (WorkflowBridgeService.ForbiddenException e) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        }
    }

    @PutMapping("/api/workflows/{workflowId}/selection")
    public ResponseEntity<?> updateSelection(@PathVariable String workflowId,
                                             @RequestBody(required = false) SelectionUpdateRequest body) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(bridgeService.updateSelection(workflowId, p, body));
        } catch (WorkflowBridgeService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        } catch (WorkflowBridgeService.ForbiddenException e) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        } catch (WorkflowBridgeService.BadRequestException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage());
        } catch (WorkflowBridgeService.ConflictException e) {
            return error(HttpStatus.CONFLICT, e.code, e.getMessage());
        }
    }

    @PostMapping("/api/workflows/{workflowId}/confirm")
    public ResponseEntity<?> confirmWorkflow(@PathVariable String workflowId,
                                             @RequestBody(required = false) WorkflowConfirmRequest body) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(bridgeService.confirmWorkflow(workflowId, p, body));
        } catch (WorkflowBridgeService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        } catch (WorkflowBridgeService.ForbiddenException e) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        } catch (WorkflowBridgeService.BadRequestException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage());
        } catch (WorkflowBridgeService.ConflictException e) {
            return error(HttpStatus.CONFLICT, e.code, e.getMessage());
        }
    }

    @GetMapping("/api/workflows/{workflowId}/applications")
    public ResponseEntity<?> getWorkflowApplications(@PathVariable String workflowId) {
        AuthPrincipal p = requireCitizen();
        if (p == null) return authError();
        try {
            return ResponseEntity.ok(bridgeService.getWorkflowApplications(workflowId, p));
        } catch (WorkflowBridgeService.NotFoundException e) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        } catch (WorkflowBridgeService.ForbiddenException e) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        }
    }

    private AuthPrincipal requireCitizen() {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return null;
        return p.roles().contains("CITIZEN") ? p : null;
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> authError() {
        if (CitizenJwtFilter.currentPrincipal() == null) {
            return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
        }
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Citizen role required to review or confirm workflow plans.");
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> error(HttpStatus status, String code, String msg) {
        return ResponseEntity.status(status).body(AuthDtos.ApiErrorResponse.of(code, msg));
    }
}
