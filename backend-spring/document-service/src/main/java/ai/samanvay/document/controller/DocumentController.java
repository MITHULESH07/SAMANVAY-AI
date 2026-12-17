package ai.samanvay.document.controller;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.document.data.SyntheticFixtures;
import ai.samanvay.document.service.DocumentVerificationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.Map;

@RestController
public class DocumentController {

    private final DocumentVerificationService verificationService;

    public DocumentController(DocumentVerificationService verificationService) {
        this.verificationService = verificationService;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "document-service");
    }

    @PostMapping(value = "/api/documents/verify", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> verifyDocument(
            @RequestPart(value = "document", required = false) MultipartFile file,
            @RequestParam(value = "requestId", required = false) String requestId,
            @RequestParam(value = "documentType", required = false) String documentType) {
        if (file == null) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                    "success", false,
                    "error", Map.of("code", "EMPTY_FILE", "message", "No document file uploaded. Please provide a valid file.")
            ));
        }
        try {
            Map<String, Object> result = verificationService.verifyDocument(
                    file, documentType, requestId, CitizenProfile.defaultDemoCitizen());
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of(
                    "success", false,
                    "error", Map.of("code", "DOCUMENT_VERIFICATION_FAILED", "message", e.getMessage() != null ? e.getMessage() : "Document verification failed")
            ));
        }
    }

    @GetMapping("/api/documents/templates")
    public Map<String, Object> getTemplates() {
        return Map.of("templates", SyntheticFixtures.SYNTHETIC_TEMPLATES);
    }
}
