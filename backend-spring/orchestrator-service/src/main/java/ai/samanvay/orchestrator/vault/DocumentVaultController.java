package ai.samanvay.orchestrator.vault;

import ai.samanvay.common.domain.VaultDtos.DocumentVerificationRequest;
import ai.samanvay.common.security.AuthDtos;
import ai.samanvay.common.security.AuthPrincipal;
import ai.samanvay.orchestrator.auth.CitizenJwtFilter;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

/**
 * REST Controller for Phase 7.2 — Secure Document Vault.
 * Enforces JWT-derived identity, citizen ownership, operator active assignment/permission checks,
 * safe streaming download headers, and strict error sanitization.
 */
@RestController
public class DocumentVaultController {

    private final DocumentVaultService vault;

    public DocumentVaultController(DocumentVaultService vault) {
        this.vault = vault;
    }

    // ==================== CITIZEN ENDPOINTS ====================

    @GetMapping("/api/applications/{applicationId}/documents/requirements")
    public ResponseEntity<?> getRequirements(@PathVariable String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        try {
            return ResponseEntity.ok(Map.of("success", true,
                    "requirements", vault.getRequirementsForApplication(applicationId, p)));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @GetMapping("/api/applications/{applicationId}/documents")
    public ResponseEntity<?> listCitizenDocuments(@PathVariable String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        try {
            return ResponseEntity.ok(Map.of("success", true,
                    "documents", vault.listCitizenDocuments(applicationId, p)));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @PostMapping(value = "/api/applications/{applicationId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadDocument(@PathVariable String applicationId,
                                            @RequestParam("file") MultipartFile file,
                                            @RequestParam(value = "requirementCode", required = false) String requirementCode,
                                            @RequestParam(value = "documentType", required = false) String documentType) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.roles().contains("CITIZEN")) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Citizen role required to upload application documents.");
        }
        try (var is = file.getInputStream()) {
            var doc = vault.uploadDocumentStream(applicationId, p, requirementCode, file.getOriginalFilename(), is);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "document", doc));
        } catch (IOException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Unable to read uploaded file.");
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @GetMapping("/api/documents/{documentId}/content")
    public ResponseEntity<?> downloadCitizenDocument(@PathVariable String documentId,
                                                     @RequestParam(defaultValue = "false") boolean download) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        try {
            return buildStreamResponse(vault.streamForCitizen(documentId, p), download);
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @PostMapping(value = "/api/documents/{documentId}/replace", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> replaceDocument(@PathVariable String documentId,
                                             @RequestParam("file") MultipartFile file,
                                             @RequestParam(value = "applicationId", required = false) String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.roles().contains("CITIZEN")) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Citizen role required to replace documents.");
        }
        try (var is = file.getInputStream()) {
            var doc = vault.replaceDocumentStream(documentId, applicationId, p, file.getOriginalFilename(), is);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("success", true, "document", doc));
        } catch (IOException e) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", "Unable to read replacement file.");
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @DeleteMapping("/api/documents/{documentId}")
    public ResponseEntity<?> deleteDocument(@PathVariable String documentId,
                                            @RequestParam(value = "applicationId", required = false) String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        try {
            return ResponseEntity.ok(vault.deleteDocument(documentId, applicationId, p));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    // ==================== OPERATOR ENDPOINTS ====================

    @GetMapping("/api/operator/applications/{applicationId}/documents")
    public ResponseEntity<?> listOperatorDocuments(@PathVariable String applicationId) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator or admin role required.");
        }
        try {
            return ResponseEntity.ok(Map.of("success", true,
                    "documents", vault.listOperatorDocuments(applicationId, p)));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @GetMapping("/api/operator/documents/{documentId}/content")
    public ResponseEntity<?> downloadOperatorDocument(@PathVariable String documentId,
                                                      @RequestParam(value = "applicationId", required = false) String applicationId,
                                                      @RequestParam(defaultValue = "false") boolean download) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator or admin role required.");
        }
        try {
            return buildStreamResponse(vault.streamForOperator(documentId, applicationId, p), download);
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @PostMapping("/api/operator/documents/{documentId}/verify")
    public ResponseEntity<?> verifyDocument(@PathVariable String documentId,
                                            @RequestBody(required = false) DocumentVerificationRequest body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator or admin role required.");
        }
        try {
            var doc = vault.verifyDocument(documentId, body, p);
            return ResponseEntity.ok(Map.of("success", true, "document", doc));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    @PostMapping("/api/operator/documents/{documentId}/reject")
    public ResponseEntity<?> rejectDocument(@PathVariable String documentId,
                                            @RequestBody(required = false) DocumentVerificationRequest body) {
        AuthPrincipal p = requirePrincipal();
        if (p == null) return unauthorized();
        if (!p.isOperator() && !p.isAdmin()) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "Operator or admin role required.");
        }
        try {
            var doc = vault.rejectDocument(documentId, body, p);
            return ResponseEntity.ok(Map.of("success", true, "document", doc));
        } catch (RuntimeException e) {
            return mapError(e);
        }
    }

    // ==================== HELPERS ====================

    private ResponseEntity<InputStreamResource> buildStreamResponse(DocumentVaultService.StreamableDocument doc, boolean download) {
        String safeName = FileContentValidator.sanitizeFilename(doc.originalFilename());
        ContentDisposition disp = (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                .filename(safeName)
                .build();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(doc.contentType()))
                .contentLength(doc.fileSize())
                .header(HttpHeaders.CONTENT_DISPOSITION, disp.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store, max-age=0")
                .header("Pragma", "no-cache")
                .header("X-Document-Checksum-Sha256", doc.checksumSha256() != null ? doc.checksumSha256() : "")
                .body(new InputStreamResource(doc.stream()));
    }

    private AuthPrincipal requirePrincipal() {
        return CitizenJwtFilter.currentPrincipal();
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication required.");
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> mapError(RuntimeException e) {
        if (e instanceof DocumentVaultService.NotFoundException) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND", e.getMessage());
        }
        if (e instanceof DocumentVaultService.ForbiddenException) {
            return error(HttpStatus.FORBIDDEN, "FORBIDDEN", e.getMessage());
        }
        if (e instanceof DocumentVaultService.BadRequestException) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_INPUT", e.getMessage());
        }
        if (e instanceof DocumentVaultService.ConflictException ce) {
            return error(HttpStatus.CONFLICT, ce.code, ce.getMessage());
        }
        if (e instanceof DocumentVaultService.UnprocessableException ue) {
            return error(HttpStatus.UNPROCESSABLE_ENTITY, ue.code, ue.getMessage());
        }
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "Document operation failed.");
    }

    private ResponseEntity<AuthDtos.ApiErrorResponse> error(HttpStatus status, String code, String msg) {
        return ResponseEntity.status(status).body(AuthDtos.ApiErrorResponse.of(code, msg));
    }
}
