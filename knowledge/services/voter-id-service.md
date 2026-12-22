# Voter ID (EPIC) Service Guide (Simulated / Demo)

> **DISCLAIMER: DEMO / SYNTHETIC CONTENT** — This document is simulated prototype material for Samanvay AI and does not represent official Election Commission of India regulations.

## Available Actions (via Voter ID MCP Server `:8093`)
- **`voter_lookup`** (Read-Only): Retrieve the citizen's EPIC record (`TNQ4821930`), constituency, address, and status.
- **`voter_apply`** (Requires User Approval): Submit a new Form 6 Voter ID registration (`EPIC-APP-XXXX`).
- **`voter_update`** (Requires User Approval): Submit a Form 8 request to update demographic details or shift constituency/address (`EPIC-UPD-XXXX`).
- **`voter_status`** (Read-Only): Track an existing Voter ID application by `applicationId`.

## Required Documents
### New Voter ID Registration (`voter_apply` — Form 6)
- Proof of Age (Birth Certificate, Aadhaar Card, or PAN Card)
- Proof of Residence (Electricity/Utility Bill or Rent Agreement)
- Passport-size Photograph

### Voter ID Update / Constituency Transfer (`voter_update` — Form 8)
- Existing EPIC (Voter ID) Number
- Proof of New Address / Residence in the target constituency
- Masked Aadhaar Card (optional for faster verification)

## Approval Policy
All write operations (`voter_apply`, `voter_update`) require explicit citizen approval before Samanvay AI calls the Voter ID MCP Server.

## Processing Timeline (Simulated)
- Immediate acknowledgement with application ID (`EPIC-APP-*` or `EPIC-UPD-*`)
- BLO verification status tracked via `voter_status`
