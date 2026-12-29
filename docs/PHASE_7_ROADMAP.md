# SAMANVAY AI — Phase 7 Feature Development Roadmap

**Baseline Commit:** `0cfb7fb40ea4a988a86e9c6bc917d2ad9166ee33` (Cycle 6 verified on local PostgreSQL 18 + GitHub Actions PostgreSQL 16.16)
**Architecture Preserved:** Java 21 / Spring Boot 3.4.2 microservices · Spring Cloud Gateway · PostgreSQL + Flyway/SQL migrations · React 19 + Vite + Tailwind · MCP tools & agent orchestration · SSE real-time updates · Human-in-the-loop manual government verification.

> **Core Invariant:** Aadhaar, PAN, and Voter ID lifecycles remain strictly independent. SAMANVAY AI never directly submits applications to live government portals or fabricates government approvals. Actual external submission and verification remain human-operated.

---

## Current Baseline Summary

### Completed (Do Not Duplicate)
- Module 1: HS256 JWT + rotating HttpOnly refresh token auth, BCrypt(12), RBAC (`CITIZEN`, `OPERATOR`, `ADMIN`), brute-force lockout, rate limiting, security audit logs.
- Module 2: Normalized PostgreSQL domain schema (`V2`: profiles, addresses, masked identity records, parent `service_requests`, child `service_operations`, `application_records`, immutable `application_status_history`, `document_metadata`, `application_documents`, `consent_records`, `application_execution_events`).
- Module 3 (Cycles 1–6): Address CRUD (`GET/POST/PUT/DELETE /api/citizen/addresses`), service-specific `operator_service_assignments` (`V3`), strict claim ownership (no silent admin bypass), explicit `prepare → record-submission → start-verification → approve/reject` + `ADDITIONAL_INFO_REQUIRED`, single-connection JDBC transactions with canonical lock order, Admin UI (`/admin/assignments`, `/admin/users`, `/admin/audit-logs`, `/admin/queue`), real concurrent 12-service health probes, XSS-safe Markdown renderer, Gateway `InternalPathBlockWebFilter`, and CI PostgreSQL integration tests.

### Partially Implemented / Missing High-Value Workflows
1. **Citizen `ADDITIONAL_INFO_REQUIRED` UI & Notification Loop:** Backend `POST /api/applications/{id}/respond-info` exists, but Citizens do not yet have a dedicated UI card/banner + real-time notification when an operator requests info or records approval/rejection.
2. **Document Vault & Application Attachment UI:** `document_metadata` and `application_documents` tables & APIs exist, but there is no end-to-end Citizen Document Vault UI to attach/reuse one uploaded proof across Aadhaar, PAN, and Voter ID, nor an Operator document preview panel in `/admin/queue`.
3. **Orchestration → Module 2 Bridge:** AI Workspace (`/citizen/workspace`) creates `workflow_states` records via `/api/orchestrate`, while structured multi-service tracking uses `service_requests` / `application_records`. Bridging approved orchestration plans into real `service_requests` gives a seamless end-to-end citizen journey.
4. **Admin Reassignment UI in `/admin/queue`:** Backend `POST /api/admin/applications/{id}/reassign` is complete and audited, but the UI modal to select a target operator and enter a mandatory reason is not yet built.
5. **Operator & Admin SLA / Analytics Views:** Dashboards show live request counts, but lack per-service SLA aging, backlog by status, and turnaround metrics derived from `application_status_history`.

---

## Prioritized Phase 7 Modules

### 7.1 Citizen Notifications & Additional-Info Response UI (**Recommended First Module**)
- **Problem:** When an operator moves an application to `ADDITIONAL_INFO_REQUIRED`, `APPROVED`, or `REJECTED`, the citizen currently has to manually inspect each application detail page and cannot submit their response from the UI.
- **Roles:** Citizen (primary), Operator (trigger), Admin (read-only audit).
- **Backend:** `orchestrator-service` — new `V4__notifications.sql` table (`notifications`), internal creation inside `OperatorTransactionalService` (same single-connection transaction!), `GET /api/notifications`, `POST /api/notifications/{id}/read`, plus existing `POST /api/applications/{id}/respond-info`.
- **Frontend:** `CitizenNavbar.jsx` (unread badge dropdown), `Applications.jsx` (prominent action banner when status is `ADDITIONAL_INFO_REQUIRED` with inline response form + optional document attachment + `additionalInfoRequest` display).
- **Security:** Strictly owner-only (`notification.user_id == auth.userId`); cross-citizen read/mark-read returns `HTTP 403`. Zero internal operator remarks leaked in citizen notifications.
- **Tests:** PostgreSQL integration test proving notification insert rolls back atomically on transaction failure; cross-citizen `403` test; browser E2E test (`OPR` requests info → `CIT` sees notification → responds → `OPR` resumes verification).
- **Dependencies:** None (builds directly on Cycle 6 `OperatorTransactionalService`).
- **Acceptance Criteria:**
  1. Citizen receives in-app notification on `ADDITIONAL_INFO_REQUIRED`, `APPROVED`, and `REJECTED` (transactional with status update).
  2. Citizen can submit response directly from `/citizen/applications/:id`.
  3. Application returns to `UNDER_VERIFICATION` while preserving `assigned_operator_id`.
  4. Parent request status remains accurately aggregated.
  5. Cross-citizen notification/response access returns `HTTP 403`.

### 7.2 Document Vault, Binary Storage Abstraction & Operator Document Review
- **Problem:** Citizens cannot upload once and reuse a single Proof of Address across Aadhaar, PAN, and Voter ID in the UI, and operators cannot inspect attached documents inside `/admin/queue`.
- **Roles:** Citizen, Operator (assigned service only), Admin.
- **Backend:** `document-service` + `orchestrator-service` — pluggable storage interface (local encrypted dev vault / S3-compatible prod), file type/size validation (PDF/PNG/JPEG, max 5 MB), SHA-256 checksum, `POST /api/documents/upload`, `GET /api/documents/{id}/download`, reuse via existing `POST /api/applications/{id}/documents`.
- **Frontend:** New `/citizen/documents` vault page, reusable picker in `Applications.jsx`, read-only document list + preview/download in `/admin/queue`.
- **Security:** Ownership check for citizens; active service assignment + `VIEW_APPLICATIONS` check for operators; `Content-Disposition: attachment` + `X-Content-Type-Options: nosniff`; reject executable/polyglot MIME types.
- **Tests:** Oversized/empty/invalid-MIME upload rejection; cross-citizen `403`; unassigned operator `403`; single document reused across 3 child applications.
- **Dependencies:** None (can follow 7.1).

### 7.3 AI Workspace → Multi-Service `ServiceRequest` Bridge
- **Problem:** Submitting a natural-language multi-service query in `/citizen/workspace` (e.g., *"I moved from Coimbatore to Bengaluru — update Aadhaar, PAN, and Voter ID"*) produces a `workflow_states` plan, but does not yet automatically convert citizen-confirmed plans into normalized `service_requests` + 3 independent `DRAFT` `application_records`.
- **Roles:** Citizen.
- **Backend:** `orchestrator-service` — `POST /api/orchestrate/{requestId}/confirm-plan` (owner-only, requires explicit consent record per selected service) creating the normalized `ServiceRequest` + N `DRAFT` `ApplicationRecord`s inside one transaction.
- **Frontend:** `Workspace.jsx` confirmation card showing each detected service, required documents, consent checkboxes per service, and button to *"Create Draft Applications"* navigating directly to `/citizen/applications`.
- **Security:** Admin cannot confirm/grant consent on behalf of citizen (`403`); consent for `AADHAAR` does not authorize `PAN` or `VOTER_ID`.
- **Tests:** Plan confirmation creates 1 parent + 3 independent `DRAFT` apps (never `SUBMITTED`); idempotency check prevents duplicate requests on double-click.
- **Dependencies:** 7.2 (optional document pre-link).

### 7.4 Admin Reassignment Modal & Operator SLA Analytics
- **Problem:** `POST /api/admin/applications/{id}/reassign` works via API but has no UI modal. Operators/admins lack turnaround & backlog visibility derived from real DB rows.
- **Roles:** Admin, Operator (read-only own stats).
- **Backend:** `orchestrator-service` + `admin-service` — read-only aggregate endpoint `GET /api/admin/analytics/sla` computed from `application_records` and `application_status_history` (no hardcoded baselines!).
- **Frontend:** Reassignment modal inside `OperatorQueue.jsx` (visible to `ADMIN` only; operator dropdown + mandatory reason input); SLA cards & per-service status breakdown on `/admin`.
- **Security:** Only `ADMIN` can reassign; all overrides write `ADMIN_CLAIM_OVERRIDE` in history and audit logs.
- **Tests:** Browser E2E reassign modal test; verify SLA counts match SQL aggregates.
- **Dependencies:** None.

### 7.5 Real-Time SSE Updates for Citizen & Operator Queues
- **Problem:** Citizens and operators must manually refresh `/citizen/applications` and `/admin/queue` to see status changes performed by the other party.
- **Roles:** Citizen, Operator, Admin.
- **Backend:** `orchestrator-service` — scoped SSE topics (`GET /api/applications/{id}/events`, `GET /api/operator/events`) gated by owner/assignment JWT checks.
- **Frontend:** Lightweight `EventSource` hook with graceful disconnect fallback in `Applications.jsx` and `OperatorQueue.jsx`.
- **Security:** Never broadcast another citizen's events or unassigned-service operator events.
- **Tests:** Cross-citizen & unassigned-operator SSE subscription rejected (`403`).
- **Dependencies:** 7.1.
