package ai.samanvay.document.data;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SyntheticFixtures {
    private SyntheticFixtures() {}

    public static final Map<String, String> SYNTHETIC_TEMPLATES = new LinkedHashMap<>();

    static {
        SYNTHETIC_TEMPLATES.put("INCOME_CERTIFICATE_VALID", """
                INCOME CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: INC-2026-10021
                Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Address: Chennai, Tamil Nadu
                Annual Income: ₹250000
                Issue Date: 2026-08-10
                Valid Until: 2027-08-10
                Issuing Authority: Revenue Department, Demo District""");

        SYNTHETIC_TEMPLATES.put("INCOME_CERTIFICATE_MISSING_FIELD", """
                INCOME CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: INC-2026-10021
                Citizen ID: CIT-2026-8841
                Address: Chennai, Tamil Nadu
                Issue Date: 2026-08-10
                Valid Until: 2027-08-10""");

        SYNTHETIC_TEMPLATES.put("INCOME_CERTIFICATE_CITIZEN_MISMATCH", """
                INCOME CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: INC-2026-99999
                Name: Rahul Kumar Verma
                Citizen ID: CIT-2026-0000
                Address: Delhi, New Delhi
                Annual Income: ₹450000
                Issue Date: 2026-08-10
                Valid Until: 2027-08-10""");

        SYNTHETIC_TEMPLATES.put("INCOME_CERTIFICATE_EXPIRED", """
                INCOME CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: INC-2026-10021
                Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Address: Chennai, Tamil Nadu
                Annual Income: ₹250000
                Issue Date: 2024-01-10
                Valid Until: 2025-01-10""");

        SYNTHETIC_TEMPLATES.put("ADDRESS_PROOF_VALID", """
                ELECTRICITY UTILITY BILL
                Demo Power Distribution Corporation
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Consumer Number: EB-2026-55421
                Consumer Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Premises Address: 42 Temple View Road, Chennai, Tamil Nadu
                Pincode: 600028
                Bill Date: 2026-08-01
                Valid Until: 2026-11-01
                Connection Type: Domestic""");

        SYNTHETIC_TEMPLATES.put("COMMUNITY_CERTIFICATE_VALID", """
                COMMUNITY AND CASTE CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: COMM-2026-4412
                Applicant Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Address: Chennai, Tamil Nadu
                Community / Category: OBC
                Sub-caste: Demo Group A
                Issue Date: 2026-05-15
                Valid Until: 2030-05-15
                Authorized Signatory: Tehsildar Office""");

        SYNTHETIC_TEMPLATES.put("IDENTITY_DOCUMENT_VALID", """
                DEMO CITIZEN IDENTITY CARD
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                Identity Number: XXXX-XXXX-8841
                Full Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Date of Birth: 1995-06-14
                Gender: Male
                Address: Chennai, Tamil Nadu
                Issue Date: 2026-01-01""");

        SYNTHETIC_TEMPLATES.put("RESIDENCE_CERTIFICATE_VALID", """
                DOMICILE & RESIDENCE CERTIFICATE
                Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Certificate Number: RES-2026-9931
                Resident Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                State: Tamil Nadu
                City: Chennai
                Pincode: 600028
                Years of Residence: 7 Years
                Issue Date: 2026-06-20
                Valid Until: 2028-06-20""");

        SYNTHETIC_TEMPLATES.put("UNKNOWN_DOCUMENT", """
                GROCERY SHOPPING LIST
                Milk - 2L
                Bread - 1 Loaf
                Apples - 1kg
                Total: 350
                Have a nice day!""");
    }
}
