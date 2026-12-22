# PAN Service Guide (Simulated / Demo)

> **DISCLAIMER: DEMO / SYNTHETIC CONTENT** — This document is simulated prototype material for Samanvay AI and does not represent official Income Tax Department / NSDL regulations.

## Available Actions (via PAN MCP Server `:8092`)
- **`pan_lookup`** (Read-Only): Retrieve the citizen's PAN record (`ABCPS4821K`), Aadhaar link status, and demographic details.
- **`pan_apply`** (Requires User Approval): Submit a new Form 49A PAN card application (`PAN-APP-XXXX`).
- **`pan_update`** (Requires User Approval): Request correction or update of name, date of birth, address, city, state, pincode, mobile, or email (`PAN-UPD-XXXX`).
- **`pan_status`** (Read-Only): Track an existing PAN application by `applicationId`.

## Required Documents
### New PAN Card (`pan_apply`)
- Masked Aadhaar Card (for e-KYC verification)
- Proof of Date of Birth
- Passport-size Photograph
- Active Mobile Number & Email Address

### PAN Card Update / Correction (`pan_update`)
- Existing PAN Number
- Masked Aadhaar Card
- Supporting proof for the field being corrected (Gazette notification for name change, utility bill for address update)

## Approval Policy
All write operations (`pan_apply`, `pan_update`) are staged for citizen review (`READY_FOR_REVIEW`). Samanvay AI invokes the PAN MCP Server only after explicit approval.

## Processing Timeline (Simulated)
- Immediate acknowledgement with application ID (`PAN-APP-*` or `PAN-UPD-*`)
- NSDL verification status tracked via `pan_status`
