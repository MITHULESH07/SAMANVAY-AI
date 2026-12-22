package ai.samanvay.gov.data;

import ai.samanvay.common.model.CitizenProfile;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class MockDataStore {

    private final CitizenProfile citizen = CitizenProfile.defaultDemoCitizen();

    private final List<Map<String, Object>> schemes = List.of(
            Map.of("id", "ID-01", "name", "Aadhaar-PAN Linking", "dept", "UIDAI / Income Tax", "eligibility", "Valid Aadhaar & Active PAN", "benefit", "Seamless tax filing & KYC compliance", "match", true),
            Map.of("id", "ID-02", "name", "Digital Voter Roll Transfer (Form 8)", "dept", "Election Commission", "eligibility", "Registered citizen with updated address proof", "benefit", "Update constituency online without visiting office", "match", true),
            Map.of("id", "ID-03", "name", "Aadhaar Demographic Update", "dept", "UIDAI", "eligibility", "Active Aadhaar + proof of address/identity", "benefit", "Sync address, mobile, or email across services", "match", true),
            Map.of("id", "ID-04", "name", "Instant e-PAN (Form 49A)", "dept", "NSDL / Income Tax", "eligibility", "Indian citizen with active mobile-linked Aadhaar", "benefit", "Fast digital PAN allotment", "match", true)
    );

    private final Map<String, List<String>> documentsMap = Map.ofEntries(
            Map.entry("aadhaar_apply", List.of("Proof of Identity (Birth Certificate / Passport)", "Proof of Address (Utility Bill / Rent Agreement)", "Proof of Date of Birth", "Active Mobile Number")),
            Map.entry("aadhaar_update", List.of("Existing Aadhaar Number (masked)", "Proof of Updated Address (Utility Bill / Bank Statement)", "Registered Mobile Number for OTP")),
            Map.entry("pan_apply", List.of("Aadhaar Card (masked) for e-KYC", "Proof of Date of Birth", "Passport-size Photograph", "Active Mobile & Email")),
            Map.entry("pan_update", List.of("Existing PAN Number", "Aadhaar Card (masked)", "Supporting Proof for Corrected Field (Name / DOB / Address)")),
            Map.entry("voter_apply", List.of("Proof of Age (Birth Certificate / Aadhaar / PAN)", "Proof of Residence (Utility Bill / Rent Agreement)", "Passport-size Photograph")),
            Map.entry("voter_update", List.of("Existing EPIC (Voter ID) Number", "Proof of New Address / Constituency Residence", "Aadhaar Card (optional for verification)")),
            Map.entry("income_certificate", List.of("Aadhaar Card (masked)", "PAN Card", "Income Proof (Salary slip / ITR)")),
            Map.entry("address_update", List.of("Aadhaar Card / Voter ID", "New Address Proof (Rent agreement / Utility bill)"))
    );

    private final CopyOnWriteArrayList<Map<String, Object>> applications = new CopyOnWriteArrayList<>();

    private final List<Map<String, Object>> servicesRegistry = List.of(
            Map.of("name", "Aadhaar Service", "dept", "UIDAI (Simulated)", "connector", "Aadhaar MCP Server (:8091)", "api", "/api/aadhaar/*", "status", "SIMULATED", "simulated", true, "tools", List.of("aadhaar_lookup", "aadhaar_apply", "aadhaar_update", "aadhaar_status")),
            Map.of("name", "PAN Service", "dept", "Income Tax / NSDL (Simulated)", "connector", "PAN MCP Server (:8092)", "api", "/api/pan/*", "status", "SIMULATED", "simulated", true, "tools", List.of("pan_lookup", "pan_apply", "pan_update", "pan_status")),
            Map.of("name", "Voter ID Service", "dept", "Election Commission (Simulated)", "connector", "Voter ID MCP Server (:8093)", "api", "/api/voter/*", "status", "SIMULATED", "simulated", true, "tools", List.of("voter_lookup", "voter_apply", "voter_update", "voter_status")),
            Map.of("name", "Identity Verification", "dept", "Identity Services", "connector", "IdentityConnector", "api", "/api/gov/identity/verify", "status", "SIMULATED", "simulated", true, "tools", List.of("verify_identity")),
            Map.of("name", "Application Status", "dept", "Central Registry", "connector", "CentralRegistryConnector", "api", "/api/gov/application/:id", "status", "SIMULATED", "simulated", true, "tools", List.of("check_application_status"))
    );

    public MockDataStore() {
        long now = System.currentTimeMillis();
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "UID-UPD-1001",
                "service", "Aadhaar Demographic Update",
                "dept", "UIDAI (Simulated)",
                "status", "Under Review",
                "updated", "Today",
                "createdAt", Instant.ofEpochMilli(now - 3600_000L).toString(),
                "timeline", List.of("Plan Generated", "User Approved", "MCP aadhaar_update Called", "UIDAI Verification")
        )));
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "PAN-APP-2001",
                "service", "PAN Card Update (Form 49A)",
                "dept", "Income Tax / NSDL (Simulated)",
                "status", "Submitted",
                "updated", "Today",
                "createdAt", Instant.ofEpochMilli(now - 1800_000L).toString(),
                "timeline", List.of("Plan Generated", "User Approved", "MCP pan_apply Called")
        )));
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "EPIC-UPD-3001",
                "service", "Voter ID Constituency Update (Form 8)",
                "dept", "Election Commission (Simulated)",
                "status", "Submitted",
                "updated", "Yesterday",
                "createdAt", Instant.ofEpochMilli(now - 86_400_000L).toString(),
                "timeline", List.of("Plan Generated", "User Approved", "MCP voter_update Called")
        )));
    }

    public CitizenProfile getCitizen() { return citizen; }
    public List<Map<String, Object>> getSchemes() { return schemes; }
    public Map<String, List<String>> getDocumentsMap() { return documentsMap; }
    public List<Map<String, Object>> getApplications() { return applications; }
    public List<Map<String, Object>> getServicesRegistry() { return servicesRegistry; }

    public Map<String, Object> addApplication(Map<String, Object> app) {
        Map<String, Object> copy = new LinkedHashMap<>(app);
        copy.putIfAbsent("createdAt", Instant.now().toString());
        applications.add(0, copy);
        return copy;
    }

    public Map<String, Object> getApplicationById(String id) {
        return applications.stream()
                .filter(a -> Objects.equals(id, a.get("id")))
                .findFirst()
                .orElse(null);
    }

    public Map<String, Object> updateApplication(String id, Map<String, Object> patch) {
        Map<String, Object> existing = getApplicationById(id);
        if (existing == null) return null;
        existing.putAll(patch);
        return existing;
    }
}
