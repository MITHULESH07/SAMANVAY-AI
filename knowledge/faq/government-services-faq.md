# Samanvay AI — Aadhaar, PAN & Voter ID FAQ (Simulated / Demo)

> **DISCLAIMER: DEMO / SYNTHETIC CONTENT** — Prototype FAQ for Samanvay AI demonstration only.

## Q: Can I update my address on Aadhaar, PAN, and Voter ID in a single request?
**A:** Yes. Type a natural-language request such as *"Update my address to Bengaluru in Aadhaar, PAN, and Voter ID"*. Samanvay AI creates a detailed multi-service plan and stages all 3 MCP actions (`aadhaar_update`, `pan_update`, `voter_update`) for your review. Nothing is submitted until you approve.

## Q: Does Samanvay AI submit applications automatically without asking me?
**A:** No. Read-only actions (`aadhaar_lookup`, `pan_lookup`, `voter_lookup`, `*_status`) run immediately, while **every mutating action** (`*_apply`, `*_update`) pauses in `READY_FOR_REVIEW` until you click **Approve** (or cancel via **Reject**).

## Q: How are my profile and application states stored?
**A:** Every citizen account (salted PBKDF2 password hash + HS256 JWT login), profile, and workflow state is persisted in **PostgreSQL**.

## Q: How do I check the status of an application?
**A:** Ask *"Check status of UID-UPD-1001"*, *"Track PAN-APP-2001"*, or visit the **Applications** page in the Citizen Portal.

## Q: Are real government APIs called?
**A:** No. All three external services (`aadhaar-service :8091`, `pan-service :8092`, `voter-id-service :8093`) are simulated standalone REST + MCP servers for demonstration.
