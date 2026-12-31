# SAMANVAY AI — Phase 7 Feature Development Roadmap

**Baseline Commit:** `0cfb7fb40ea4a988a86e9c6bc917d2ad9166ee33` (Cycle 6 verified on local PostgreSQL 18 + GitHub Actions PostgreSQL 16.16)
**Architecture Preserved:** Java 21 / Spring Boot 3.4.2 microservices · Spring Cloud Gateway · PostgreSQL + Flyway/SQL migrations · React 19 + Vite + Tailwind · MCP tools & agent orchestration · SSE real-time updates · Human-in-the-loop manual government verification.

> **Core Invariant:** Aadhaar, PAN, and Voter ID lifecycles remain strictly independent. SAMANVAY AI never directly submits applications to live government portals, never integrates with live government approval APIs, and never fabricates government outcomes. Actual external submission and verification remain human-operated.

---

## Current Baseline Summary

### Implemented (Verified — Do Not Duplicate)
- **Module 1 (Auth & RBAC):** HS256 JWT + rotating HttpOnly refresh token auth, BCrypt(12), RBAC (`CITIZEN`, `OPERATOR`, `ADMIN`), brute-force lockout, single-instance rate limiting, security audit logs.
- **Module 2 (Domain Schema):** Normalized PostgreSQL schema (`V2`: profiles, addresses, masked identity records, parent `service_requests`, child `service_operations`, `application_records`, immutable `application_status_history`, `document_metadata`, `application_documents`, `consent_records`, `application_execution_events`).
- **Module 3 (Cycles 1–6):** Address CRUD (`GET/POST/PUT/DELETE /api/citizen/addresses`), service-specific `operator_service_assignments` (`V3`), strict claim ownership (no silent admin bypass), explicit `prepare → record-submission → start-verification → approve/reject` + `ADDITIONAL_INFO_REQUIRED`, single-connection JDBC transactions with canonical lock order, Admin UI (`/admin/assignments`, `/admin/users`, `/admin/audit-logs`, `/admin/queue`), concurrent 12-service health probes, XSS-safe Markdown renderer, Gateway `InternalPathBlockWebFilter`, and CI PostgreSQL integration tests.

### Partially Implemented / Planned Workflows
1. **Citizen `ADDITIONAL_INFO_REQUIRED` UI & Notification Loop (Implemented & Tested — 7.1):** `V4__notifications.sql`, transactional notification inserts, `GET /api/notifications`, `POST /api/notifications/{id}/read`, `NotificationBell.jsx` (30s polling), and `Applications.jsx` inline response form are *implemented and verified* (see `docs/PHASE_7_1_IMPLEMENTATION_REPORT.md`).
2. **Secure Document Vault & Application Attachment UI (Implemented & Tested — 7.2):** `V6__secure_document_vault.sql`, `DocumentStorageProvider` (`LOCAL_PRIVATE` tested; `S3_COMPATIBLE_SSE_KMS` contract deployment-dependent), `MalwareScannerProvider` (`LOCAL_DEV_EICAR` tested; `CLAMAV` deployment-dependent), `FileContentValidator`, `DocumentVaultService`, `DocumentVaultController`, `ApplicationDocumentsCard.jsx`, and `OperatorQueue.jsx` manual doc verification are *implemented and verified* (see `docs/PHASE_7_2_IMPLEMENTATION_REPORT.md`).
3. **AI Workspace → Structured Application Bridge (Implemented & Tested — 7.3):** `V5__workflow_bridge_idempotency.sql`, `TrustedServiceCatalog`, `WorkflowBridgeService`, `WorkflowBridgeController`, `WorkflowConfirmCard.jsx`, and `Phase73WorkflowBridgePostgresIntegrationTests` are *implemented and verified* (see `docs/PHASE_7_3_IMPLEMENTATION_REPORT.md`).
4. **Admin Reassignment Modal & SLA Analytics (Implemented & Tested — 7.4):** `V7__sla_policies.sql`, `SlaDtos.java`, `SlaAnalyticsService`, `SlaAndReassignmentController`, `ReassignApplicationModal.jsx`, and `SlaAnalyticsPanel.jsx` are *implemented and verified* (see `docs/PHASE_7_4_IMPLEMENTATION_REPORT.md`).
5. **Scoped Real-Time SSE for Queues & Applications (Implemented & Tested — 7.5):** `V8__sse_event_cursor_indexes.sql`, `SseEventDto`, `ScopedSseService`, `ScopedSseController`, `sseClient.js` (`fetch()` + `ReadableStream` + `Authorization: Bearer`), and UI integrations are *implemented and verified* (see `docs/PHASE_7_5_IMPLEMENTATION_REPORT.md`).

---

## Prioritized Phase 7 Modules

### 7.1 Citizen Notifications & Additional-Info Response (**Implemented & Tested**)
- **Status:** Implemented & verified (13/13 PostgreSQL integration tests + full Browser E2E PASS). See [PHASE_7_1_IMPLEMENTATION_REPORT.md](PHASE_7_1_IMPLEMENTATION_REPORT.md).
- **Problem:** When an operator moves an application to `ADDITIONAL_INFO_REQUIRED`, `APPROVED`, or `REJECTED`, the citizen receives no in-app notification and cannot submit their response directly from the UI.
- **Roles:** Citizen (primary), Operator (trigger), Admin (read-only audit).
- **Backend (`orchestrator-service`):**
  - New idempotent migration `V4__notifications.sql` creating `notifications` with: `id`, `user_id` (FK to `user_accounts`), `application_id`, `service_code`, `notification_type` (`ADDITIONAL_INFO_REQUIRED`, `APPROVED`, `REJECTED`), `message`, `idempotency_key` (unique constraint), `created_at`, `read_at` (nullable).
  - **Transactional creation:** Notification insertion executes inside the **same single-connection PostgreSQL transaction** as the status transition in `OperatorTransactionalService`. If the application transaction fails, the notification insert **must roll back**.
  - **Deduplication / idempotency:** Unique `idempotency_key` (e.g., `applicationId + transitionVersion/status + notificationType`) prevents duplicate notifications on retried requests.
  - **Endpoints:**
    - `GET /api/notifications?page=&size=&unreadOnly=` — returns paginated notifications plus `unreadCount`.
    - `POST /api/notifications/{id}/read` — marks notification read (sets `read_at = NOW()`).
    - Existing `POST /api/applications/{id}/respond-info` — citizen response returning `ADDITIONAL_INFO_REQUIRED → UNDER_VERIFICATION` while preserving `assigned_operator_id`.
  - **Ownership enforcement:** Every SQL query predicates directly on `WHERE user_id = ?` using the authenticated citizen ID from the verified JWT (never trusting client-supplied user IDs).
  - **Data minimization:** Strictly forbid internal operator remarks (`internal_remarks`), sensitive identity numbers (Aadhaar/PAN/Voter ID), and confidential administrative metadata inside notification payloads.
- **Delivery Mechanism:**
  - Because scoped SSE is deferred to **Module 7.5**, Module 7.1 uses **unread notification polling** (e.g., 30-second interval while tab is visible, paused on hidden tab, aborted and cleared on unmount/logout).
  - API response DTOs include stable notification `id`, `createdAt`, `readAt`, `notificationType`, and `applicationId` so Module 7.5 can push identical notification events over SSE without breaking existing clients.
- **Frontend:** `CitizenNavbar.jsx` (unread count badge + paginated dropdown), `Applications.jsx` (action banner when status is `ADDITIONAL_INFO_REQUIRED` with inline response form and optional link to attach documents).
- **Security:** Cross-citizen read/mark-read returns `HTTP 403` (or `404` without disclosing existence); zero internal remarks or raw IDs exposed.
- **Tests:**
  - PostgreSQL transaction rollback test (failure after notification insert leaves 0 notification rows).
  - Duplicate notification prevention test (repeated/retried transition produces 1 row).
  - Cross-citizen access rejection test.
  - Pagination and `unreadCount` accuracy tests (before/after mark-read).
  - Browser E2E: operator requests info → citizen polls/receives notification → citizen responds → operator resumes verification.
- **Dependencies:** None (builds directly on Cycle 6 `OperatorTransactionalService`).
- **Acceptance Criteria:**
  1. Notification insert and status update commit or roll back atomically in the same DB transaction.
  2. Retries never create duplicate notifications (`idempotency_key` unique).
  3. `GET /api/notifications` returns accurate `unreadCount` and deterministic pagination.
  4. Citizen notification payloads contain zero `internal_remarks`, raw IDs, or admin-only metadata.
  5. Polling starts only when authenticated, pauses when hidden, and cleans up on unmount/logout.
  6. Cross-citizen notification/response access is rejected (`403`/`404`).

---

### 7.2 Secure Document Vault & Operator Document Review (**Implemented & Tested**)
- **Status:** Implemented & locally verified (4/4 Phase 7.2 PostgreSQL/storage/unit tests, 21/21 combined suite, live Gateway security checks, + Browser E2E PASS). Production `S3_COMPATIBLE_SSE_KMS` and `CLAMAV` daemon require deployment infrastructure/credentials. See [PHASE_7_2_IMPLEMENTATION_REPORT.md](PHASE_7_2_IMPLEMENTATION_REPORT.md).
- **Problem:** Citizens cannot upload once and reuse a single proof across Aadhaar, PAN, and Voter ID in the UI, and operators cannot securely inspect attached proofs in `/admin/queue`.
- **Roles:** Citizen, Operator (assigned service + attached application only), Admin.
- **Storage Architecture (`document-service` + `orchestrator-service`):**
  - Introduce a pluggable `DocumentStorageProvider` interface.
  - **Local development storage:** Must write outside any public static web root (never served directly by Vite or Gateway static router).
  - **Production storage:** Private S3-compatible object storage (no public buckets/ACLs).
  - **Encryption at rest:** Managed encryption keys (KMS/SSE-KMS in production; documented local dev key env var for dev).
  - **Content validation:** Verify actual **file magic bytes/signatures** (not just filename extensions or browser-supplied `Content-Type`). Support **PDF, PNG, and JPEG** only, with configurable max size (default e.g. 5 MB). Reject empty, executable, malformed, polyglot, and unsupported files.
  - **Malware scanning:** Scan uploaded bytes (e.g., pluggable ClamAV/cloud scanner interface) **before** marking a document available to operators (`scan_status`: `PENDING`, `CLEAN`, `INFECTED`, `SCAN_FAILED` — fail closed on scan error/infection).
  - **Integrity:** Compute and persist **SHA-256 checksum** on upload; verify on download/serving.
- **Authorization & Downloads:**
  - Citizens can access **only** their own documents.
  - Operators can access **only** documents **explicitly attached to an application** for which they hold an active service assignment and `VIEW_APPLICATIONS` (or `VERIFY_DOCUMENTS`) permission.
  - **Strict scope isolation:** Having access to one application must **never** grant an operator access to all other documents owned by the same citizen.
  - Serve binaries strictly via **authenticated streaming endpoints** (`GET /api/documents/{id}/download`) or **short-lived authorized signed download links** — never public or predictable URLs.
  - Always set `Content-Disposition: attachment` (or safe inline PDF/image preview policy) and `X-Content-Type-Options: nosniff`.
- **Audit & Lifecycle:**
  - Audit every upload, attach, view, download, detach/removal, and access-denied event in `audit_logs` (no raw document bytes or sensitive IDs in logs).
  - Define retention, deletion, and orphan-cleanup policies (e.g., soft delete + scheduled cleanup of unattached expired files).
  - **Safe detach:** Removing a document from one application deletes only the `application_documents` link row and **never** deletes the underlying `document_metadata` / object if reused by another application.
- **Frontend:** New `/citizen/documents` vault page, reusable attachment picker in `Applications.jsx`, read-only attached-document list & authorized preview/download in `/admin/queue`.
- **Tests:**
  - Invalid MIME & spoofed file-signature rejection (e.g., EXE renamed `.pdf`).
  - Oversized and zero-byte upload rejection.
  - Malware scanner failure/infected file fail-closed behavior (unavailable to operators).
  - Cross-citizen access rejection (`403`).
  - Unassigned operator and cross-application document access rejection (`403`).
  - Single document reused across `AADHAAR`, `PAN`, and `VOTER_ID`; detaching from `AADHAAR` keeps it intact for `PAN`/`VOTER_ID`.
  - Download/preview authorization & SHA-256 verification.
- **Dependencies:** None (can follow 7.1).
- **Acceptance Criteria:**
  1. Spoofed extensions/MIME types, empty files, oversized files, and scan-failed/infected files are rejected or quarantined before operator visibility.
  2. No uploaded file is reachable via any public or predictable URL.
  3. Operators cannot view unattached citizen documents or documents from unassigned services.
  4. Detaching a shared document from one application leaves other application links intact.
  5. All upload/attach/view/download/remove/denied actions produce audit entries.

---

### 7.3 AI Workspace to Structured Application Bridge (**Implemented & Tested**)
- **Status:** Implemented & verified (4/4 Phase 7.3 PostgreSQL integration tests, 17/17 total suite + 10/10 Browser E2E PASS). See [PHASE_7_3_IMPLEMENTATION_REPORT.md](PHASE_7_3_IMPLEMENTATION_REPORT.md).
- **Problem:** Natural-language multi-service queries in `/citizen/workspace` create `workflow_states` plans, but do not yet convert citizen-confirmed plans into normalized `service_requests` + independent `DRAFT` `application_records`.
- **Roles:** Citizen.
- **Backend Trust Boundaries (`orchestrator-service`):**
  - **Never trust AI-generated output** for service names, document requirements, eligibility decisions, or application statuses.
  - Load the `workflow_states` plan strictly using the **authenticated citizen's identity** from the verified JWT (reject mismatched owners with `403`).
  - Validate every selected service code against the **trusted backend service registry** (`AADHAAR`, `PAN`, `VOTER_ID`).
  - Recalculate required documents and eligibility using **trusted deterministic backend rules** before returning confirmation preview or creating records.
  - Require **separate explicit citizen consent** for every selected service (consent for `AADHAAR` never authorizes `PAN` or `VOTER_ID`). Admins cannot confirm or grant consent on behalf of a citizen (`403`).
  - Create the parent `ServiceRequest`, N `ServiceOperation`s, N independent **`DRAFT`** `ApplicationRecord`s, consent records, and initial status history **atomically in one PostgreSQL transaction**.
  - **Idempotency:** Enforce a client-supplied or workflow-derived idempotency key so repeated confirmation clicks never create duplicate requests or applications.
  - **Status integrity:** Confirmation **must never** transition any application directly to `SUBMITTED`, `UNDER_VERIFICATION`, `APPROVED`, or `REJECTED`. Every created application starts in **`DRAFT`**, preserving independent Aadhaar, PAN, and Voter ID lifecycles.
- **Frontend:** `Workspace.jsx` confirmation card displaying backend-validated services, trusted document checklist, per-service consent checkboxes, and *"Create Draft Applications"* action redirecting to `/citizen/applications`.
- **Tests:**
  - Cross-citizen workflow confirmation rejection (`403`).
  - Unknown/AI-hallucinated service name rejection (`400`).
  - Consent isolation test (consent for 1 service does not authorize others; admin blocked `403`).
  - Atomic rollback test (failure creating 2nd child app rolls back parent request and 1st child app).
  - Idempotency test (duplicate confirmation returns existing request without creating duplicates).
  - Status integrity test (all created applications are strictly `DRAFT`).
- **Dependencies:** Optionally enhanced by 7.2 (document pre-attachment); core bridge does not block on 7.2.
- **Acceptance Criteria:**
  1. All service codes, document lists, and eligibility outputs are recomputed server-side from trusted registries/rules.
  2. One parent `ServiceRequest` and N independent `DRAFT` `ApplicationRecord`s are created atomically with per-service consent.
  3. Repeated confirmation requests return the original request with zero duplicates.
  4. Zero AI-confirmed applications bypass `DRAFT`.

---

### 7.4 Admin Reassignment Modal & Operator SLA Analytics (**Implemented & Tested**)
- **Status:** Implemented & locally verified (29/29 combined backend/PostgreSQL test suite + frontend build PASS; browser E2E click-through and CI run pending push). See [PHASE_7_4_IMPLEMENTATION_REPORT.md](PHASE_7_4_IMPLEMENTATION_REPORT.md).
- **Problem:** Administrators lack a UI modal for explicit claim reassignment, and dashboards lack live turnaround/backlog metrics derived from real PostgreSQL rows.
- **Roles:** Admin (reassign + platform SLA), Operator (read-only own service stats).
- **Backend (`orchestrator-service` + `admin-service`):** Read-only `GET /api/admin/analytics/sla` computed directly from `application_records` and `application_status_history` (no hardcoded baselines or fake metrics).
- **Frontend:** Reassignment modal in `OperatorQueue.jsx` (visible to `ADMIN` only; operator dropdown + mandatory reason textarea); SLA aging and per-service status cards on `/admin`.
- **Security:** `ADMIN`-only reassignment; every override writes `ADMIN_CLAIM_OVERRIDE` in both `application_status_history` and `audit_logs` inside the existing single-connection transaction.
- **Tests:** Browser E2E reassign modal test; SQL aggregate vs API SLA accuracy check; non-admin `403` test.
- **Dependencies:** None.
- **Acceptance Criteria:**
  1. Admin can explicitly reassign or take over a claimed app via UI with a mandatory reason.
  2. SLA metrics match live PostgreSQL rows with zero hardcoded offsets.

---

### 7.5 Secure Real-Time SSE for Citizen & Operator Queues (**Implemented & Hardened**)
- **Status:** Implemented & locally verified (37/37 combined backend/PostgreSQL test suite + frontend build PASS; GitHub Actions `52607214156` & `52607214180` green on `18a354d`). See [PHASE_7_5_IMPLEMENTATION_REPORT.md](PHASE_7_5_IMPLEMENTATION_REPORT.md).

---

### 7.6 Full-System Integration, Security & Reliability Audit (**Complete**)
- **Status:** Audit completed against commit `18a354d9b269adfe624010fa92b4e97ec6b269a2`. All Phase 7.1–7.5 modules and CI workflows pass (`37/37` PostgreSQL tests, `0` skipped).
- **Phase 7.7 Remediations Committed (`c037e2a`):** All 3 P1 findings (`F-76-01`, `F-76-02`, `F-76-03`) and both P2 security/reliability findings (`F-76-04`, `F-76-05`) are committed and pushed on `main`.
- **Phase 7.8 Deferred Remediations Implemented (Uncommitted):** `F-76-06` (streaming upload/scan/store + bounded concurrency semaphore), `F-76-07` (scheduled orphan reconciliation with PostgreSQL advisory lock `76070001L`), and `F-76-08` (deterministic role-aware post-login redirect with open-redirect protection) are implemented and locally verified (`44/44` strict PostgreSQL ITs, `0` skipped; `12/12` Maven modules `BUILD SUCCESS` with `108` tests run, `107` passed, `0` failures, `0` errors, `1` skipped `PostgresAuthIntegrationTests`; `authRouting.test.mjs` `8/8` PASS; frontend build `1,931` modules). See [PHASE_7_8_IMPLEMENTATION_REPORT.md](PHASE_7_8_IMPLEMENTATION_REPORT.md).
- **Reports:** [PHASE_7_6_FULL_SYSTEM_AUDIT.md](PHASE_7_6_FULL_SYSTEM_AUDIT.md) · [PHASE_7_6_REMEDIATION_PLAN.md](PHASE_7_6_REMEDIATION_PLAN.md).
- **Problem:** Citizens and operators must poll or manually refresh `/citizen/applications` and `/admin/queue` to see updates made by the other party.
- **Browser Authentication Constraint:** Native browser `EventSource` does **not** support custom `Authorization` headers.
  - **Prohibited:** **Never** place JWT access tokens or refresh tokens in URL query parameters (`?token=...`).
  - **Approved Approaches (choose one during implementation):**
    1. **Preferred — HttpOnly Cookie-Authenticated SSE:** Authenticate `EventSource` using an `HttpOnly; SameSite=Lax` (and `Secure` in HTTPS/prod) cookie compatible with Module 1's existing cookie session architecture; **OR**
    2. **Bearer `fetch()` Streaming:** Consume `text/event-stream` via `fetch()` with explicit `Authorization: Bearer <token>` header and a lightweight SSE line parser.
- **Authorization & Scoping:**
  - Citizen application stream (`GET /api/applications/{id}/events`): strictly owner-only (`403` on cross-citizen).
  - Operator queue stream (`GET /api/operator/events`): requires active `OPERATOR` role and filters emitted events **strictly** to services with an active assignment + `VIEW_APPLICATIONS` permission. Re-verify assignment on reconnect and revoke stream when assignment/role is revoked.
  - Admin stream: requires active `ADMIN` role.
- **Resilience & Lifecycle:**
  - Periodic server heartbeats (e.g., 15–25s comment frame `: ping`) to keep proxies alive and detect stale connections.
  - Explicit emitter cleanup on completion, timeout, client disconnect, and logout.
  - Automatic client reconnection with bounded backoff and **graceful fallback to polling** (compatible with Module 7.1 notification polling).
  - Strict event payload filtering so no cross-citizen or unassigned-service event can ever leak.
- **Tests:**
  - Unauthorized (`401`) and cross-citizen (`403`) SSE subscription rejection.
  - Unassigned operator and revoked-assignment SSE rejection/termination.
  - Expired/invalid JWT rejection (no tokens accepted via query param).
  - Reconnect + fallback-to-polling behavior test.
  - Zero cross-citizen event leakage under concurrent subscriptions.
- **Dependencies:** 7.1 (reuses stable notification/event DTOs and polling fallback).
- **Acceptance Criteria:**
  1. Zero access or refresh tokens passed in URL query strings.
  2. Citizens receive only their own events; operators receive only events for actively assigned services.
  3. Heartbeats, disconnect cleanup, reconnect backoff, and polling fallback all operate cleanly.
