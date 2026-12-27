# Aadhaar Service Guide (UIDAI Official Document Requirements — Simulated Demo)

> Sources: UIDAI supporting document guidelines (`livemint`, `s3waas.gov.in`, `vikaspedia.in`, `bajajfinserv.in`). All API executions in Samanvay AI are simulated.

## Available Actions (Aadhaar MCP Server `:8091`)
- **`aadhaar_lookup`** (Read-Only) — Retrieve masked Aadhaar record (`XXXX-XXXX-4821`).
- **`aadhaar_apply`** (Requires Safety Check + Docs + Approval) — New Aadhaar enrolment (`UID-APP-XXXX`).
- **`aadhaar_update`** (Requires Safety Check + Docs + Approval) — Demographic update (`UID-UPD-XXXX`): name, address, DOB, mobile, email.
- **`aadhaar_status`** (Read-Only) — Track application status.

## Official Supporting Documents Required

### 1. Proof of Identity (PoI) — Required for **New Enrolment** & **Name Updates**
Must contain applicant's **Name and Photograph** (for name change, document must show the **new name**):
- Indian Passport
- PAN Card / e-PAN
- Voter ID / e-Voter ID
- Driving Licence
- Government / PSU Photo ID Card
- NREGA / MGNREGA Job Card, Pensioner Photo Card, CGHS/ECHS/ESIC Card
- School Leaving Certificate (SLC) / Marksheet from recognized board
- Certificate of Identity by MP/MLA/MLC/Municipal Councillor/Gazetted Officer (UIDAI standard format)
- **For Name Change specifically:** Marriage Certificate, Divorce Decree, or Official Gazette Notification

### 2. Proof of Address (PoA) — Required for **New Enrolment** & **Address Updates**
- Indian Passport, Voter ID, Driving Licence, Ration Card
- Bank Statement / Passbook or Post Office Account Statement
- Electricity, Water, or Gas Bill (**not older than 3 months**)
- Property Tax Receipt (not older than 1 year) or Credit Card Statement (≤ 3 months)
- Central/State Govt. Accommodation Allotment Letter (≤ 3 years)
- Certificate of Address by MP/MLA/MLC/Gazetted Officer/Tehsildar (UIDAI format)

### 3. Proof of Date of Birth (PoB) — Required for **New Enrolment** & **DOB Updates**
- Birth Certificate
- Indian Passport
- Marksheet / Certificate from recognized board or university
- PAN Card
- PPO / CGHS Photo Card or Gazetted Officer DOB Certificate (UIDAI format)

### 4. Mobile / Email Update
- No document upload required (requires existing Aadhaar + OTP verification on registered/new mobile).

### 5. NOT Executable by AI
- **Biometric updates** (fingerprint, iris scan, live photograph) require an in-person visit to an Aadhaar Seva Kendra.
