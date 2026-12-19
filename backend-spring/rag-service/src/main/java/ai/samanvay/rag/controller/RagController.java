package ai.samanvay.rag.controller;

import ai.samanvay.rag.service.PdfStorageAndIngestService;
import ai.samanvay.rag.service.RagSearchService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
public class RagController {

    private final RagSearchService ragService;
    private final PdfStorageAndIngestService pdfIngestService;

    public RagController(RagSearchService ragService, PdfStorageAndIngestService pdfIngestService) {
        this.ragService = ragService;
        this.pdfIngestService = pdfIngestService;
    }

    @GetMapping("/actuator/health")
    public Map<String, Object> health() {
        return Map.of("status", "UP", "service", "rag-service");
    }

    @PostMapping("/api/rag/search")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> search(@RequestBody(required = false) Map<String, Object> body) {
        Object qObj = body != null ? body.get("query") : null;
        if (!(qObj instanceof String query) || query.isBlank()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("success", false, "error", "query required"));
        }
        Map<String, Object> options = body.get("options") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        Map<String, Object> result = ragService.searchKnowledge(query, options);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.putAll(result);
        return ResponseEntity.ok(out);
    }

    @PostMapping(value = "/api/rag/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadPdf(
            @RequestPart(value = "file", required = false) MultipartFile file,
            @RequestPart(value = "document", required = false) MultipartFile document,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "domain", required = false) String domain,
            @RequestParam(value = "department", required = false) String department) {
        MultipartFile target = file != null ? file : document;
        if (target == null || target.isEmpty()) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("success", false, "error", "Please attach a PDF file using form field 'file'."));
        }
        try {
            Map<String, Object> stored = pdfIngestService.ingestPdf(target, title, domain, department);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("success", true);
            out.put("document", stored);
            return ResponseEntity.status(HttpStatus.CREATED).body(out);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                    .body(Map.of("success", false, "error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("success", false, "error", e.getMessage() != null ? e.getMessage() : "PDF ingestion failed"));
        }
    }

    @GetMapping("/api/rag/documents")
    public Map<String, Object> listDocuments() {
        List<Map<String, Object>> docs = pdfIngestService.listStoredDocuments();
        return Map.of("success", true, "count", docs.size(), "documents", docs);
    }

    @GetMapping("/api/rag/documents/{id}/file")
    public ResponseEntity<?> downloadPdf(@PathVariable("id") String id) {
        Optional<Path> pdfPath = pdfIngestService.getStoredPdfPath(id);
        Optional<PdfStorageAndIngestService.StoredPdfManifest> manifest = pdfIngestService.getManifest(id);
        if (pdfPath.isEmpty() || manifest.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Document not found"));
        }
        Resource resource = new FileSystemResource(pdfPath.get());
        String filename = manifest.get().originalFilename().replaceAll("[\\r\\n\"]", "_");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                .body(resource);
    }

    @DeleteMapping("/api/rag/documents/{id}")
    public ResponseEntity<?> deleteDocument(@PathVariable("id") String id) {
        boolean removed = pdfIngestService.deleteDocument(id);
        if (!removed) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("success", false, "error", "Document not found"));
        }
        return ResponseEntity.ok(Map.of("success", true, "deletedId", id));
    }

    @GetMapping("/internal/rag/telemetry")
    public Map<String, Object> telemetry() {
        return ragService.getTelemetry();
    }

    @GetMapping("/internal/rag/health")
    public Map<String, Object> ragHealth() {
        return ragService.checkHealth();
    }
}
