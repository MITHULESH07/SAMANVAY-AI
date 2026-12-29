package ai.samanvay.orchestrator.domain;

import ai.samanvay.common.domain.VaultDtos.DocumentRequirementDto;
import ai.samanvay.common.domain.WorkflowBridgeDtos.ProposedServiceDto;
import org.springframework.stereotype.Component;

import java.util.*;

/**
 * Trusted deterministic backend service registry for Phase 7.3.
 * AI-generated plan outputs are treated as UNTRUSTED hints only — every service code,
 * operation type, required document list, eligibility summary, and warning is derived here.
 */
@Component
public class TrustedServiceCatalog {

    public static final Set<String> SUPPORTED_SERVICE_CODES = Set.of("AADHAAR", "PAN", "VOTER_ID");

    public static final Set<String> SUPPORTED_OPERATION_TYPES = Set.of(
            "NEW_APPLICATION",
            "ADDRESS_UPDATE",
            "DETAIL_CORRECTION",
            "MOBILE_EMAIL_UPDATE",
            "SERVICE_REQUEST"
    );

    public record ServiceDefinition(
            String serviceCode,
            String displayName,
            List<String> allowedOperations,
            Map<String, List<String>> requiredDocsByOp,
            String eligibilitySummary,
            List<String> warnings,
            String consentPurpose
    ) {}

    private static final Map<String, ServiceDefinition> REGISTRY = Map.of(
            "AADHAAR", new ServiceDefinition(
                    "AADHAAR",
                    "Aadhaar Card Service (UIDAI)",
                    List.of("NEW_APPLICATION", "ADDRESS_UPDATE", "DETAIL_CORRECTION", "MOBILE_EMAIL_UPDATE", "SERVICE_REQUEST"),
                    Map.of(
                            "ADDRESS_UPDATE", List.of("Proof of Address (Passport / Voter ID / Bank Statement / Utility Bill <= 3 months)"),
                            "NEW_APPLICATION", List.of("Proof of Identity", "Proof of Address", "Proof of Date of Birth"),
                            "DETAIL_CORRECTION", List.of("Proof of Identity", "Supporting Gazette/Certificate for name or DOB change"),
                            "MOBILE_EMAIL_UPDATE", List.of("Existing Aadhaar + OTP verification (no document upload required)"),
                            "SERVICE_REQUEST", List.of("Proof of Identity", "Proof of Address")
                    ),
                    "Eligible for internal draft preparation. Biometric updates require an in-person Aadhaar Seva Kendra visit.",
                    List.of(
                            "Created as DRAFT inside SAMANVAY AI — not submitted to UIDAI.",
                            "Actual external submission and verification are performed manually by an assigned operator."
                    ),
                    "I explicitly consent to create a draft Aadhaar service request in SAMANVAY AI using my profile details for manual operator verification."
            ),
            "PAN", new ServiceDefinition(
                    "PAN",
                    "PAN Card Service (Income Tax / NSDL)",
                    List.of("NEW_APPLICATION", "ADDRESS_UPDATE", "DETAIL_CORRECTION", "SERVICE_REQUEST"),
                    Map.of(
                            "ADDRESS_UPDATE", List.of("Proof of Identity (Aadhaar / Passport / Voter ID)", "Proof of Address (Utility Bill <= 3 months / Bank Statement)"),
                            "NEW_APPLICATION", List.of("Proof of Identity", "Proof of Address", "Proof of Date of Birth", "Passport-size Photograph"),
                            "DETAIL_CORRECTION", List.of("Existing PAN Copy / Reference", "Supporting Identity Proof for corrected field"),
                            "SERVICE_REQUEST", List.of("Proof of Identity", "Proof of Address")
                    ),
                    "Eligible for internal draft preparation subject to manual document review.",
                    List.of(
                            "Created as DRAFT inside SAMANVAY AI — not submitted to NSDL/UTIITSL.",
                            "Actual external submission and verification are performed manually by an assigned operator."
                    ),
                    "I explicitly consent to create a draft PAN service request in SAMANVAY AI using my profile details for manual operator verification."
            ),
            "VOTER_ID", new ServiceDefinition(
                    "VOTER_ID",
                    "Voter ID Service (EPIC / ECI)",
                    List.of("NEW_APPLICATION", "ADDRESS_UPDATE", "DETAIL_CORRECTION", "SERVICE_REQUEST"),
                    Map.of(
                            "ADDRESS_UPDATE", List.of("Proof of Residence (Aadhaar / Passport / Utility Bill / Rent Agreement)", "Existing EPIC Reference (Form 8)"),
                            "NEW_APPLICATION", List.of("Proof of Age (>= 18 years)", "Proof of Ordinary Residence", "Passport-size Photograph (Form 6)"),
                            "DETAIL_CORRECTION", List.of("Existing EPIC Reference", "Supporting Document for correction"),
                            "SERVICE_REQUEST", List.of("Proof of Residence", "Age / Identity Proof")
                    ),
                    "Eligible for internal draft preparation (applicant must be 18+ Indian citizen for new enrolment).",
                    List.of(
                            "Created as DRAFT inside SAMANVAY AI — not submitted to ECI/NVSP.",
                            "Actual external submission and verification are performed manually by an assigned operator."
                    ),
                    "I explicitly consent to create a draft Voter ID service request in SAMANVAY AI using my profile details for manual operator verification."
            )
    );

    public boolean isValidServiceCode(String code) {
        return code != null && REGISTRY.containsKey(code.trim().toUpperCase());
    }

    public ServiceDefinition getDefinition(String code) {
        if (code == null) return null;
        return REGISTRY.get(code.trim().toUpperCase());
    }

    public String normalizeOperationType(String serviceCode, String rawOp) {
        ServiceDefinition def = getDefinition(serviceCode);
        if (def == null) throw new IllegalArgumentException("Unsupported service code: " + serviceCode);
        String candidate = (rawOp == null || rawOp.isBlank()) ? "ADDRESS_UPDATE" : rawOp.trim().toUpperCase();
        if (!SUPPORTED_OPERATION_TYPES.contains(candidate) || !def.allowedOperations().contains(candidate)) {
            throw new IllegalArgumentException("Unsupported operation type '" + rawOp + "' for service " + def.serviceCode());
        }
        return candidate;
    }

    public ProposedServiceDto buildTrustedProposal(String serviceCode, String operationType, boolean aiProposed, List<String> missingFields) {
        ServiceDefinition def = getDefinition(serviceCode);
        if (def == null) throw new IllegalArgumentException("Unsupported service code: " + serviceCode);
        String normOp = normalizeOperationType(serviceCode, operationType);
        List<String> docs = def.requiredDocsByOp().getOrDefault(normOp, def.requiredDocsByOp().get("SERVICE_REQUEST"));
        return new ProposedServiceDto(
                def.serviceCode(),
                def.displayName(),
                normOp,
                aiProposed,
                true,
                true,
                def.eligibilitySummary(),
                docs,
                def.warnings(),
                missingFields != null ? missingFields : List.of(),
                def.consentPurpose()
        );
    }

    /**
     * Extracts UNTRUSTED candidate service hints from an AI workflow_states record,
     * then validates & rebuilds every proposal deterministically from the trusted registry.
     */
    @SuppressWarnings("unchecked")
    public List<ProposedServiceDto> extractTrustedProposals(Map<String, Object> workflowRecord, String queryText) {
        Map<String, String> detected = new LinkedHashMap<>();
        String qLower = queryText != null ? queryText.toLowerCase() : "";
        String defaultOp = inferOperationFromQuery(qLower);

        if (workflowRecord != null && workflowRecord.get("plan") instanceof Map<?, ?> plan) {
            if (plan.get("tasks") instanceof List<?> tasks) {
                for (Object obj : tasks) {
                    if (obj instanceof Map<?, ?> t) {
                        String tool = String.valueOf(t.get("tool") != null ? t.get("tool") : "").toLowerCase();
                        String desc = String.valueOf(t.get("description") != null ? t.get("description") : "").toLowerCase();
                        if (tool.contains("aadhaar") || desc.contains("aadhaar")) {
                            detected.putIfAbsent("AADHAAR", tool.contains("apply") ? "NEW_APPLICATION" : defaultOp);
                        }
                        if (tool.contains("pan") || desc.contains("pan card") || desc.contains(" pan")) {
                            detected.putIfAbsent("PAN", tool.contains("apply") ? "NEW_APPLICATION" : defaultOp);
                        }
                        if (tool.contains("voter") || desc.contains("voter") || desc.contains("epic")) {
                            detected.putIfAbsent("VOTER_ID", tool.contains("apply") ? "NEW_APPLICATION" : defaultOp);
                        }
                    }
                }
            }
        }

        // Fallback deterministic keyword extraction from citizen query if plan tasks were generic
        if (qLower.contains("aadhaar") || qLower.contains("aadhar")) detected.putIfAbsent("AADHAAR", defaultOp);
        if (qLower.contains("pan")) detected.putIfAbsent("PAN", defaultOp);
        if (qLower.contains("voter") || qLower.contains("epic")) detected.putIfAbsent("VOTER_ID", defaultOp);

        List<ProposedServiceDto> out = new ArrayList<>();
        for (Map.Entry<String, String> e : detected.entrySet()) {
            out.add(buildTrustedProposal(e.getKey(), e.getValue(), true, List.of()));
        }
        return out;
    }

    private String inferOperationFromQuery(String q) {
        if (q.contains("new ") || q.contains("apply")) return "NEW_APPLICATION";
        if (q.contains("mobile") || q.contains("email")) return "MOBILE_EMAIL_UPDATE";
        if (q.contains("name") || q.contains("dob") || q.contains("correct")) return "DETAIL_CORRECTION";
        return "ADDRESS_UPDATE";
    }

    /**
     * Authoritative backend document requirements for a service + operation type.
     * Used by Phase 7.2 Secure Document Vault so citizens and operators share a single source of truth.
     * Requirements marked as configurable reminders should be confirmed by an administrator for legal changes.
     */
    public List<DocumentRequirementDto> getDocumentRequirements(String serviceCode, String operationType, long maxFileSizeBytes) {
        String svc = serviceCode == null ? "" : serviceCode.trim().toUpperCase();
        String op = operationType == null ? "ADDRESS_UPDATE" : operationType.trim().toUpperCase();
        List<String> allowed = List.of("application/pdf", "image/jpeg", "image/png");
        String source = "BACKEND_SERVICE_CATALOG";

        return switch (svc) {
            case "AADHAAR" -> switch (op) {
                case "MOBILE_EMAIL_UPDATE" -> List.of();
                case "NEW_APPLICATION" -> List.of(
                        new DocumentRequirementDto("IDENTITY_PROOF", "Proof of Identity", "Valid identity proof (Passport / PAN / Voter ID).", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Address", "Passport / Voter ID / Bank Statement / Utility Bill (<= 3 months).", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("DATE_OF_BIRTH_PROOF", "Proof of Date of Birth", "Birth certificate / Passport / SSLC certificate.", true, allowed, maxFileSizeBytes, source)
                );
                case "DETAIL_CORRECTION" -> List.of(
                        new DocumentRequirementDto("IDENTITY_PROOF", "Proof of Identity", "Government photo ID matching the correction.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("SUPPORTING_DOCUMENT", "Supporting Correction Document", "Gazette notification / official certificate for name or DOB change.", true, allowed, maxFileSizeBytes, source)
                );
                default -> List.of(
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Address", "Passport / Voter ID / Bank Statement / Utility Bill (<= 3 months).", true, allowed, maxFileSizeBytes, source)
                );
            };
            case "PAN" -> switch (op) {
                case "NEW_APPLICATION" -> List.of(
                        new DocumentRequirementDto("IDENTITY_PROOF", "Proof of Identity", "Aadhaar / Passport / Voter ID.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Address", "Utility Bill (<= 3 months) / Bank Statement / Aadhaar.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("DATE_OF_BIRTH_PROOF", "Proof of Date of Birth", "Birth certificate / Passport / SSLC certificate.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("PAN_SUPPORTING_DOCUMENT", "Passport-size Photograph", "Clear recent photograph (JPEG/PNG).", true, allowed, maxFileSizeBytes, source)
                );
                case "DETAIL_CORRECTION" -> List.of(
                        new DocumentRequirementDto("PAN_SUPPORTING_DOCUMENT", "Existing PAN Copy / Reference", "Copy of current PAN card or acknowledgement.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("IDENTITY_PROOF", "Supporting Identity Proof", "Document verifying the corrected field.", true, allowed, maxFileSizeBytes, source)
                );
                default -> List.of(
                        new DocumentRequirementDto("IDENTITY_PROOF", "Proof of Identity", "Aadhaar / Passport / Voter ID.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Address", "Utility Bill (<= 3 months) / Bank Statement.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("PAN_SUPPORTING_DOCUMENT", "PAN Supporting Document", "Existing PAN copy or acknowledgement (optional for address update).", false, allowed, maxFileSizeBytes, source)
                );
            };
            case "VOTER_ID" -> switch (op) {
                case "NEW_APPLICATION" -> List.of(
                        new DocumentRequirementDto("DATE_OF_BIRTH_PROOF", "Proof of Age (18+)", "Birth certificate / Passport / Class 10 certificate.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Ordinary Residence", "Aadhaar / Passport / Utility Bill / Rent Agreement.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("SUPPORTING_DOCUMENT", "Passport-size Photograph (Form 6)", "Recent color photograph (JPEG/PNG).", true, allowed, maxFileSizeBytes, source)
                );
                case "DETAIL_CORRECTION" -> List.of(
                        new DocumentRequirementDto("IDENTITY_PROOF", "Existing EPIC Reference", "Copy of existing Voter ID / EPIC card.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("SUPPORTING_DOCUMENT", "Supporting Correction Document", "Official proof for requested correction.", true, allowed, maxFileSizeBytes, source)
                );
                default -> List.of(
                        new DocumentRequirementDto("ADDRESS_PROOF", "Proof of Residence", "Aadhaar / Passport / Utility Bill / Rent Agreement.", true, allowed, maxFileSizeBytes, source),
                        new DocumentRequirementDto("SUPPORTING_DOCUMENT", "Existing EPIC Reference (Form 8)", "Copy of current EPIC card (optional if reference known).", false, allowed, maxFileSizeBytes, source)
                );
            };
            default -> List.of(
                    new DocumentRequirementDto("SUPPORTING_DOCUMENT", "Supporting Document", "General supporting proof.", false, allowed, maxFileSizeBytes, source)
            );
        };
    }
}
