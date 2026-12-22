package ai.samanvay.document.data;

import java.util.LinkedHashMap;
import java.util.Map;

public final class SyntheticFixtures {
    private SyntheticFixtures() {}

    public static final Map<String, String> SYNTHETIC_TEMPLATES = new LinkedHashMap<>();

    static {
        SYNTHETIC_TEMPLATES.put("AADHAAR_CARD_VALID", """
                UNIQUE IDENTIFICATION AUTHORITY (SIMULATED DEMO)
                Aadhaar Card — Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                Aadhaar Number: XXXX-XXXX-4821
                Full Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Date of Birth: 1995-06-14
                Gender: Male
                Address: 14 Marina Road, Mylapore, Chennai, Tamil Nadu
                Pincode: 600028
                Mobile: +91-98XXXXXX42
                Status: ACTIVE
                Issue Date: 2026-01-10
                Valid Until: 2036-01-10""");

        SYNTHETIC_TEMPLATES.put("AADHAAR_CITIZEN_MISMATCH", """
                UNIQUE IDENTIFICATION AUTHORITY (SIMULATED DEMO)
                Aadhaar Card — Government of Demo State
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                Aadhaar Number: XXXX-XXXX-9999
                Full Name: Rahul Kumar Verma
                Citizen ID: CIT-2026-0000
                Date of Birth: 1991-02-20
                Gender: Male
                Address: Delhi, New Delhi
                Issue Date: 2026-01-10
                Valid Until: 2036-01-10""");

        SYNTHETIC_TEMPLATES.put("PAN_CARD_VALID", """
                INCOME TAX DEPARTMENT / NSDL (SIMULATED DEMO)
                Permanent Account Number (PAN) Card
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                PAN Number: ABCPS4821K
                Full Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Date of Birth: 1995-06-14
                Aadhaar Linked: YES (XXXX-XXXX-4821)
                Address: 14 Marina Road, Mylapore, Chennai, Tamil Nadu
                Status: ACTIVE
                Issue Date: 2026-02-15
                Valid Until: 2036-02-15""");

        SYNTHETIC_TEMPLATES.put("PAN_CARD_MISSING_FIELD", """
                INCOME TAX DEPARTMENT / NSDL (SIMULATED DEMO)
                Permanent Account Number (PAN) Card
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                PAN Number: ABCPS4821K
                Citizen ID: CIT-2026-8841
                Address: Chennai, Tamil Nadu
                Issue Date: 2026-02-15""");

        SYNTHETIC_TEMPLATES.put("VOTER_ID_VALID", """
                ELECTION COMMISSION (SIMULATED DEMO)
                Elector's Photo Identity Card (Voter ID / EPIC)
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                EPIC Number: TNQ4821930
                Full Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Date of Birth: 1995-06-14
                Gender: Male
                Constituency: Mylapore
                Address: 14 Marina Road, Mylapore, Chennai, Tamil Nadu
                Pincode: 600028
                Status: ACTIVE
                Issue Date: 2026-03-01
                Valid Until: 2036-03-01""");

        SYNTHETIC_TEMPLATES.put("VOTER_ID_EXPIRED_PROOF", """
                ELECTION COMMISSION (SIMULATED DEMO)
                Voter Slip — Old Constituency
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT (DEMO ONLY)

                EPIC Number: TNQ4821930
                Full Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Constituency: Old Demo Ward
                Address: Chennai, Tamil Nadu
                Issue Date: 2020-01-10
                Valid Until: 2024-01-10""");

        SYNTHETIC_TEMPLATES.put("ADDRESS_PROOF_VALID", """
                ELECTRICITY UTILITY BILL
                Demo Power Distribution Corporation
                SIMULATED DOCUMENT — NOT AN OFFICIAL DOCUMENT

                Consumer Number: EB-2026-55421
                Consumer Name: Aarav Sharma
                Citizen ID: CIT-2026-8841
                Premises Address: 14 Marina Road, Mylapore, Chennai, Tamil Nadu
                Pincode: 600028
                Bill Date: 2026-08-01
                Valid Until: 2026-11-01
                Connection Type: Domestic""");

        SYNTHETIC_TEMPLATES.put("UNKNOWN_DOCUMENT", """
                GROCERY SHOPPING LIST
                Milk - 2L
                Bread - 1 Loaf
                Apples - 1kg
                Total: 350
                Have a nice day!""");
    }
}
