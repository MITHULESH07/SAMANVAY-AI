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
            Map.of("id", "SCH-01", "name", "PM Scholarship Scheme", "dept", "Education", "eligibility", "Income < 6L, Age 18-30", "benefit", "₹50,000/year", "match", true),
            Map.of("id", "SCH-02", "name", "Skill Development Scheme", "dept", "Skill India", "eligibility", "Age 18-35, Unemployed", "benefit", "Free training + stipend", "match", true),
            Map.of("id", "SCH-03", "name", "Housing Assistance Scheme", "dept", "Housing & Urban Affairs", "eligibility", "EWS, No pucca house", "benefit", "₹2.5L subsidy", "match", false),
            Map.of("id", "SCH-04", "name", "Employment Support Scheme", "dept", "Labour", "eligibility", "Registered job seeker", "benefit", "₹3,000/month", "match", true),
            Map.of("id", "SCH-05", "name", "Education Assistance Scheme", "dept", "Social Welfare", "eligibility", "SC/ST/OBC student", "benefit", "Tuition waiver", "match", false),
            Map.of("id", "SCH-06", "name", "Mudra Yojana", "dept", "Finance", "eligibility", "Small entrepreneur", "benefit", "Loan up to 10L", "match", false)
    );

    private final Map<String, List<String>> documentsMap = Map.of(
            "income_certificate", List.of("Identity Proof (Aadhaar - masked)", "Address Proof", "Income Proof (Salary slip / ITR)"),
            "address_update", List.of("Identity Proof", "New Address Proof (Rent agreement / Utility bill)"),
            "scholarship", List.of("Income Certificate", "Bonafide Certificate", "Bank Passbook")
    );

    private final CopyOnWriteArrayList<Map<String, Object>> applications = new CopyOnWriteArrayList<>();

    private final List<Map<String, Object>> servicesRegistry = List.of(
            Map.of("name", "Identity Verification", "dept", "Identity Services", "connector", "IdentityConnector", "api", "/api/gov/identity/verify", "status", "SIMULATED", "simulated", true, "tools", List.of("verify_identity")),
            Map.of("name", "Address Update", "dept", "Address Services", "connector", "AddressConnector", "api", "/api/gov/address/update", "status", "SIMULATED", "simulated", true, "tools", List.of("update_address", "get_required_documents")),
            Map.of("name", "Income Certificate", "dept", "Revenue Services", "connector", "RevenueConnector", "api", "/api/gov/income-certificate/apply", "status", "SIMULATED", "simulated", true, "tools", List.of("get_required_documents", "apply_income_certificate", "check_application_status")),
            Map.of("name", "Scheme Eligibility", "dept", "Welfare Services", "connector", "WelfareConnector", "api", "/api/gov/schemes/eligibility", "status", "SIMULATED", "simulated", true, "tools", List.of("get_scheme_eligibility")),
            Map.of("name", "Application Status", "dept", "Central Registry", "connector", "CentralRegistryConnector", "api", "/api/gov/application/:id", "status", "SIMULATED", "simulated", true, "tools", List.of("check_application_status"))
    );

    public MockDataStore() {
        long now = System.currentTimeMillis();
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "SAM-INC-20491",
                "service", "Income Certificate",
                "dept", "Revenue Services",
                "status", "Under Review",
                "updated", "Today",
                "createdAt", Instant.ofEpochMilli(now - 3600_000L).toString(),
                "timeline", List.of("Request Created", "Documents Verified", "Application Submitted", "Department Review")
        )));
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "SAM-ADR-10482",
                "service", "Address Update",
                "dept", "Identity Services",
                "status", "Submitted",
                "updated", "Today",
                "createdAt", Instant.ofEpochMilli(now - 1800_000L).toString(),
                "timeline", List.of("Request Created", "Documents Verified", "Application Submitted")
        )));
        applications.add(new LinkedHashMap<>(Map.of(
                "id", "SAM-SCH-30121",
                "service", "Skill Scheme",
                "dept", "Welfare Services",
                "status", "Eligible",
                "updated", "Yesterday",
                "createdAt", Instant.ofEpochMilli(now - 86_400_000L).toString(),
                "timeline", List.of("Eligibility Checked", "Eligible")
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
