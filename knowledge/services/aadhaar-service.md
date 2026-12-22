# Aadhaar Service Guide (Simulated / Demo)

> **DISCLAIMER: DEMO / SYNTHETIC CONTENT** — This document is simulated prototype material for Samanvay AI and does not represent official UIDAI regulations.

## Available Actions (via Aadhaar MCP Server `:8091`)
- **`aadhaar_lookup`** (Read-Only): Retrieve the citizen's masked Aadhaar record (`XXXX-XXXX-4821`), status, address, and linked mobile.
- **`aadhaar_apply`** (Requires User Approval): Submit a new Aadhaar enrolment application (`UID-APP-XXXX`).
- **`aadhaar_update`** (Requires User Approval): Update demographic details — name, address, city, state, pincode, mobile number, or email (`UID-UPD-XXXX`).
- **`aadhaar_status`** (Read-Only): Track an existing Aadhaar application by `applicationId`.

## Required Documents
### New Aadhaar Enrolment (`aadhaar_apply`)
- Proof of Identity (Birth Certificate, Passport, or Voter ID)
- Proof of Address (Electricity/Utility Bill, Rent Agreement, or Bank Passbook)
- Proof of Date of Birth
- Active Mobile Number for OTP verification

### Aadhaar Demographic Update (`aadhaar_update`)
- Existing Aadhaar Number (masked)
- Supporting proof for the updated field (e.g., Utility Bill or Rent Agreement for address change)
- Registered mobile number

## Approval Policy
All write operations (`aadhaar_apply`, `aadhaar_update`) are **never** executed automatically. Samanvay AI stages a detailed execution plan and invokes the Aadhaar MCP Server only after explicit citizen approval.

## Processing Timeline (Simulated)
- Immediate acknowledgement with application ID (`UID-APP-*` or `UID-UPD-*`)
- Biometric / document verification status tracked via `aadhaar_status`
