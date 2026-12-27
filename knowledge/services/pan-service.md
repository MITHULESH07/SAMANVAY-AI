# PAN Service Guide (Income Tax / Protean Official Document Requirements — Simulated Demo)

> Sources: Protean (NSDL) & Income Tax India official guidelines (`proteantech.in`, `incometaxindia.gov.in`). All API executions in Samanvay AI are simulated.

## Available Actions (PAN MCP Server `:8092`)
- **`pan_lookup`** (Read-Only) — Retrieve PAN record (`ABCPS4821K`).
- **`pan_apply`** (Requires Safety Check + Docs + Approval) — New PAN application Form 49A (`PAN-APP-XXXX`).
- **`pan_update`** (Requires Safety Check + Docs + Approval) — PAN correction/update (`PAN-UPD-XXXX`): name, DOB, address.
- **`pan_status`** (Read-Only) — Track application status.

## Official Supporting Documents Required

### 1. New PAN Card — Form 49A (`pan_apply`)
- **Proof of Identity (PoI):** Aadhaar Card (preferred — enables paperless e-KYC), Voter ID, Driving Licence, Indian Passport, or Govt/PSU Photo ID.
- **Proof of Address (PoA):** Aadhaar Card, Voter ID, Driving Licence, Passport, Utility Bill / Broadband Bill (≤ 3 months), Bank Statement / Post Office Passbook, or Rent/Lease Agreement.
- **Proof of Date of Birth (PoB):** Aadhaar Card, Birth Certificate, Matriculation/SSLC Certificate, Passport, or Driving Licence.
- *Note:* Quoting Aadhaar is mandatory for individual Indian citizens.

### 2. PAN Name Update / Correction (`pan_update` — Name)
- **Minor correction (spelling / initials):** Proof of Identity showing the correct name.
- **Name change due to marriage:** Marriage Certificate, Marriage Invitation Card, Passport showing spouse's name, or Gazetted Officer Certificate (Annexure-A).
- **Major / full name change:** Official Gazette Notification + Original Gazetted Officer Certificate (Annexure-A).

### 3. PAN DOB Update (`pan_update` — DOB)
- Birth Certificate, Matriculation/School Leaving Certificate, Passport, or Aadhaar Card with correct DOB.

### 4. PAN Address Update (`pan_update` — Address)
- Any valid PoA (Utility Bill ≤ 3 months, Bank Statement, Passport, Voter ID, or Aadhaar Card via e-KYC).
