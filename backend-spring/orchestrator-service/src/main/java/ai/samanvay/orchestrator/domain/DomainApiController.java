package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.DomainDtos.*;
import ai.samanvay.common.domain.DomainStatuses.ApplicationStatus;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import ai.samanvay.orchestrator.data.SamanvayDatabaseService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Module 2 REST API Controller exposing normalized citizen profiles, addresses,
 * masked identity records, parent service requests, independent service operations,
 * application tracking & immutable status history, document metadata, and consent records.
 *
 * Strictly enforces Module 1 AuthPrincipal identity, ownership, and RBAC.
 */
@RestController
public class DomainApiController {

    private final DomainDataRepository repo;
    private final DomainLifecycleService lifecycle;
    private final SamanvayDatabaseService db;

    public DomainApiController(DomainDataRepository repo, DomainLifecycleService lifecycle, SamanvayDatabaseService db) {
        this.repo = repo;
        this.lifecycle = lifecycle;
        this.db = db;
    }

    // ==================== CITIZEN PROFILE ====================

    @GetMapping("/api/citizen/profile")
    public ResponseEntity<?> getMyProfile() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        CitizenProfileDto profile = repo.findProfileByUserId(p.userId());
        if (profile == null) {
            // Auto-initialize minimal profile linked to Module 1 authenticated user
            profile = repo.upsertProfile(p.userId(),
                    p.fullName().isBlank() ? "Citizen" : p.fullName(),
                    null, p.email(), null, "BASIC");
        }
        return ResponseEntity.ok(Map.of("success", true, "profile", profile));
    }

    @PutMapping("/api/citizen/profile")
    public ResponseEntity<?> updateMyProfile(@RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        String suppliedUserId = firstNonBlank(body, "userId", "citizenId");
        if (!suppliedUserId.isEmpty() && !p.isOwner(suppliedUserId)) {
            return forbidden("Cannot modify another citizen's profile.");
        }

        String fullName = firstNonBlank(body, "fullName", "name");
        if (fullName.isBlank()) fullName = p.fullName().isBlank() ? "Citizen" : p.fullName();
        String dob = firstNonBlank(body, "dateOfBirth", "dob");
        String phone = firstNonBlank(body, "phone", "mobile");
        String completion = (!fullName.isBlank() && !dob.isBlank() && !phone.isBlank()) ? "COMPLETE" : "BASIC";

        CitizenProfileDto updated = repo.upsertProfile(p.userId(), fullName, dob, p.email(), phone, completion);
        return ResponseEntity.ok(Map.of("success", true, "profile", updated));
    }

    @GetMapping("/api/citizen/addresses")
    public ResponseEntity<?> listAddresses() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        CitizenProfileDto profile = repo.findProfileByUserId(p.userId());
        if (profile == null) {
            return ResponseEntity.ok(Map.of("success", true, "addresses", List.of()));
        }
        return ResponseEntity.ok(Map.of("success", true, "addresses", repo.listAddresses(profile.id())));
    }

    @PostMapping("/api/citizen/addresses")
    public ResponseEntity<?> addAddress(@RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        String suppliedOwner = firstNonBlank(body, "userId", "citizenId");
        if (!suppliedOwner.isEmpty() && !p.isOwner(suppliedOwner)) {
            return forbidden("Cannot add an address to another citizen's profile.");
        }

        String addressLine = firstNonBlank(body, "addressLine", "address");
        String city = str(body.get("city"));
        String state = str(body.get("state"));
        String postalCode = firstNonBlank(body, "postalCode", "pincode", "pinCode");
        if (addressLine.isBlank() || city.isBlank() || state.isBlank() || postalCode.isBlank()) {
            return badRequest("addressLine, city, state, and postalCode are required.");
        }
        CitizenProfileDto profile = repo.findProfileByUserId(p.userId());
        if (profile == null) {
            profile = repo.upsertProfile(p.userId(), p.fullName().isBlank() ? "Citizen" : p.fullName(), null, p.email(), null, "BASIC");
        }
        boolean isPrimary = Boolean.TRUE.equals(body.get("isPrimary")) || repo.listAddresses(profile.id()).isEmpty();
        CitizenAddressDto addr = repo.addAddress(
                profile.id(), addressLine, city, str(body.get("district")),
                state, postalCode, str(body.get("country")), str(body.get("addressType")), isPrimary
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "address", addr));
    }

    @PutMapping("/api/citizen/addresses/{addressId}")
    public ResponseEntity<?> updateAddress(@PathVariable String addressId, @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        CitizenProfileDto profile = repo.findProfileByUserId(p.userId());
        if (profile == null) return notFound("Citizen profile not found.");

        CitizenAddressDto existing = repo.findAddressById(addressId);
        if (existing == null) return notFound("Address not found.");
        if (!profile.id().equals(existing.citizenProfileId())) {
            return forbidden("Not authorized to update another citizen's address.");
        }

        String addressLine = firstNonBlank(body, "addressLine", "address");
        String city = str(body.get("city"));
        String state = str(body.get("state"));
        String postalCode = firstNonBlank(body, "postalCode", "pincode", "pinCode");
        if (addressLine.isBlank()) addressLine = existing.addressLine();
        if (city.isBlank()) city = existing.city();
        if (state.isBlank()) state = existing.state();
        if (postalCode.isBlank()) postalCode = existing.postalCode();
        Boolean isPrimary = body.get("isPrimary") instanceof Boolean b ? b : null;

        CitizenAddressDto updated = repo.updateAddress(
                addressId, profile.id(), addressLine, city, str(body.get("district")),
                state, postalCode, str(body.get("country")),
                str(body.get("addressType")).isBlank() ? existing.addressType() : str(body.get("addressType")),
                isPrimary
        );
        return ResponseEntity.ok(Map.of("success", true, "address", updated));
    }

    @DeleteMapping("/api/citizen/addresses/{addressId}")
    public ResponseEntity<?> deleteAddress(@PathVariable String addressId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();

        CitizenProfileDto profile = repo.findProfileByUserId(p.userId());
        if (profile == null) return notFound("Citizen profile not found.");

        CitizenAddressDto existing = repo.findAddressById(addressId);
        if (existing == null) return notFound("Address not found.");
        if (!profile.id().equals(existing.citizenProfileId())) {
            return forbidden("Not authorized to delete another citizen's address.");
        }

        repo.deleteAddress(addressId, profile.id());
        return ResponseEntity.ok(Map.of("success", true, "deleted", true));
    }

    @GetMapping("/api/citizen/identity-records")
    public ResponseEntity<?> getMyIdentityRecords() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        return ResponseEntity.ok(Map.of("success", true, "identityRecords", repo.listIdentityRecords(p.userId())));
    }

    // ==================== SERVICE REQUESTS & OPERATIONS ====================

    @PostMapping("/api/requests")
    public ResponseEntity<?> createRequest(@RequestBody(required = false) CreateRequestPayload payload) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        try {
            ServiceRequestDto created = lifecycle.createMultiServiceRequest(p, payload);
            db.writeAuditLog(p.userId(), "SERVICE_REQUEST_CREATED", "SERVICE_REQUEST", created.id(), "SUCCESS",
                    Map.of("requestType", created.requestType(), "operationCount", created.operations().size()));
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "request", created));
        } catch (IllegalArgumentException e) {
            return badRequest(e.getMessage());
        }
    }

    @GetMapping("/api/requests")
    public ResponseEntity<?> listRequests() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        String citizenFilter = (p.isAdmin() || p.isOperator()) ? null : p.userId();
        List<ServiceRequestDto> requests = repo.listRequestsByCitizen(citizenFilter);
        return ResponseEntity.ok(Map.of("success", true, "requests", requests));
    }

    @GetMapping("/api/requests/{requestId}")
    public ResponseEntity<?> getRequest(@PathVariable String requestId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ServiceRequestDto req = repo.findRequestById(requestId, true);
        if (req == null) return notFound("Service request not found.");
        if (!canReadCitizen(p, req.citizenId())) return forbidden("Not authorized to view this request.");
        return ResponseEntity.ok(Map.of("success", true, "request", req));
    }

    @GetMapping("/api/requests/{requestId}/operations")
    public ResponseEntity<?> getRequestOperations(@PathVariable String requestId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ServiceRequestDto req = repo.findRequestById(requestId, true);
        if (req == null) return notFound("Service request not found.");
        if (!canReadCitizen(p, req.citizenId())) return forbidden("Not authorized to view these operations.");
        return ResponseEntity.ok(Map.of("success", true, "operations", req.operations()));
    }

    @GetMapping("/api/requests/{requestId}/events")
    public ResponseEntity<?> getRequestEvents(@PathVariable String requestId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ServiceRequestDto req = repo.findRequestById(requestId, false);
        if (req == null) return notFound("Service request not found.");
        if (!canReadCitizen(p, req.citizenId())) return forbidden("Not authorized to view these events.");
        return ResponseEntity.ok(Map.of("success", true, "events", repo.listEventsByRequest(req.id())));
    }

    // ==================== APPLICATIONS & HISTORY ====================

    @GetMapping("/api/applications")
    public ResponseEntity<?> listApplications() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        String citizenFilter = (p.isAdmin() || p.isOperator()) ? null : p.userId();
        List<ApplicationRecordDto> apps = repo.listApplications(citizenFilter);
        return ResponseEntity.ok(apps);
    }

    @GetMapping("/api/applications/{applicationId}")
    public ResponseEntity<?> getApplication(@PathVariable String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ApplicationRecordDto app = repo.findApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!canReadCitizen(p, app.citizenId())) return forbidden("Not authorized to view this application.");
        return ResponseEntity.ok(enrichApplicationForView(app));
    }

    private Map<String, Object> enrichApplicationForView(ApplicationRecordDto app) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", app.id());
        out.put("applicationReference", app.applicationReference());
        out.put("serviceOperationId", app.serviceOperationId());
        out.put("serviceRequestId", app.serviceRequestId());
        out.put("citizenId", app.citizenId());
        out.put("serviceCode", app.serviceCode());
        out.put("externalPortalReference", app.externalPortalReference());
        out.put("applicationStatus", app.applicationStatus());
        out.put("submittedAt", app.submittedAt());
        out.put("lastUpdatedAt", app.lastUpdatedAt());
        out.put("decisionAt", app.decisionAt());
        out.put("createdAt", app.createdAt());
        out.put("updatedAt", app.updatedAt());
        out.put("version", app.version());
        out.put("documents", app.documents());
        // Expose safe citizen-facing additionalInfoRequest & assignedOperatorId (no internal remarks!)
        try (var conn = db.openConnection();
             var ps = conn.prepareStatement("SELECT additional_info_request, assigned_operator_id FROM application_records WHERE id = ?")) {
            ps.setString(1, app.id());
            try (var rs = ps.executeQuery()) {
                if (rs.next()) {
                    out.put("additionalInfoRequest", rs.getString("additional_info_request"));
                    out.put("assignedOperatorId", rs.getString("assigned_operator_id"));
                }
            }
        } catch (Exception ignored) {}
        return out;
    }

    @GetMapping("/api/applications/{applicationId}/history")
    public ResponseEntity<?> getApplicationHistory(@PathVariable String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ApplicationRecordDto app = repo.findApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!canReadCitizen(p, app.citizenId())) return forbidden("Not authorized to view application history.");
        boolean includeInternal = p.isAdmin() || p.isOperator();
        return ResponseEntity.ok(Map.of("success", true, "history", repo.listApplicationHistory(app.id(), includeInternal)));
    }

    @PostMapping("/api/applications/{applicationId}/status")
    public ResponseEntity<?> updateApplicationStatus(@PathVariable String applicationId, @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        ApplicationRecordDto existing = repo.findApplicationById(applicationId);
        if (existing == null) return notFound("Application not found.");

        String statusStr = str(body.get("status")).toUpperCase();
        ApplicationStatus target;
        try {
            target = ApplicationStatus.valueOf(statusStr);
        } catch (IllegalArgumentException e) {
            return badRequest("Invalid application status: " + statusStr);
        }

        // Citizens may only cancel their own draft/pending applications;
        // verification/approval/submission transitions require OPERATOR or ADMIN.
        if (!p.isAdmin() && !p.isOperator()) {
            if (!p.isOwner(existing.citizenId()) || target != ApplicationStatus.CANCELLED) {
                return forbidden("Only authorized operators or admins may record application verification or status transitions.");
            }
        }

        try {
            ApplicationRecordDto updated = lifecycle.transitionApplicationStatus(
                    existing.id(), target,
                    str(body.get("externalPortalReference")),
                    str(body.get("remarks")),
                    (p.isAdmin() || p.isOperator()) ? str(body.get("internalRemarks")) : null,
                    p
            );
            return ResponseEntity.ok(Map.of("success", true, "application", updated));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(AuthDtos.ApiErrorResponse.of("INVALID_STATUS_TRANSITION", e.getMessage()));
        } catch (NoSuchElementException e) {
            return notFound(e.getMessage());
        }
    }

    @PostMapping("/api/applications/{applicationId}/documents")
    public ResponseEntity<?> attachDocument(@PathVariable String applicationId, @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        ApplicationRecordDto app = repo.findApplicationById(applicationId);
        if (app == null) return notFound("Application not found.");
        if (!p.isOwner(app.citizenId())) return forbidden("Only the owning citizen may attach documents to this application.");

        String docId = str(body.get("documentId"));
        String purpose = firstNonBlank(body, "documentPurpose", "purpose");
        if (docId.isBlank() || purpose.isBlank()) return badRequest("documentId and documentPurpose are required.");

        DocumentMetadataDto doc = repo.findDocumentById(docId);
        if (doc == null) return notFound("Document metadata not found.");
        if (!p.isOwner(doc.citizenId())) return forbidden("Cannot attach another citizen's document.");

        repo.attachDocumentToApplication(app.id(), doc.id(), purpose, p.userId());
        repo.recordEvent(app.serviceRequestId(), app.serviceOperationId(), app.id(),
                "DOCUMENT_ATTACHED", "CITIZEN", p.userId(),
                Map.of("documentRef", doc.documentReference(), "purpose", purpose.toUpperCase()));
        return ResponseEntity.ok(Map.of("success", true, "application", repo.findApplicationById(app.id())));
    }

    // ==================== DOCUMENT METADATA ====================

    @GetMapping("/api/documents")
    public ResponseEntity<?> listDocuments() {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        return ResponseEntity.ok(Map.of("success", true, "documents", repo.listDocumentsByCitizen(p.userId())));
    }

    @PostMapping("/api/documents/metadata")
    public ResponseEntity<?> saveDocumentMetadata(@RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        String docType = str(body.get("documentType"));
        String filename = firstNonBlank(body, "originalFilename", "filename");
        String contentType = str(body.get("contentType"));
        long fileSize = body.get("fileSize") instanceof Number n ? n.longValue() : 0L;
        if (docType.isBlank() || filename.isBlank() || contentType.isBlank() || fileSize < 0) {
            return badRequest("documentType, originalFilename, contentType, and non-negative fileSize are required.");
        }
        String storageKey = "vault/" + p.userId() + "/" + UUID.randomUUID();
        DocumentMetadataDto doc = repo.createDocumentMetadata(
                p.userId(), docType, filename, contentType, fileSize,
                str(body.get("storageProvider")), storageKey, str(body.get("checksum"))
        );
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "document", doc));
    }

    @GetMapping("/api/documents/{documentId}")
    public ResponseEntity<?> getDocument(@PathVariable String documentId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        DocumentMetadataDto doc = repo.findDocumentById(documentId);
        if (doc == null) return notFound("Document not found.");
        if (!canReadCitizen(p, doc.citizenId())) return forbidden("Not authorized to access this document.");
        return ResponseEntity.ok(Map.of("success", true, "document", doc));
    }

    // ==================== CONSENT RECORDS ====================

    @GetMapping("/api/requests/{requestId}/consents")
    public ResponseEntity<?> listConsents(@PathVariable String requestId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ServiceRequestDto req = repo.findRequestById(requestId, false);
        if (req == null) return notFound("Service request not found.");
        if (!canReadCitizen(p, req.citizenId())) return forbidden("Not authorized to view consent records.");
        return ResponseEntity.ok(Map.of("success", true, "consents", repo.listConsentsByRequest(req.id())));
    }

    @PostMapping("/api/requests/{requestId}/consents")
    public ResponseEntity<?> grantConsent(@PathVariable String requestId, @RequestBody(required = false) Map<String, Object> body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (body == null) return badRequest("Request body is required.");

        ServiceRequestDto req = repo.findRequestById(requestId, false);
        if (req == null) return notFound("Service request not found.");
        // Strictly owner-only: an ADMIN cannot fabricate or grant consent on behalf of a citizen!
        if (!p.isOwner(req.citizenId())) {
            db.writeAuditLog(p.userId(), "CONSENT_IMPERSONATION_BLOCKED", "CONSENT", requestId, "FORBIDDEN", Map.of());
            return forbidden("Only the owning citizen may grant consent.");
        }
        String consentType = str(body.get("consentType"));
        if (consentType.isBlank()) return badRequest("consentType is required.");

        ConsentRecordDto record = repo.recordConsent(
                p.userId(), req.id(), str(body.get("serviceOperationId")),
                consentType, str(body.get("consentVersion")), Map.of()
        );
        repo.recordEvent(req.id(), record.serviceOperationId(), null,
                "CONSENT_GRANTED", "CITIZEN", p.userId(),
                Map.of("consentId", record.id(), "consentType", record.consentType()));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "consent", record));
    }

    @PostMapping("/api/requests/{requestId}/consents/{consentId}/revoke")
    public ResponseEntity<?> revokeConsent(@PathVariable String requestId, @PathVariable String consentId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        ServiceRequestDto req = repo.findRequestById(requestId, false);
        if (req == null) return notFound("Service request not found.");
        if (!p.isOwner(req.citizenId())) return forbidden("Only the owning citizen may revoke consent.");
        boolean revoked = repo.revokeConsent(consentId, p.userId());
        if (!revoked) return notFound("Active consent record not found.");
        repo.recordEvent(req.id(), null, null, "CONSENT_REVOKED", "CITIZEN", p.userId(), Map.of("consentId", consentId));
        return ResponseEntity.ok(Map.of("success", true, "revoked", true));
    }

    // ==================== HELPERS ====================

    private AuthPrincipal requirePrincipal() {
        return CitizenJwtFilter.currentPrincipal();
    }

    private boolean canReadCitizen(AuthPrincipal p, String ownerId) {
        return p.isOwner(ownerId) || p.isAdmin() || p.isOperator();
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(AuthDtos.ApiErrorResponse.of("UNAUTHORIZED", "Authentication required."));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> forbidden(String msg) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(AuthDtos.ApiErrorResponse.of("FORBIDDEN", msg));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> badRequest(String msg) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(AuthDtos.ApiErrorResponse.of("INVALID_INPUT", msg));
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> notFound(String msg) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(AuthDtos.ApiErrorResponse.of("NOT_FOUND", msg));
    }

    private String str(Object o) {
        return o instanceof String s ? s.trim() : "";
    }

    private String firstNonBlank(Map<String, Object> map, String... keys) {
        for (String k : keys) {
            String v = str(map.get(k));
            if (!v.isBlank()) return v;
        }
        return "";
    }
}
