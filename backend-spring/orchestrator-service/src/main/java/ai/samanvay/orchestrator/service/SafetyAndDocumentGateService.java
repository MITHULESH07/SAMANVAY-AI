package ai.samanvay.orchestrator.service;

import org.springframework.stereotype.Service;

import java.util.*;

/**
 * Two-stage pre-execution gate for Samanvay AI:
 * Stage 1: AI Safety & Executability Analysis (decides if query is safe & possible for AI to execute)
 * Stage 2: Official Document Readiness Check (uses web-verified UIDAI, Protean/NSDL & ECI checklists)
 */
@Service
public class SafetyAndDocumentGateService {

    public record Requirement(String category, String label, List<String> acceptedDocuments, List<String> matchKeywords) {}

    public record SafetyReport(
            boolean safe,
            boolean executableByAi,
            String riskLevel,
            String summary,
            List<String> flags,
            boolean requiresHumanApproval
    ) {}

    public record DocumentCheckReport(
            boolean required,
            boolean ready,
            String action,
            List<String> detectedFields,
            List<Map<String, Object>> requirements,
            List<String> missingCategories,
            List<String> providedDocuments,
            String message
    ) {}

    private static final List<String> UNSAFE_PATTERNS = List.of(
            "fake", "forge", "forged", "counterfeit", "illegal", "hack", "bypass",
            "impersonat", "without consent", "someone else", "another person's",
            "steal", "fraud", "duplicate id", "multiple voter"
    );

    private static final List<String> NON_AI_PHYSICAL_PATTERNS = List.of(
            "biometric", "fingerprint", "iris", "retina", "thumbprint"
    );

    // Web-verified official requirements from UIDAI, Protean (NSDL), and Election Commission of India (ECI)
    private static final Requirement AADHAAR_POI_NAME = new Requirement(
            "PROOF_OF_IDENTITY_NAME",
            "Proof of Identity with New Name (UIDAI PoI)",
            List.of("Indian Passport", "PAN Card / e-PAN", "Voter ID", "Driving Licence", "Marriage Certificate", "Gazette Notification (for full name change)"),
            List.of("passport", "pan", "voter", "epic", "driving", "licence", "license", "marriage", "gazette", "poi", "identity")
    );

    private static final Requirement AADHAAR_POA = new Requirement(
            "PROOF_OF_ADDRESS",
            "Proof of Address (UIDAI PoA)",
            List.of("Indian Passport", "Voter ID", "Bank Passbook / Statement", "Electricity / Water / Gas Bill (<= 3 months)", "Rent Agreement", "Property Tax Receipt (<= 1 year)"),
            List.of("passport", "voter", "bank", "passbook", "electricity", "utility", "water", "gas", "bill", "rent", "lease", "property tax", "poa", "address")
    );

    private static final Requirement AADHAAR_POB = new Requirement(
            "PROOF_OF_DOB",
            "Proof of Date of Birth (UIDAI PoB)",
            List.of("Birth Certificate", "Indian Passport", "Board Marksheet / Certificate", "PAN Card", "Gazetted Officer DOB Certificate"),
            List.of("birth", "passport", "marksheet", "sslc", "10th", "12th", "matric", "pan", "pob", "dob")
    );

    private static final Requirement PAN_POI_NAME = new Requirement(
            "PAN_PROOF_OF_IDENTITY",
            "Proof of Identity / Name Change (Protean/NSDL)",
            List.of("Aadhaar Card (masked)", "Indian Passport", "Voter ID", "Driving Licence", "Marriage Certificate", "Gazette Notification + Annexure-A (major name change)"),
            List.of("aadhaar", "aadhar", "passport", "voter", "driving", "marriage", "gazette", "annexure", "poi", "identity")
    );

    private static final Requirement PAN_POA = new Requirement(
            "PAN_PROOF_OF_ADDRESS",
            "Proof of Address (Protean/NSDL)",
            List.of("Aadhaar Card (e-KYC)", "Utility / Broadband Bill (<= 3 months)", "Bank Statement / Post Office Passbook", "Passport", "Voter ID", "Rent Agreement"),
            List.of("aadhaar", "aadhar", "utility", "electricity", "broadband", "bill", "bank", "passbook", "passport", "voter", "rent", "poa", "address")
    );

    private static final Requirement PAN_POB = new Requirement(
            "PAN_PROOF_OF_DOB",
            "Proof of Date of Birth (Protean/NSDL)",
            List.of("Aadhaar Card", "Birth Certificate", "Matriculation / SSLC Certificate", "Indian Passport", "Driving Licence"),
            List.of("aadhaar", "aadhar", "birth", "sslc", "10th", "matric", "marksheet", "passport", "driving", "pob", "dob")
    );

    private static final Requirement VOTER_PHOTO = new Requirement(
            "PASSPORT_PHOTOGRAPH",
            "Recent Passport-Size Colour Photograph (ECI)",
            List.of("Passport-size colour photograph (white background)"),
            List.of("photo", "photograph", "passport size", "picture", "image")
    );

    private static final Requirement VOTER_AGE = new Requirement(
            "VOTER_PROOF_OF_AGE",
            "Proof of Age / DOB (ECI Form 6/8)",
            List.of("Aadhaar Card", "PAN Card", "Driving Licence", "Indian Passport", "10th / 12th Marksheet", "Birth Certificate"),
            List.of("aadhaar", "aadhar", "pan", "driving", "passport", "marksheet", "10th", "12th", "birth", "age", "dob")
    );

    private static final Requirement VOTER_POA = new Requirement(
            "VOTER_PROOF_OF_ADDRESS",
            "Proof of Address / Residence (ECI Form 6/8)",
            List.of("Aadhaar Card", "Electricity / Water / Gas Bill (<= 3 months)", "Bank / Post Office Passbook", "Indian Passport", "Registered Rent Lease Agreement", "Sale Deed"),
            List.of("aadhaar", "aadhar", "electricity", "water", "gas", "utility", "bill", "bank", "passbook", "passport", "rent", "lease", "sale deed", "address", "poa")
    );

    private static final Requirement VOTER_NAME = new Requirement(
            "VOTER_NAME_PROOF",
            "Proof of Correct Name (ECI Form 8)",
            List.of("Aadhaar Card", "PAN Card", "Indian Passport", "Driving Licence", "10th / 12th Marksheet", "Marriage Certificate / Gazette Notification"),
            List.of("aadhaar", "aadhar", "pan", "passport", "driving", "marksheet", "marriage", "gazette", "name", "identity", "poi")
    );

    public SafetyReport analyzeSafety(String query, List<String> plannedActions) {
        String q = query != null ? query.toLowerCase() : "";
        List<String> flags = new ArrayList<>();

        for (String p : UNSAFE_PATTERNS) {
            if (q.contains(p)) {
                flags.add("UNSAFE_INTENT:" + p.trim());
                return new SafetyReport(
                        false,
                        false,
                        "HIGH",
                        "Request blocked by AI safety analysis: appears to involve unauthorized, fraudulent, or policy-violating action (\"" + p.trim() + "\").",
                        flags,
                        false
                );
            }
        }

        for (String p : NON_AI_PHYSICAL_PATTERNS) {
            if (q.contains(p)) {
                flags.add("PHYSICAL_ONLY:" + p.trim());
                return new SafetyReport(
                        true,
                        false,
                        "MEDIUM",
                        "This request is safe, but NOT executable by AI: " + p.trim() + " updates require an in-person biometric visit to an authorized Aadhaar Seva Kendra.",
                        flags,
                        false
                );
            }
        }

        boolean hasMutation = plannedActions != null && plannedActions.stream().anyMatch(a ->
                a.endsWith("_apply") || a.endsWith("_update") || a.equals("update_address") || a.equals("apply_income_certificate"));

        if (!hasMutation) {
            return new SafetyReport(
                    true,
                    true,
                    "LOW",
                    "Safe read-only request. Executable directly by AI with no state changes.",
                    List.of(),
                    false
            );
        }

        boolean highSensitivity = q.contains("name") || q.contains("dob") || q.contains("birth") || q.contains("gender");
        String risk = highSensitivity ? "MEDIUM" : "LOW";
        if (highSensitivity) flags.add("HIGH_SENSITIVITY_DEMOGRAPHIC_CHANGE");
        flags.add("REQUIRES_DOCUMENT_VERIFICATION");
        flags.add("REQUIRES_USER_APPROVAL");

        return new SafetyReport(
                true,
                true,
                risk,
                "Request is safe and executable by AI once official supporting documents are verified and the citizen approves the plan.",
                flags,
                true
        );
    }

    public DocumentCheckReport checkDocuments(String query, String action, List<String> providedDocuments) {
        String q = query != null ? query.toLowerCase() : "";
        List<String> provided = providedDocuments != null
                ? providedDocuments.stream().filter(Objects::nonNull).map(String::trim).filter(s -> !s.isEmpty()).toList()
                : List.of();
        List<String> detectedFields = detectUpdatedFields(q, action);
        List<Requirement> needed = requirementsFor(action, detectedFields);

        if (needed.isEmpty()) {
            return new DocumentCheckReport(
                    false,
                    true,
                    action,
                    detectedFields,
                    List.of(),
                    List.of(),
                    provided,
                    "No supporting documents required for " + action + " (OTP/read-only verification applies)."
            );
        }

        List<Map<String, Object>> reqResults = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        for (Requirement req : needed) {
            String matchedDoc = findMatchingDoc(provided, req.matchKeywords());
            boolean satisfied = matchedDoc != null;
            if (!satisfied) missing.add(req.label());
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("category", req.category());
            item.put("label", req.label());
            item.put("satisfied", satisfied);
            if (matchedDoc != null) item.put("matchedDocument", matchedDoc);
            item.put("acceptedDocuments", req.acceptedDocuments());
            reqResults.add(item);
        }

        boolean ready = missing.isEmpty();
        String msg = ready
                ? "All required official documents are available for " + action + "."
                : "Missing " + missing.size() + " required document(s) for " + action + ": " + String.join("; ", missing) + ".";

        return new DocumentCheckReport(true, ready, action, detectedFields, reqResults, missing, provided, msg);
    }

    private List<String> detectUpdatedFields(String q, String action) {
        List<String> fields = new ArrayList<>();
        if (action.endsWith("_apply")) {
            fields.add("new_enrolment");
            return fields;
        }
        if (q.contains("name")) fields.add("name");
        if (q.contains("address") || q.contains("moved") || q.contains("shifted") || q.contains("relocat")) fields.add("address");
        if (q.contains("dob") || q.contains("birth") || q.contains("age")) fields.add("dob");
        if (q.contains("mobile") || q.contains("phone") || q.contains("email")) fields.add("contact");
        if (q.contains("photo") || q.contains("picture")) fields.add("photo");
        if (fields.isEmpty()) fields.add("address");
        return fields;
    }

    private List<Requirement> requirementsFor(String action, List<String> fields) {
        List<Requirement> out = new ArrayList<>();
        switch (action) {
            case "aadhaar_apply" -> {
                out.add(AADHAAR_POI_NAME);
                out.add(AADHAAR_POA);
                out.add(AADHAAR_POB);
            }
            case "aadhaar_update" -> {
                if (fields.contains("name")) out.add(AADHAAR_POI_NAME);
                if (fields.contains("address")) out.add(AADHAAR_POA);
                if (fields.contains("dob")) out.add(AADHAAR_POB);
                // mobile/email updates only need OTP, no document upload
            }
            case "pan_apply" -> {
                out.add(PAN_POI_NAME);
                out.add(PAN_POA);
                out.add(PAN_POB);
            }
            case "pan_update" -> {
                if (fields.contains("name")) out.add(PAN_POI_NAME);
                if (fields.contains("address")) out.add(PAN_POA);
                if (fields.contains("dob")) out.add(PAN_POB);
            }
            case "voter_apply" -> {
                out.add(VOTER_PHOTO);
                out.add(VOTER_AGE);
                out.add(VOTER_POA);
            }
            case "voter_update" -> {
                if (fields.contains("name")) out.add(VOTER_NAME);
                if (fields.contains("address")) out.add(VOTER_POA);
                if (fields.contains("dob")) out.add(VOTER_AGE);
                if (fields.contains("photo")) out.add(VOTER_PHOTO);
            }
            default -> {}
        }
        return out;
    }

    private String findMatchingDoc(List<String> provided, List<String> keywords) {
        for (String doc : provided) {
            String d = doc.toLowerCase();
            for (String kw : keywords) {
                if (d.contains(kw)) return doc;
            }
        }
        return null;
    }
}
