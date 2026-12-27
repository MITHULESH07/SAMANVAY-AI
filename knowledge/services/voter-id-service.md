# Voter ID / EPIC Service Guide (ECI Official Document Requirements — Simulated Demo)

> Sources: Election Commission of India (`eci.gov.in`, `voters.eci.gov.in`). All API executions in Samanvay AI are simulated.

## Available Actions (Voter ID MCP Server `:8093`)
- **`voter_lookup`** (Read-Only) — Retrieve EPIC record (`TNQ4821930`).
- **`voter_apply`** (Requires Safety Check + Docs + Approval) — New registration Form 6 (`EPIC-APP-XXXX`).
- **`voter_update`** (Requires Safety Check + Docs + Approval) — Correction / address shift Form 8 (`EPIC-UPD-XXXX`).
- **`voter_status`** (Read-Only) — Track application status.

## Official Supporting Documents Required

### 1. New Voter Registration — Form 6 (`voter_apply`)
- **Passport-Size Photograph:** Recent clear colour photograph on white background.
- **Proof of Age / DOB** *(required for ages 18–21)*: Aadhaar Card, PAN Card, Driving Licence, Indian Passport, Class 10th/12th Marksheet, or Birth Certificate.
- **Proof of Address / Residence:** Aadhaar Card (front & back), Water/Electricity/Gas Bill (≤ 3 months), Bank/Post Office Passbook, Indian Passport, Registered Sale Deed, or Registered Rent Lease Agreement (with landlord PAN). Students in hostels may provide a Bonafide Certificate.

### 2. Voter ID Update / Correction — Form 8 (`voter_update`)
- **Shifting of Residence / Constituency:** Proof of New Address (same accepted list as Form 6).
- **Name Correction:** Aadhaar Card, PAN Card, Passport, Driving Licence, 10th/12th Marksheet; Marriage Certificate or Gazette Notification for post-marriage/major name change.
- **DOB Correction:** Birth Certificate, 10th/12th Marksheet, PAN Card, Aadhaar Card, Passport, or Driving Licence.
- **Photograph Change:** Recent passport-size colour photograph.
- **Replacement EPIC (lost/damaged):** Existing EPIC number (no document change required).
