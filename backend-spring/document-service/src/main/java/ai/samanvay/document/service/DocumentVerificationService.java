package ai.samanvay.document.service;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.util.IdGenerator;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class DocumentVerificationService {

    private static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;
    private static final Set<String> ALLOWED_MIMES = Set.of(
            "application/pdf", "image/png", "image/jpeg", "image/jpg", "text/plain"
    );
    private static final Set<String> ALLOWED_EXTS = Set.of("pdf", "png", "jpg", "jpeg", "txt");

    private static final Map<String, String> CHECK_KEY_MAP = Map.ofEntries(
            Map.entry("file_validity", "fileValidity"),
            Map.entry("fileValidity", "fileValidity"),
            Map.entry("document_type", "documentType"),
            Map.entry("documentType", "documentType"),
            Map.entry("required_fields", "requiredFields"),
            Map.entry("requiredFields", "requiredFields"),
            Map.entry("field_formats", "fieldFormats"),
            Map.entry("fieldFormats", "fieldFormats"),
            Map.entry("citizen_id_match", "citizenIdMatch"),
            Map.entry("citizenIdMatch", "citizenIdMatch"),
            Map.entry("name_match", "nameMatch"),
            Map.entry("nameMatch", "nameMatch"),
            Map.entry("address_consistency", "addressConsistency"),
            Map.entry("addressConsistency", "addressConsistency"),
            Map.entry("validity_period", "validityPeriod"),
            Map.entry("validityPeriod", "validityPeriod")
    );

    private final RestClient orchestratorClient;

    public DocumentVerificationService(
            @Value("${samanvay.orchestrator-url:http://127.0.0.1:8081}") String orchestratorUrl,
            @Value("${samanvay.internal.token:${INTERNAL_SERVICE_TOKEN:}}") String internalToken) {
        RestClient.Builder builder = RestClient.builder().baseUrl(orchestratorUrl);
        if (internalToken != null && !internalToken.isBlank()) {
            builder.defaultHeader(ai.samanvay.common.security.SecurityConstants.INTERNAL_TOKEN_HEADER, internalToken.trim());
        }
        this.orchestratorClient = builder.build();
    }

    public Map<String, Object> verifyDocument(MultipartFile file, String documentTypeHint, String inputReqId, CitizenProfile citizenProfile) {
        String requestId = (inputReqId != null && !inputReqId.isBlank()) ? inputReqId : IdGenerator.genRequestId();
        String verificationId = IdGenerator.genVerificationId();
        long start = System.currentTimeMillis();

        String fileName = file != null && file.getOriginalFilename() != null ? file.getOriginalFilename() : "unknown";
        String mimeType = file != null && file.getContentType() != null ? file.getContentType() : "application/octet-stream";
        long size = file != null ? file.getSize() : 0;

        emitEvent(requestId, Map.of("type", "document_upload_started", "agent", "Document Agent", "fileName", fileName, "size", size, "timestamp", IdGenerator.nowIso()));
        emitEvent(requestId, Map.of("type", "document_upload_completed", "agent", "Document Agent", "fileName", fileName, "size", size, "timestamp", IdGenerator.nowIso()));
        emitEvent(requestId, Map.of("type", "document_processing_started", "agent", "Document Agent", "fileName", fileName, "timestamp", IdGenerator.nowIso()));

        ParseOutcome parsed = parseDocument(file);
        if (!parsed.success()) {
            Map<String, Object> canonical = buildCanonicalResult(
                    verificationId, requestId, fileName, mimeType, "UNKNOWN",
                    Map.of(), "INVALID", 0.0,
                    List.of(errorMsgCheck("file_validity", "FAIL")),
                    List.of(parsed.errorMessage()), List.of(), "error"
            );
            emitEvent(requestId, Map.of(
                    "type", "document_verification_failed",
                    "requestId", requestId,
                    "data", Map.of("verificationId", verificationId, "documentType", "UNKNOWN", "status", "INVALID", "processingConfidence", 0.0),
                    "error", parsed.errorMessage(),
                    "code", parsed.errorCode(),
                    "timestamp", IdGenerator.nowIso()
            ));
            return wrapTopLevel(false, canonical, start);
        }

        ClassificationOutcome classification = classifyDocument(parsed.text());
        String documentType = classification.documentType();
        if ("UNKNOWN".equals(documentType) && documentTypeHint != null && !documentTypeHint.isBlank()) {
            documentType = documentTypeHint;
        }

        Map<String, Object> fields = extractFields(parsed.text(), documentType);
        VerificationOutcome verification = runVerificationEngine(documentType, fields, citizenProfile, classification.confidence());

        Map<String, Object> canonical = buildCanonicalResult(
                verificationId, requestId, fileName, mimeType, documentType,
                fields, verification.status(), verification.confidence(),
                verification.checks(), verification.errors(), verification.warnings(),
                resolveParserName(fileName, mimeType)
        );

        String eventType = "INVALID".equals(verification.status()) ? "document_verification_failed" : "document_verification_completed";
        emitEvent(requestId, Map.of(
                "type", eventType,
                "requestId", requestId,
                "agent", "Document Agent",
                "data", Map.of(
                        "verificationId", verificationId,
                        "documentType", documentType,
                        "status", verification.status(),
                        "processingConfidence", verification.confidence()
                ),
                "timestamp", IdGenerator.nowIso()
        ));

        return wrapTopLevel(!"INVALID".equals(verification.status()), canonical, start);
    }

    private Map<String, Object> errorMsgCheck(String name, String status) {
        return Map.of("name", name, "status", status);
    }

    private void emitEvent(String requestId, Map<String, Object> event) {
        try {
            orchestratorClient.post()
                    .uri("/internal/events/{requestId}", requestId)
                    .body(event)
                    .retrieve()
                    .toBodilessEntity();
        } catch (Exception ignored) {
            // Non-blocking: SSE telemetry should never break verification response
        }
    }

    private record ParseOutcome(boolean success, String text, int pageCount, String errorCode, String errorMessage) {}

    private ParseOutcome parseDocument(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return new ParseOutcome(false, "", 0, "EMPTY_FILE", "Uploaded file is empty");
        }
        long size = file.getSize();
        if (size > MAX_FILE_SIZE_BYTES) {
            return new ParseOutcome(false, "", 0, "FILE_TOO_LARGE",
                    String.format("File size exceeds 10MB limit (size: %.2fMB)", size / (1024.0 * 1024.0)));
        }
        String mime = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "";
        String ext = original.contains(".") ? original.substring(original.lastIndexOf('.') + 1).toLowerCase() : "";

        if (!ALLOWED_MIMES.contains(mime) && !ALLOWED_EXTS.contains(ext)) {
            return new ParseOutcome(false, "", 0, "UNSUPPORTED_FILE_TYPE",
                    "File type '" + (!mime.isEmpty() ? mime : ext) + "' is not supported. Supported types: PDF, PNG, JPG, JPEG, TXT");
        }

        try {
            byte[] bytes = file.getBytes();
            if ("application/pdf".equals(mime) || "pdf".equals(ext)) {
                try (PDDocument doc = Loader.loadPDF(bytes)) {
                    PDFTextStripper stripper = new PDFTextStripper();
                    return new ParseOutcome(true, stripper.getText(doc), doc.getNumberOfPages(), null, null);
                } catch (Exception pdfErr) {
                    String utfText = new String(bytes, StandardCharsets.UTF_8);
                    if (utfText.contains("CERTIFICATE") || utfText.contains("Citizen ID")) {
                        return new ParseOutcome(true, utfText, 1, null, null);
                    }
                    return new ParseOutcome(false, "", 0, "DOCUMENT_PARSE_FAILED",
                            "Failed to parse PDF content. Document may be corrupt or encrypted.");
                }
            }
            if (mime.startsWith("image/") || Set.of("png", "jpg", "jpeg").contains(ext)) {
                String utfText = new String(bytes, StandardCharsets.UTF_8);
                if (utfText.contains("CERTIFICATE") || utfText.contains("Citizen ID")) {
                    return new ParseOutcome(true, utfText, 1, null, null);
                }
                return new ParseOutcome(false, "", 0, "PARSER_UNAVAILABLE",
                        "OCR processing engine is currently in simulated mode for raw binary image files. Please provide PDF or text document fixture.");
            }
            return new ParseOutcome(true, new String(bytes, StandardCharsets.UTF_8), 1, null, null);
        } catch (Exception e) {
            return new ParseOutcome(false, "", 0, "DOCUMENT_PARSE_FAILED", "Failed to read uploaded file: " + e.getMessage());
        }
    }

    private record ClassificationOutcome(String documentType, double confidence, String reason) {}

    private ClassificationOutcome classifyDocument(String text) {
        String norm = text != null ? text.toUpperCase() : "";
        if (norm.contains("INCOME CERTIFICATE") || norm.contains("ANNUAL INCOME") || norm.contains("INC-2026")) {
            return new ClassificationOutcome("INCOME_CERTIFICATE", 0.98, "Matched INCOME CERTIFICATE header and revenue identifiers");
        }
        if (norm.contains("ELECTRICITY") || norm.contains("UTILITY BILL") || norm.contains("CONSUMER NUMBER")
                || norm.contains("EB-2026") || norm.contains("RENT AGREEMENT") || norm.contains("ADDRESS PROOF")) {
            return new ClassificationOutcome("ADDRESS_PROOF", 0.96, "Matched utility bill / address proof structure and consumer identifiers");
        }
        if (norm.contains("COMMUNITY AND CASTE") || norm.contains("COMMUNITY CERTIFICATE") || norm.contains("COMM-2026") || norm.contains("SUB-CASTE")) {
            return new ClassificationOutcome("COMMUNITY_CERTIFICATE", 0.97, "Matched COMMUNITY CERTIFICATE header and category identifiers");
        }
        if (norm.contains("IDENTITY CARD") || norm.contains("IDENTITY NUMBER") || norm.contains("CITIZEN IDENTITY")
                || norm.contains("AADHAAR") || norm.contains("PERMANENT ACCOUNT NUMBER") || norm.contains("PAN NUMBER")
                || norm.contains("VOTER ID") || norm.contains("EPIC NUMBER") || norm.contains("ELECTOR")) {
            return new ClassificationOutcome("IDENTITY_DOCUMENT", 0.95, "Matched synthetic identity card structure");
        }
        if (norm.contains("DOMICILE") || norm.contains("RESIDENCE CERTIFICATE") || norm.contains("RES-2026") || norm.contains("YEARS OF RESIDENCE")) {
            return new ClassificationOutcome("RESIDENCE_CERTIFICATE", 0.97, "Matched DOMICILE & RESIDENCE CERTIFICATE structure");
        }
        return new ClassificationOutcome("UNKNOWN", 0.2, "Unrecognized document format or missing government headers");
    }

    private String extractPattern(String text, String regex) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    private Map<String, Object> extractFields(String text, String documentType) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (text == null) return fields;

        putIfNonNull(fields, "citizenId", extractPattern(text, "Citizen ID\\s*:\\s*([A-Za-z0-9-]+)"));
        putIfNonNull(fields, "address", extractPattern(text, "(?:Address|Premises Address)\\s*:\\s*([^\\n\\r]+)"));
        putIfNonNull(fields, "issueDate", extractPattern(text, "(?:Issue Date|Bill Date)\\s*:\\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})"));
        putIfNonNull(fields, "validUntil", extractPattern(text, "Valid Until\\s*:\\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})"));

        switch (documentType) {
            case "INCOME_CERTIFICATE" -> {
                putIfNonNull(fields, "certificateNumber", extractPattern(text, "Certificate Number\\s*:\\s*([A-Za-z0-9-]+)"));
                putIfNonNull(fields, "name", extractPattern(text, "Name\\s*:\\s*([^\\n\\r]+)"));
                String incStr = extractPattern(text, "Annual Income\\s*:\\s*[₹Rs.]*\\s*([0-9,]+)");
                if (incStr != null) {
                    try {
                        fields.put("annualIncome", Integer.parseInt(incStr.replace(",", "")));
                    } catch (NumberFormatException ignored) {}
                }
            }
            case "ADDRESS_PROOF" -> {
                putIfNonNull(fields, "consumerName", extractPattern(text, "(?:Consumer Name|Name)\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "billDate", extractPattern(text, "Bill Date\\s*:\\s*([0-9]{4}-[0-9]{2}-[0-9]{2}|[0-9]{2}-[0-9]{2}-[0-9]{4})"));
                putIfNonNull(fields, "consumerNumber", extractPattern(text, "Consumer Number\\s*:\\s*([A-Za-z0-9-]+)"));
            }
            case "COMMUNITY_CERTIFICATE" -> {
                putIfNonNull(fields, "certificateNumber", extractPattern(text, "Certificate Number\\s*:\\s*([A-Za-z0-9-]+)"));
                putIfNonNull(fields, "name", extractPattern(text, "(?:Applicant Name|Name)\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "category", extractPattern(text, "(?:Community / Category|Community|Category)\\s*:\\s*([^\\n\\r]+)"));
            }
            case "IDENTITY_DOCUMENT" -> {
                putIfNonNull(fields, "identityNumber", extractPattern(text, "(?:Identity Number|Aadhaar Number|PAN Number|EPIC Number)\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "name", extractPattern(text, "(?:Full Name|Name)\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "dob", extractPattern(text, "Date of Birth\\s*:\\s*([0-9]{4}-[0-9]{2}-[0-9]{2})"));
                putIfNonNull(fields, "gender", extractPattern(text, "Gender\\s*:\\s*([A-Za-z]+)"));
            }
            case "RESIDENCE_CERTIFICATE" -> {
                putIfNonNull(fields, "certificateNumber", extractPattern(text, "Certificate Number\\s*:\\s*([A-Za-z0-9-]+)"));
                putIfNonNull(fields, "name", extractPattern(text, "(?:Resident Name|Name)\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "state", extractPattern(text, "State\\s*:\\s*([^\\n\\r]+)"));
                putIfNonNull(fields, "city", extractPattern(text, "City\\s*:\\s*([^\\n\\r]+)"));
            }
            default -> {}
        }
        return fields;
    }

    private void putIfNonNull(Map<String, Object> map, String key, String val) {
        if (val != null) map.put(key, val);
    }

    private record VerificationOutcome(String status, double confidence, List<Map<String, Object>> checks, List<String> errors, List<String> warnings) {}

    private VerificationOutcome runVerificationEngine(String documentType, Map<String, Object> fields, CitizenProfile targetCitizen, double classificationConfidence) {
        List<Map<String, Object>> checks = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        if (documentType == null || "UNKNOWN".equals(documentType)) {
            checks.add(Map.of("name", "document_type", "status", "FAIL", "detail", "Unrecognized document format"));
            errors.add("Document type could not be identified as a supported government document.");
        } else {
            checks.add(Map.of("name", "document_type", "status", "PASS", "detail", "Identified as " + documentType));
        }

        List<String> schemaErrors = validateRequiredFields(documentType, fields);
        if (!schemaErrors.isEmpty()) {
            checks.add(Map.of("name", "required_fields", "status", "FAIL", "detail", "Missing or invalid required fields"));
            errors.addAll(schemaErrors);
        } else {
            checks.add(Map.of("name", "required_fields", "status", "PASS", "detail", "All required fields present and valid"));
        }

        String docCitizenId = fields.get("citizenId") instanceof String s ? s : null;
        if (docCitizenId == null || docCitizenId.isBlank()) {
            checks.add(Map.of("name", "citizen_id_match", "status", "FAIL", "detail", "Citizen ID missing in document"));
        } else if (!docCitizenId.equalsIgnoreCase(targetCitizen.getId())) {
            checks.add(Map.of("name", "citizen_id_match", "status", "FAIL", "detail", "Citizen ID mismatch: expected " + targetCitizen.getId() + ", found " + docCitizenId));
            errors.add("Citizen ID on document (" + docCitizenId + ") does not match your profile (" + targetCitizen.getId() + ").");
        } else {
            checks.add(Map.of("name", "citizen_id_match", "status", "PASS", "detail", "Matched citizen ID (" + docCitizenId + ")"));
        }

        String docName = fields.get("name") instanceof String s ? s : (fields.get("consumerName") instanceof String cs ? cs : null);
        if (docName == null || docName.isBlank()) {
            checks.add(Map.of("name", "name_match", "status", "FAIL", "detail", "Name missing in document"));
        } else {
            String normDoc = docName.toLowerCase().replaceAll("[^a-z]", "");
            String normProf = targetCitizen.getName().toLowerCase().replaceAll("[^a-z]", "");
            if (normDoc.contains(normProf) || normProf.contains(normDoc)) {
                checks.add(Map.of("name", "name_match", "status", "PASS", "detail", "Name matches profile (" + docName + ")"));
            } else {
                checks.add(Map.of("name", "name_match", "status", "FAIL", "detail", "Name mismatch: expected " + targetCitizen.getName() + ", found " + docName));
                errors.add("Name on document (" + docName + ") does not match your profile (" + targetCitizen.getName() + ").");
            }
        }

        Object addrObj = fields.getOrDefault("address", fields.get("city"));
        if (addrObj instanceof String addrStr && !addrStr.isBlank()) {
            String lower = addrStr.toLowerCase();
            String city = targetCitizen.getCity().toLowerCase();
            String state = targetCitizen.getState().toLowerCase();
            if (lower.contains(city) || lower.contains(state)) {
                checks.add(Map.of("name", "address_consistency", "status", "PASS", "detail", "Address consistent with profile location"));
            } else {
                checks.add(Map.of("name", "address_consistency", "status", "WARNING", "detail", "Address '" + addrStr + "' differs from registered city (" + targetCitizen.getCity() + ")"));
                warnings.add("Address on document differs from your currently registered city (" + targetCitizen.getCity() + ").");
            }
        } else {
            checks.add(Map.of("name", "address_consistency", "status", "SKIPPED", "detail", "No address specified on document"));
        }

        if (fields.get("validUntil") instanceof String validUntil && !validUntil.isBlank()) {
            try {
                LocalDate validDate = validUntil.indexOf('-') == 4
                        ? LocalDate.parse(validUntil)
                        : LocalDate.parse(validUntil, DateTimeFormatter.ofPattern("dd-MM-yyyy"));
                if (validDate.isBefore(LocalDate.now())) {
                    checks.add(Map.of("name", "validity_period", "status", "FAIL", "detail", "Document expired on " + validUntil));
                    errors.add("The submitted document expired on " + validUntil + ".");
                } else {
                    checks.add(Map.of("name", "validity_period", "status", "PASS", "detail", "Document is valid until " + validUntil));
                }
            } catch (Exception e) {
                checks.add(Map.of("name", "validity_period", "status", "WARNING", "detail", "Could not parse expiration date format"));
            }
        } else {
            checks.add(Map.of("name", "validity_period", "status", "SKIPPED", "detail", "No expiration date specified"));
        }

        boolean hasFail = checks.stream().anyMatch(c -> "FAIL".equals(c.get("status")));
        boolean hasWarn = checks.stream().anyMatch(c -> "WARNING".equals(c.get("status")));
        String status;
        double conf = classificationConfidence;
        if (hasFail) {
            status = "INVALID";
            conf = Math.max(0.4, conf - 0.2);
        } else if (hasWarn) {
            status = "REVIEW_REQUIRED";
            conf = Math.min(0.9, conf);
        } else {
            status = "VALID";
            conf = Math.min(0.98, Math.max(0.92, conf));
        }
        return new VerificationOutcome(status, Math.round(conf * 100.0) / 100.0, checks, errors, warnings);
    }

    private List<String> validateRequiredFields(String docType, Map<String, Object> fields) {
        List<String> errs = new ArrayList<>();
        switch (docType) {
            case "INCOME_CERTIFICATE" -> {
                requireStr(fields, "certificateNumber", 3, "Certificate Number is required", errs);
                requireStr(fields, "name", 2, "Citizen Name is required", errs);
                requireStr(fields, "citizenId", 3, "Citizen ID is required", errs);
                requireStr(fields, "address", 3, "Address is required", errs);
                if (!(fields.get("annualIncome") instanceof Number n) || n.doubleValue() <= 0) {
                    errs.add("annualIncome: Annual income must be a positive number");
                }
                requireStr(fields, "issueDate", 8, "Issue date is required", errs);
                requireStr(fields, "validUntil", 8, "Validity expiration date is required", errs);
            }
            case "ADDRESS_PROOF" -> {
                requireStr(fields, "consumerName", 2, "Consumer Name is required", errs);
                requireStr(fields, "citizenId", 3, "Citizen ID is required", errs);
                requireStr(fields, "address", 3, "Address is required", errs);
                requireStr(fields, "billDate", 8, "Bill date is required", errs);
                requireStr(fields, "validUntil", 8, "Validity expiration date is required", errs);
            }
            case "COMMUNITY_CERTIFICATE" -> {
                requireStr(fields, "certificateNumber", 3, "Certificate Number is required", errs);
                requireStr(fields, "name", 2, "Applicant Name is required", errs);
                requireStr(fields, "citizenId", 3, "Citizen ID is required", errs);
                requireStr(fields, "address", 3, "Address is required", errs);
                requireStr(fields, "category", 2, "Community/Category is required", errs);
                requireStr(fields, "issueDate", 8, "Issue date is required", errs);
                requireStr(fields, "validUntil", 8, "Validity date is required", errs);
            }
            case "IDENTITY_DOCUMENT" -> {
                requireStr(fields, "identityNumber", 3, "Identity Number is required", errs);
                requireStr(fields, "name", 2, "Full Name is required", errs);
                requireStr(fields, "citizenId", 3, "Citizen ID is required", errs);
                requireStr(fields, "address", 3, "Address is required", errs);
            }
            case "RESIDENCE_CERTIFICATE" -> {
                requireStr(fields, "certificateNumber", 3, "Certificate Number is required", errs);
                requireStr(fields, "name", 2, "Resident Name is required", errs);
                requireStr(fields, "citizenId", 3, "Citizen ID is required", errs);
                requireStr(fields, "city", 2, "City is required", errs);
                requireStr(fields, "state", 2, "State is required", errs);
                requireStr(fields, "issueDate", 8, "Issue date is required", errs);
                requireStr(fields, "validUntil", 8, "Validity date is required", errs);
            }
            default -> errs.add("No validation schema found for document type: " + docType);
        }
        return errs;
    }

    private void requireStr(Map<String, Object> fields, String key, int minLen, String msg, List<String> errs) {
        Object v = fields.get(key);
        if (!(v instanceof String s) || s.length() < minLen) {
            errs.add(key + ": " + msg);
        }
    }

    private String resolveParserName(String fileName, String mimeType) {
        String ext = fileName.contains(".") ? fileName.substring(fileName.lastIndexOf('.') + 1).toLowerCase() : "";
        if ("application/pdf".equalsIgnoreCase(mimeType) || "pdf".equals(ext)) return "pdfbox";
        if (mimeType.startsWith("image/") || Set.of("png", "jpg", "jpeg").contains(ext)) return "simulated-ocr";
        return "txt-reader";
    }

    private Map<String, Object> buildCanonicalResult(
            String verificationId, String requestId, String fileName, String mimeType,
            String documentType, Map<String, Object> fields, String status, double confidence,
            List<Map<String, Object>> checks, List<String> errors, List<String> warnings, String parser) {

        Map<String, String> normalizedChecks = new LinkedHashMap<>();
        normalizedChecks.put("fileValidity", "PASS");
        normalizedChecks.put("documentType", "PASS");
        normalizedChecks.put("requiredFields", "PASS");
        normalizedChecks.put("fieldFormats", "PASS");
        normalizedChecks.put("citizenIdMatch", "PASS");
        normalizedChecks.put("nameMatch", "PASS");
        normalizedChecks.put("addressConsistency", "PASS");
        normalizedChecks.put("validityPeriod", "PASS");

        for (Map<String, Object> chk : checks) {
            String key = CHECK_KEY_MAP.getOrDefault(String.valueOf(chk.get("name")), String.valueOf(chk.get("name")));
            if (normalizedChecks.containsKey(key)) {
                normalizedChecks.put(key, String.valueOf(chk.get("status")));
            }
        }
        if ("FAIL".equals(normalizedChecks.get("requiredFields")) && "PASS".equals(normalizedChecks.get("fieldFormats"))) {
            normalizedChecks.put("fieldFormats", "FAIL");
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("verificationId", verificationId);
        res.put("requestId", requestId);
        res.put("document", Map.of("fileName", fileName, "mimeType", mimeType, "documentType", documentType));
        res.put("status", status);
        res.put("simulated", true);
        res.put("processingConfidence", Math.min(1.0, Math.max(0.0, Math.round(confidence * 100.0) / 100.0)));
        res.put("checks", normalizedChecks);
        res.put("fields", fields);
        res.put("errors", errors);
        res.put("warnings", warnings);
        res.put("metadata", Map.of("parser", parser, "classifier", "rule-based", "verificationEngine", "rule-based", "verifiedAt", IdGenerator.nowIso()));
        return res;
    }

    private Map<String, Object> wrapTopLevel(boolean success, Map<String, Object> canonical, long start) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", success);
        out.put("verificationResult", canonical);
        out.put("requestId", canonical.get("requestId"));
        out.put("verificationId", canonical.get("verificationId"));
        out.put("status", canonical.get("status"));
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = (Map<String, Object>) canonical.get("document");
        out.put("documentType", doc.get("documentType"));
        out.put("simulated", true);
        out.put("confidence", canonical.get("processingConfidence"));
        out.put("processingConfidence", canonical.get("processingConfidence"));
        out.put("fields", canonical.get("fields"));
        out.put("checks", canonical.get("checks"));
        out.put("errors", canonical.get("errors"));
        out.put("warnings", canonical.get("warnings"));
        out.put("metadata", canonical.get("metadata"));
        out.put("durationMs", System.currentTimeMillis() - start);
        return out;
    }
}
