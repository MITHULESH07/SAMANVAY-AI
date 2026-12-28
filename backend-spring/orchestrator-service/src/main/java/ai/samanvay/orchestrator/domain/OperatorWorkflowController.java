package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.ApplicationRecordDto;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.domain.OperatorDtos.*;
import static ai.samanvay.common.domain.OperatorDtos.VALID_PERMISSIONS;
import static ai.samanvay.common.domain.OperatorDtos.VALID_SERVICE_CODES;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * REST Controller for:
 *  - Admin operator assignment management (/api/admin/operators, /api/admin/assignments/**)
 *  - Operator service-specific queue & manual verification actions (/api/operator/**)
 *  - Citizen response to additional-information requests (/api/applications/{id}/respond-info)
 *
 * Strictly enforces Module 1 RBAC + explicit operator_service_assignments permissions.
 */
@RestController
public class OperatorWorkflowController {

    private final OperatorAssignmentRepository assignRepo;
    private final DomainDataRepository domainRepo;
    private final DomainLifecycleService lifecycle;
    private final SamanvayDatabaseService db;

    public OperatorWorkflowController(OperatorAssignmentRepository assignRepo,
                                      DomainDataRepository domainRepo,
                                      DomainLifecycleService lifecycle,
                                      SamanvayDatabaseService db) {
        this.assignRepo = assignRepo;
        this.domainRepo = domainRepo;
        this.lifecycle = lifecycle;
        this.db = db;
    }

    // ==================== ADMIN ASSIGNMENT APIs ====================

    @GetMapping("/api/admin/operators")
    public ResponseEntity<?> listOperators() {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        return ResponseEntity.ok(Map.of("success", true, "operators", assignRepo.listOperators()));
    }

    @GetMapping("/api/admin/assignments")
    public ResponseEntity<?> listAssignments(
            @RequestParam(required = false) String operatorId,
            @RequestParam(required = false) String serviceCode,
            @RequestParam(defaultValue = "false") boolean activeOnly) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        return ResponseEntity.ok(Map.of("success", true, "assignments", assignRepo.listAssignments(operatorId, serviceCode, activeOnly)));
    }

    @GetMapping("/api/admin/assignments/operator/{operatorId}")
    public ResponseEntity<?> getOperatorAssignments(@PathVariable String operatorId) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        return ResponseEntity.ok(Map.of("success", true, "assignments", assignRepo.listAssignments(operatorId, null, false)));
    }

    @PostMapping("/api/admin/assignments")
    public ResponseEntity<?> createAssignment(@RequestBody(required = false) CreateAssignmentRequest req) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        if (req == null || req.operatorId() == null || req.operatorId().isBlank()
                || req.serviceCode() == null || req.serviceCode().isBlank()) {
            return badRequest("operatorId and serviceCode are required.");
        }
        String serviceCode = req.serviceCode().trim().toUpperCase();
        if (!VALID_SERVICE_CODES.contains(serviceCode)) {
            return badRequest("Invalid serviceCode. Allowed: AADHAAR, PAN, VOTER_ID");
        }
        SamanvayDatabaseService.UserAccountRecord target = db.findAccountById(req.operatorId().trim());
        if (target == null) return notFound("Operator user account not found.");
        if (!target.roles().contains("OPERATOR")) {
            return badRequest("User must have the OPERATOR platform role before assigning services.");
        }

        List<String> perms = sanitizePermissions(req.permissions());
        try {
            OperatorAssignmentDto created = assignRepo.createAssignment(target.id(), serviceCode, perms, p.userId());
            db.writeAuditLog(p.userId(), "OPERATOR_ASSIGNMENT_CREATED", "ASSIGNMENT", created.id(), "SUCCESS",
                    Map.of("operatorId", target.id(), "serviceCode", serviceCode, "permissions", perms));
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "assignment", created));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(AuthDtos.ApiErrorResponse.of("DUPLICATE_ASSIGNMENT", e.getMessage()));
        }
    }

    @PutMapping("/api/admin/assignments/{assignmentId}")
    public ResponseEntity<?> updateAssignment(@PathVariable String assignmentId, @RequestBody(required = false) UpdateAssignmentRequest req) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        if (req == null) return badRequest("Request body is required.");

        OperatorAssignmentDto existing = assignRepo.findAssignmentById(assignmentId);
        if (existing == null) return notFound("Assignment not found.");

        List<String> perms = req.permissions() != null ? sanitizePermissions(req.permissions()) : null;
        try {
            OperatorAssignmentDto updated = assignRepo.updateAssignment(assignmentId, perms, req.active());
            db.writeAuditLog(p.userId(), "OPERATOR_ASSIGNMENT_UPDATED", "ASSIGNMENT", assignmentId, "SUCCESS",
                    Map.of("operatorId", existing.operatorId(), "serviceCode", existing.serviceCode(),
                            "active", updated.active(), "permissions", updated.permissions()));
            return ResponseEntity.ok(Map.of("success", true, "assignment", updated));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(AuthDtos.ApiErrorResponse.of("CONFLICT", e.getMessage()));
        }
    }

    @DeleteMapping("/api/admin/assignments/{assignmentId}")
    public ResponseEntity<?> deactivateAssignment(@PathVariable String assignmentId) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        OperatorAssignmentDto existing = assignRepo.findAssignmentById(assignmentId);
        if (existing == null) return notFound("Assignment not found.");

        OperatorAssignmentDto updated = assignRepo.updateAssignment(assignmentId, null, false);
        db.writeAuditLog(p.userId(), "OPERATOR_ASSIGNMENT_DEACTIVATED", "ASSIGNMENT", assignmentId, "SUCCESS",
                Map.of("operatorId", existing.operatorId(), "serviceCode", existing.serviceCode()));
        return ResponseEntity.ok(Map.of("success", true, "assignment", updated));
    }

    // ==================== OPERATOR QUEUE & MANUAL VERIFICATION ====================

    @GetMapping("/api/operator/services")
    public ResponseEntity<?> getMyAssignedServices() {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator or Admin role required.");

        if (p.isAdmin() && !p.isOperator()) {
            return ResponseEntity.ok(Map.of("success", true, "isAdmin", true,
                    "services", List.of("AADHAAR", "PAN", "VOTER_ID"), "assignments", List.of()));
        }
        List<OperatorAssignmentDto> active = assignRepo.listAssignments(p.userId(), null, true);
        List<String> codes = active.stream().map(OperatorAssignmentDto::serviceCode).toList();
        return ResponseEntity.ok(Map.of("success", true, "isAdmin", p.isAdmin(), "services", codes, "assignments", active));
    }

    @GetMapping("/api/operator/applications")
    public ResponseEntity<?> listOperatorApplications(
            @RequestParam(required = false) String serviceCode,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) String fromDate,
            @RequestParam(required = false) String toDate) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator or Admin role required.");

        Set<String> allowed = p.isAdmin()
                ? VALID_SERVICE_CODES
                : assignRepo.getAssignedServiceCodes(p.userId());

        if (serviceCode != null && !serviceCode.isBlank()) {
            String sc = serviceCode.trim().toUpperCase();
            if (!allowed.contains(sc)) {
                db.writeAuditLog(p.userId(), "UNAUTHORIZED_SERVICE_QUEUE_ACCESS", "SERVICE", sc, "FORBIDDEN", Map.of());
                return forbidden("You are not assigned to service: " + sc);
            }
        }

        List<OperatorApplicationDto> apps = assignRepo.listApplicationsForServices(allowed, serviceCode, status, search, fromDate, toDate);
        return ResponseEntity.ok(Map.of("success", true, "applications", apps, "assignedServices", new ArrayList<>(allowed)));
    }

    @GetMapping("/api/operator/applications/{applicationId}")
    public ResponseEntity<?> getOperatorApplication(@PathVariable String applicationId) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator or Admin role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !assignRepo.hasPermission(p.userId(), app.serviceCode(), "VIEW_APPLICATIONS")) {
            db.writeAuditLog(p.userId(), "UNAUTHORIZED_APPLICATION_ACCESS", "APPLICATION", app.id(), "FORBIDDEN",
                    Map.of("serviceCode", app.serviceCode()));
            return forbidden("You are not assigned to view " + app.serviceCode() + " applications.");
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "application", app,
                "history", domainRepo.listApplicationHistory(app.id(), true)
        ));
    }

    @PostMapping("/api/admin/applications/{applicationId}/reassign")
    public ResponseEntity<?> adminReassignApplication(@PathVariable String applicationId,
                                                      @RequestBody(required = false) AdminReassignRequest body) {
        AuthPrincipal p = requireAdmin();
        if (p == null) return adminRequired();
        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        String targetOperatorId = body != null && body.operatorId() != null ? body.operatorId().trim() : "";
        String reason = body != null && body.reason() != null ? body.reason().trim() : "";
        if (reason.isBlank()) return badRequest("A reason is required for administrator claim override/reassignment.");

        if (!targetOperatorId.isEmpty()) {
            SamanvayDatabaseService.UserAccountRecord target = db.findAccountById(targetOperatorId);
            if (target == null) return notFound("Target operator account not found.");
            if (!target.roles().contains("OPERATOR")) {
                return badRequest("Target user must hold the OPERATOR platform role.");
            }
            if (!assignRepo.hasPermission(targetOperatorId, app.serviceCode(), "VIEW_APPLICATIONS")) {
                return badRequest("Target operator is not actively assigned to " + app.serviceCode() + ".");
            }
        }

        String previousOwner = app.assignedOperatorId();
        assignRepo.forceReassignApplication(app.id(), targetOperatorId.isEmpty() ? null : targetOperatorId);
        domainRepo.insertStatusHistory(
                app.id(), app.applicationStatus(), app.applicationStatus(),
                p.userId(), "ADMIN",
                "Admin reassigned claim from " + (previousOwner != null ? previousOwner : "UNCLAIMED")
                        + " to " + (targetOperatorId.isEmpty() ? "UNCLAIMED" : targetOperatorId) + ". Reason: " + reason,
                null, Map.of("action", "ADMIN_CLAIM_OVERRIDE")
        );
        db.writeAuditLog(p.userId(), "ADMIN_CLAIM_OVERRIDE", "APPLICATION", app.id(), "SUCCESS",
                Map.of("serviceCode", app.serviceCode(),
                        "previousOperatorId", previousOwner != null ? previousOwner : "NONE",
                        "newOperatorId", targetOperatorId.isEmpty() ? "UNCLAIMED" : targetOperatorId,
                        "reason", reason));
        return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
    }

    @PostMapping("/api/operator/applications/{applicationId}/prepare")
    public ResponseEntity<?> prepareApplication(@PathVariable String applicationId,
                                                @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !(assignRepo.hasPermission(p.userId(), app.serviceCode(), "VERIFY_DOCUMENTS")
                || assignRepo.hasPermission(p.userId(), app.serviceCode(), "UPDATE_STATUS"))) {
            return forbidden("Missing VERIFY_DOCUMENTS or UPDATE_STATUS permission for " + app.serviceCode());
        }
        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "PREPARE");
        if (claimConflict != null) return claimConflict;

        String remarks = (body != null && body.remarks() != null && !body.remarks().isBlank())
                ? body.remarks().trim() : "Application prepared and checked for manual portal submission.";
        try {
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.READY_FOR_SUBMISSION,
                    null, remarks, body != null ? body.internalRemarks() : null, p);
            db.writeAuditLog(p.userId(), "OPERATOR_APPLICATION_PREPARED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode()));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    @PostMapping("/api/operator/applications/{applicationId}/record-submission")
    public ResponseEntity<?> recordExternalSubmission(@PathVariable String applicationId,
                                                      @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !assignRepo.hasPermission(p.userId(), app.serviceCode(), "UPDATE_STATUS")) {
            return forbidden("Missing UPDATE_STATUS permission for " + app.serviceCode());
        }
        if (body == null || !Boolean.TRUE.equals(body.confirmedExternalSubmission())) {
            return badRequest("Explicit confirmation (confirmedExternalSubmission=true) is required to record an external portal submission.");
        }
        String extRef = body.externalPortalReference() != null ? body.externalPortalReference().trim() : "";
        String remarks = body.remarks() != null ? body.remarks().trim() : "";
        if (extRef.isBlank() && remarks.isBlank()) {
            return badRequest("An external portal acknowledgement reference or submission evidence remarks are required.");
        }

        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "RECORD_SUBMISSION");
        if (claimConflict != null) return claimConflict;

        try {
            String note = remarks.isBlank()
                    ? "Operator confirmed external portal submission (Ref: " + extRef + ")."
                    : remarks;
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.SUBMITTED,
                    extRef.isBlank() ? null : extRef, note, body.internalRemarks(), p);
            db.writeAuditLog(p.userId(), "OPERATOR_SUBMISSION_RECORDED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode(), "externalReference", extRef));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    @PostMapping("/api/operator/applications/{applicationId}/start-verification")
    public ResponseEntity<?> startVerification(@PathVariable String applicationId,
                                               @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !(assignRepo.hasPermission(p.userId(), app.serviceCode(), "VERIFY_DOCUMENTS")
                || assignRepo.hasPermission(p.userId(), app.serviceCode(), "UPDATE_STATUS"))) {
            return forbidden("Missing VERIFY_DOCUMENTS or UPDATE_STATUS permission for " + app.serviceCode());
        }

        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "START_VERIFICATION");
        if (claimConflict != null) return claimConflict;

        ApplicationStatus current = ApplicationStatus.valueOf(app.applicationStatus());
        if (current != ApplicationStatus.SUBMITTED && current != ApplicationStatus.ADDITIONAL_INFO_REQUIRED) {
            return conflict("SUBMISSION_REQUIRED",
                    "Cannot start verification while status is " + current + ". Prepare the application and explicitly record external portal submission first.");
        }

        String remarks = (body != null && body.remarks() != null && !body.remarks().isBlank())
                ? body.remarks().trim()
                : "Operator started manual verification on external portal.";
        try {
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.UNDER_VERIFICATION,
                    body != null ? body.externalPortalReference() : null, remarks,
                    body != null ? body.internalRemarks() : null, p);
            assignRepo.setAdditionalInfoRequest(app.id(), null);
            db.writeAuditLog(p.userId(), "OPERATOR_VERIFICATION_STARTED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode()));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    @PostMapping("/api/operator/applications/{applicationId}/request-info")
    public ResponseEntity<?> requestAdditionalInfo(@PathVariable String applicationId,
                                                     @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !assignRepo.hasPermission(p.userId(), app.serviceCode(), "REQUEST_INFORMATION")) {
            return forbidden("Missing REQUEST_INFORMATION permission for " + app.serviceCode());
        }
        String message = body != null && body.remarks() != null && !body.remarks().isBlank()
                ? body.remarks().trim()
                : (body != null && body.reason() != null ? body.reason().trim() : "");
        if (message.isBlank()) return badRequest("Please specify what additional information is required.");

        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "REQUEST_INFO");
        if (claimConflict != null) return claimConflict;

        assignRepo.setAdditionalInfoRequest(app.id(), message);
        try {
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.ADDITIONAL_INFO_REQUIRED,
                    null, "Additional information requested: " + message, body != null ? body.internalRemarks() : null, p);
            db.writeAuditLog(p.userId(), "OPERATOR_INFO_REQUESTED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode()));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    @PostMapping("/api/operator/applications/{applicationId}/approve")
    public ResponseEntity<?> recordApproval(@PathVariable String applicationId,
                                            @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !assignRepo.hasPermission(p.userId(), app.serviceCode(), "APPROVE_APPLICATION")) {
            return forbidden("Missing APPROVE_APPLICATION permission for " + app.serviceCode());
        }
        String extRef = body != null && body.externalPortalReference() != null ? body.externalPortalReference().trim() : "";
        String remarks = body != null && body.remarks() != null ? body.remarks().trim() : "";
        if (extRef.isBlank() && remarks.isBlank()) {
            return badRequest("External portal reference or verification remarks are required to record approval.");
        }

        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "APPROVE");
        if (claimConflict != null) return claimConflict;

        try {
            String note = remarks.isBlank()
                    ? "Operator recorded external portal approval (Ref: " + extRef + ")."
                    : remarks;
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.APPROVED,
                    extRef.isBlank() ? null : extRef, note, body != null ? body.internalRemarks() : null, p);
            assignRepo.setAdditionalInfoRequest(app.id(), null);
            db.writeAuditLog(p.userId(), "OPERATOR_APPROVAL_RECORDED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode(), "externalReference", extRef));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    @PostMapping("/api/operator/applications/{applicationId}/reject")
    public ResponseEntity<?> recordRejection(@PathVariable String applicationId,
                                             @RequestBody(required = false) OperatorActionRequest body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) return forbidden("Operator role required.");

        OperatorApplicationDto app = assignRepo.findOperatorApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isAdmin() && !assignRepo.hasPermission(p.userId(), app.serviceCode(), "REJECT_APPLICATION")) {
            return forbidden("Missing REJECT_APPLICATION permission for " + app.serviceCode());
        }
        String reason = body != null && body.reason() != null && !body.reason().isBlank()
                ? body.reason().trim()
                : (body != null && body.remarks() != null ? body.remarks().trim() : "");
        if (reason.isBlank()) {
            return badRequest("A rejection reason is required.");
        }

        ResponseEntity<?> claimConflict = enforceClaimOwnership(p, app, "REJECT");
        if (claimConflict != null) return claimConflict;

        try {
            lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.REJECTED,
                    body != null ? body.externalPortalReference() : null,
                    "Operator recorded rejection: " + reason,
                    body != null ? body.internalRemarks() : null, p);
            assignRepo.setAdditionalInfoRequest(app.id(), null);
            db.writeAuditLog(p.userId(), "OPERATOR_REJECTION_RECORDED", "APPLICATION", app.id(), "SUCCESS",
                    Map.of("serviceCode", app.serviceCode(), "reason", reason));
            return ResponseEntity.ok(Map.of("success", true, "application", assignRepo.findOperatorApplicationById(app.id())));
        } catch (IllegalStateException e) {
            return conflict("INVALID_TRANSITION", e.getMessage());
        }
    }

    private ResponseEntity<?> enforceClaimOwnership(AuthPrincipal actor, OperatorApplicationDto app, String action) {
        if (actor.isAdmin()) {
            return null; // Admin uses explicit audited reassignment or override
        }
        if (!assignRepo.claimApplication(app.id(), actor.userId())) {
            db.writeAuditLog(actor.userId(), "OPERATOR_CLAIM_CONFLICT", "APPLICATION", app.id(), "CONFLICT",
                    Map.of("serviceCode", app.serviceCode(), "action", action,
                            "currentOwner", app.assignedOperatorId() != null ? app.assignedOperatorId() : "OTHER"));
            return conflict("ALREADY_CLAIMED",
                    "This application is already claimed by another operator. Request an administrator reassignment if needed.");
        }
        return null;
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> conflict(String code, String msg) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(AuthDtos.ApiErrorResponse.of(code, msg));
    }

    // ==================== CITIZEN ADDITIONAL INFO RESPONSE ====================

    @PostMapping("/api/applications/{applicationId}/respond-info")
    public ResponseEntity<?> citizenRespondInfo(@PathVariable String applicationId,
                                                @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        if (p == null) return unauthorized();
        ApplicationRecordDto app = domainRepo.findApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isOwner(app.citizenId())) {
            return forbidden("Only the owning citizen may respond to an additional-information request.");
        }
        if (!ApplicationStatus.ADDITIONAL_INFO_REQUIRED.name().equals(app.applicationStatus())) {
            return badRequest("This application is not currently awaiting additional information.");
        }
        String responseText = body != null && body.get("response") instanceof String s ? s.trim() : "";
        if (responseText.isBlank()) return badRequest("Response text is required.");

        assignRepo.setAdditionalInfoRequest(app.id(), null);
        lifecycle.transitionApplicationStatus(app.id(), ApplicationStatus.UNDER_VERIFICATION, null,
                "Citizen provided requested information: " + responseText, null, p);
        db.writeAuditLog(p.userId(), "CITIZEN_INFO_PROVIDED", "APPLICATION", app.id(), "SUCCESS",
                Map.of("serviceCode", app.serviceCode()));
        return ResponseEntity.ok(Map.of("success", true, "application", domainRepo.findApplicationById(app.id())));
    }

    // ==================== HELPERS ====================

    private AuthPrincipal requireAdmin() {
        AuthPrincipal p = CitizenJwtFilter.currentPrincipal();
        return (p != null && p.isAdmin()) ? p : null;
    }

    private List<String> sanitizePermissions(List<String> input) {
        if (input == null || input.isEmpty()) {
            return List.of("VIEW_APPLICATIONS", "VERIFY_DOCUMENTS", "UPDATE_STATUS", "REQUEST_INFORMATION");
        }
        List<String> valid = input.stream()
                .filter(Objects::nonNull)
                .map(s -> s.trim().toUpperCase())
                .filter(VALID_PERMISSIONS::contains)
                .distinct()
                .toList();
        return valid.isEmpty() ? List.of("VIEW_APPLICATIONS") : valid;
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> forbidden(String msg) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", msg));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> adminRequired() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", "Administrator privileges required."));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> badRequest(String msg) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(AuthDtos.ApiErrorResponse.of("INVALID_INPUT", msg));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> notFound(String msg) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", msg));
    }
}
