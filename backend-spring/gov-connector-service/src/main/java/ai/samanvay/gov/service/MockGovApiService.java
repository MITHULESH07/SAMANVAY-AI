package ai.samanvay.gov.service;

import ai.samanvay.common.model.CitizenProfile;
import ai.samanvay.common.util.IdGenerator;
import ai.samanvay.gov.data.MockDataStore;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.*;
import java.util.regex.Pattern;

@Service
public class MockGovApiService {
    private static final Pattern CIT_PATTERN = Pattern.compile("^CIT-[A-Za-z0-9-]+$");
    private final MockDataStore store;

    public MockGovApiService(MockDataStore store) {
        this.store = store;
    }

    public Map<String, Object> mockVerifyIdentity(Map<String, Object> input) {
        IdGenerator.simLatency(150, 350);
        String citizenId = input != null && input.get("citizenId") != null ? String.valueOf(input.get("citizenId")) : null;
        if (citizenId == null || citizenId.isBlank()) {
            return error("INVALID_INPUT", "citizenId required");
        }
        CitizenProfile defaultCitizen = store.getCitizen();
        if (citizenId.equals(defaultCitizen.getId())) {
            return Map.of(
                    "success", true,
                    "verified", true,
                    "citizen", defaultCitizen,
                    "message", "Identity verified (simulated)"
            );
        }
        Object cpObj = input.get("citizenProfile");
        if (cpObj instanceof Map<?, ?> cpMap && citizenId.equals(cpMap.get("id"))) {
            Map<String, Object> verifiedProfile = new LinkedHashMap<>();
            cpMap.forEach((k, v) -> verifiedProfile.put(String.valueOf(k), v));
            verifiedProfile.put("verified", true);
            return Map.of(
                    "success", true,
                    "verified", true,
                    "citizen", verifiedProfile,
                    "message", "Identity verified (simulated)"
            );
        }
        if (CIT_PATTERN.matcher(citizenId).matches()) {
            return Map.of(
                    "success", true,
                    "verified", true,
                    "citizen", Map.of("id", citizenId, "verified", true),
                    "message", "Identity verified (simulated)"
            );
        }
        return error("IDENTITY_NOT_FOUND", "Citizen not found (simulated)");
    }

    public Map<String, Object> mockGetRequiredDocuments(Map<String, Object> input) {
        IdGenerator.simLatency(120, 300);
        String service = input != null && input.get("service") != null ? String.valueOf(input.get("service")) : null;
        List<String> docs = service != null ? store.getDocumentsMap().get(service) : null;
        if (docs == null) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("success", true);
            res.put("service", service);
            res.put("documents", List.of("Identity Proof", "Address Proof"));
            res.put("note", "Generic checklist (simulated)");
            return res;
        }
        return Map.of("success", true, "service", service, "documents", docs);
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> mockUpdateAddress(Map<String, Object> input) {
        IdGenerator.simLatency(250, 500);
        String citizenId = input != null && input.get("citizenId") != null ? String.valueOf(input.get("citizenId")) : null;
        Map<String, Object> newAddress = input != null && input.get("newAddress") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : null;
        String city = newAddress != null && newAddress.get("city") != null ? String.valueOf(newAddress.get("city")) : null;

        if (citizenId == null || citizenId.isBlank() || city == null || city.isBlank()) {
            return error("INVALID_INPUT", "citizenId and newAddress.city required");
        }

        String applicationId = IdGenerator.genAppId("SAM-ADR");
        store.addApplication(Map.of(
                "id", applicationId,
                "service", "Address Update",
                "dept", "Address Services",
                "status", "Submitted",
                "updated", "Just now",
                "createdAt", Instant.now().toString(),
                "timeline", List.of("Request Created", "Documents Verified", "Application Submitted")
        ));
        return Map.of(
                "success", true,
                "service", "address_update",
                "applicationId", applicationId,
                "status", "SUBMITTED",
                "message", "Address update submitted for " + city + " (simulated)"
        );
    }

    public Map<String, Object> mockApplyIncomeCertificate(Map<String, Object> input) {
        IdGenerator.simLatency(280, 550);
        String citizenId = input != null && input.get("citizenId") != null ? String.valueOf(input.get("citizenId")) : null;
        if (citizenId == null || citizenId.isBlank()) {
            return error("INVALID_INPUT", "citizenId required");
        }
        List<String> required = store.getDocumentsMap().getOrDefault("income_certificate", List.of());
        List<?> provided = input.get("documents") instanceof List<?> list ? list : List.of();
        boolean partial = provided.size() < required.size();
        String applicationId = IdGenerator.genAppId("SAM-INC");
        store.addApplication(Map.of(
                "id", applicationId,
                "service", "Income Certificate",
                "dept", "Revenue Services",
                "status", "Submitted",
                "updated", "Just now",
                "createdAt", Instant.now().toString(),
                "timeline", List.of("Request Created", "Documents Verified", "Application Submitted")
        ));
        return Map.of(
                "success", true,
                "service", "income_certificate",
                "applicationId", applicationId,
                "status", "SUBMITTED",
                "partial", partial,
                "message", "Income certificate application submitted (simulated)"
        );
    }

    public Map<String, Object> mockGetSchemeEligibility(Map<String, Object> input) {
        IdGenerator.simLatency(200, 450);
        String citizenId = input != null && input.get("citizenId") != null ? String.valueOf(input.get("citizenId")) : null;
        if (citizenId == null || citizenId.isBlank()) {
            return error("INVALID_INPUT", "citizenId required");
        }
        List<Map<String, Object>> eligible = store.getSchemes().stream()
                .filter(s -> Boolean.TRUE.equals(s.get("match")))
                .toList();
        return Map.of("success", true, "eligible", eligible, "total", eligible.size());
    }

    public Map<String, Object> mockGetApplicationStatus(Map<String, Object> input) {
        IdGenerator.simLatency(120, 300);
        String applicationId = input != null && input.get("applicationId") != null ? String.valueOf(input.get("applicationId")) : null;
        if (applicationId == null || applicationId.isBlank()) {
            return error("INVALID_INPUT", "applicationId required");
        }
        Map<String, Object> app = store.getApplicationById(applicationId);
        if (app == null) {
            return error("NOT_FOUND", "Application " + applicationId + " not found (simulated)");
        }
        int hash = 0;
        for (char c : applicationId.toCharArray()) {
            hash = (hash * 31 + c) % 997;
        }
        double ageMin = 5.0;
        if (app.get("createdAt") instanceof String createdAtStr) {
            try {
                ageMin = (System.currentTimeMillis() - Instant.parse(createdAtStr).toEpochMilli()) / 60000.0;
            } catch (Exception ignored) {}
        }
        String status = String.valueOf(app.get("status"));
        if ("Submitted".equals(status)) {
            if (ageMin > 0.5 && hash % 3 == 0) status = "Under Review";
            if (ageMin > 2 && hash % 3 == 1) status = "Under Review";
        } else if ("Under Review".equals(status) && ageMin > 3 && hash % 4 == 0) {
            status = "Approved";
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("success", true);
        res.put("applicationId", applicationId);
        res.put("service", app.get("service"));
        res.put("status", status.toUpperCase().replace(" ", "_"));
        res.put("displayStatus", status);
        res.put("updated", app.get("updated"));
        res.put("timeline", app.get("timeline"));
        return res;
    }

    private Map<String, Object> error(String code, String message) {
        return Map.of("success", false, "error", Map.of("code", code, "message", message));
    }
}
