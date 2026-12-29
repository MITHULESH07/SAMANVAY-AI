# SAMANVAY AI — Phase 7.3 Implementation Report

**Module:** Phase 7.3 — AI Workspace to Structured Application Bridge  
**Date:** 2026-12-29  
**Environment:** Isolated local PostgreSQL (`127.0.0.1:5433/samanvay_qa`), `orchestrator-service` (`8081`), `api-gateway` (`3001`), Vite frontend (`5173`). Production Supabase and `backend-spring/.env` were untouched.

---

## 1. Architecture Summary

Phase 7.3 bridges the conversational AI Workspace (`/citizen/workspace`, backed by `workflow_states`) to the normalized citizen application lifecycle (`service_requests`, `service_operations`, `application_records`, `consent_records`, `application_status_history`, `application_execution_events`, `audit_logs`).

Flow:
`Citizen → AI Workspace (SSE Plan) → Review & Backend Re-validation → Service Selection & Explicit Per-Service Consent → Atomic Idempotent Confirm → 1 ServiceRequest + N Independent DRAFT ApplicationRecords`

AI-generated plans are strictly treated as **untrusted hints**. All service codes, operations, required documents, eligibility messages, warnings, and consent purposes are recomputed deterministically server-side by `TrustedServiceCatalog`. Every newly created application begins in **`DRAFT`** — never `SUBMITTED`, `UNDER_VERIFICATION`, `APPROVED`, or `REJECTED`. External government portal submission and approval remain manual operator actions.

---

## 2. Database Migration (`V5__workflow_bridge_idempotency.sql`)

- **File:** [V5__workflow_bridge_idempotency.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V5__workflow_bridge_idempotency.sql)
- **Loader:** Registered in [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java) (previously applied migrations `V1`–`V4` were not modified).
- **Table:** `workflow_confirmations`
  - Tracks `workflow_id`, `citizen_id`, `idempotency_key`, `payload_hash` (SHA-256), `bridge_status`, `service_request_id` (FK to `service_requests`), `created_at`, `updated_at`.
  - Enforces `UNIQUE (workflow_id)` and `UNIQUE (citizen_id, idempotency_key)` for persistent, race-safe idempotency.

---

## 3. Files Added / Modified

### Backend
- [V5__workflow_bridge_idempotency.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V5__workflow_bridge_idempotency.sql) — Persistent confirmation & idempotency schema.
- [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java) — Added `runSqlMigration("db/migration/V5__workflow_bridge_idempotency.sql")`.
- [application.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/api-gateway/src/main/resources/application.yml) — Routed `/api/workflows/**` to `orchestrator-service`.
- [WorkflowBridgeDtos.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/WorkflowBridgeDtos.java) — Shared request/response DTO records.
- [TrustedServiceCatalog.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/TrustedServiceCatalog.java) — Authoritative registry for `AADHAAR`, `PAN`, and `VOTER_ID` (operations, deterministic docs, eligibility notes, warnings, consent purposes).
- [WorkflowBridgeService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/WorkflowBridgeService.java) — Single-connection transactional bridge with `FOR UPDATE` locking, SHA-256 payload idempotency, explicit per-service consent validation, atomic record creation, and `BridgeFailureStage` rollback test hook.
- [WorkflowBridgeController.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/WorkflowBridgeController.java) — Citizen-only REST controller deriving identity strictly from `CitizenJwtFilter.currentPrincipal()`.

### Frontend
- [api.js](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/services/api.js) — Added `getWorkflowReview`, `updateWorkflowSelection`, `confirmWorkflowPlan`, `getWorkflowApplications`.
- [WorkflowConfirmCard.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/WorkflowConfirmCard.jsx) — Review card displaying backend-validated services, required documents, eligibility notes, service selection toggles, **unchecked-by-default** per-service consent checkboxes, stable `idempotencyKey`, DRAFT disclaimer, and navigation links to `/citizen/applications/:id`.
- [Workspace.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/Workspace.jsx) — Renders `<WorkflowConfirmCard />` after orchestration completes.

### Tests & CI
- [Phase73WorkflowBridgePostgresIntegrationTests.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/domain/Phase73WorkflowBridgePostgresIntegrationTests.java) — 4 PostgreSQL integration tests (subset confirm, cross-citizen `403`, replay & conflict `409`, invalid/duplicate/consent validation, 6-stage failure-injection rollback, concurrent confirmation race).
- [postgres-integration-tests.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/.github/workflows/postgres-integration-tests.yml) — Updated CI workflow to apply `V5__workflow_bridge_idempotency.sql` and run all 3 suites with skipped-test assertions.

### Documentation
- [PHASE_7_ROADMAP.md](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/docs/PHASE_7_ROADMAP.md) — Marked Module 7.3 as Implemented & Tested.
- [API_DOCUMENTATION.md](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/docs/API_DOCUMENTATION.md) — Added Section 7 documenting `/api/workflows/{workflowId}/**`.

---

## 4. API Contracts

All endpoints require an authenticated `CITIZEN` JWT and scope queries strictly to the principal's `citizenId`:

| Method | Path | Behavior |
|---|---|---|
| `GET` | `/api/workflows/{workflowId}/review` | Returns backend-validated services, operations, required docs, eligibility notes, warnings, consent purposes, and confirmation state. |
| `PUT` | `/api/workflows/{workflowId}/selection` | Validates and stores selected service subset before confirmation (`400` on invalid/duplicate services, `409` if already confirmed). |
| `POST` | `/api/workflows/{workflowId}/confirm` | Atomically creates parent `ServiceRequest`, N `ServiceOperation`s, N `DRAFT` `ApplicationRecord`s, N `ConsentRecord`s, history, events, and audit logs. Requires explicit per-service consent and `idempotencyKey`. |
| `GET` | `/api/workflows/{workflowId}/applications` | Retrieves the confirmed creation summary and linked `DRAFT` applications. |

---

## 5. Security, Idempotency & Transaction Design

- **Zero AI/Client Trust:** `citizenId` and `userId` in request bodies or AI output are never trusted; identity comes exclusively from the verified JWT principal. Cross-citizen access returns `403`. Non-citizen roles (e.g., `OPERATOR`, `ADMIN`) are rejected with `403`.
- **Service Registry Validation:** Unknown, disabled, unsupported, or duplicate service selections return `400`.
- **Explicit Per-Service Consent:** Consent checkboxes default to unchecked on the frontend; backend independently requires `consentGranted: true` for every selected service and writes separate `consent_records` rows.
- **Single-Connection Atomicity:** `WorkflowBridgeService.confirmWorkflow()` executes under one PostgreSQL connection/transaction with `FOR UPDATE` locking on `workflow_states`. Failure at any `BridgeFailureStage` rolls back `service_requests`, `service_operations`, `application_records`, `consent_records`, `application_status_history`, `application_execution_events`, `audit_logs`, and `workflow_confirmations`.
- **Persistent Idempotency:** SHA-256 `payload_hash` stored alongside `(citizen_id, idempotency_key)` and `UNIQUE (workflow_id)`:
  - Same key + same payload → returns original response with `replayed: true`.
  - Same key + different payload → `409 IDEMPOTENCY_KEY_CONFLICT`.
  - New key on already-confirmed workflow → `409 WORKFLOW_ALREADY_CONFIRMED`.
- **Status Integrity:** All created `application_records` are strictly `DRAFT`.

---

## 6. Automated Verification Results (Local)

### PostgreSQL Integration Suite (`REQUIRE_POSTGRES_IT=true` against `127.0.0.1:5433/samanvay_qa`)
| Suite | Tests | Failures | Errors | Skipped | Duration |
|---|---:|---:|---:|---:|---:|
| `OperatorCycle5PostgresIntegrationTests` | 10 | 0 | 0 | 0 | 31.17 s |
| `Phase71NotificationsPostgresIntegrationTests` | 3 | 0 | 0 | 0 | 9.57 s |
| `Phase73WorkflowBridgePostgresIntegrationTests` | 4 | 0 | 0 | 0 | 4.27 s |
| **Total** | **17** | **0** | **0** | **0** | **55.126 s** |

### Frontend Build
- `npm run build` (`vite build`): **EXIT 0** (1,926 modules, `2.85s`).

### Backend Packaging
- `mvn -o -pl orchestrator-service,api-gateway -am package -DskipTests -q`: **EXIT 0** (`14s`).
- Startup logs confirmed `V2`, `V3`, `V4`, and `V5__workflow_bridge_idempotency.sql` applied idempotently against `samanvay_qa`.

---

## 7. Browser E2E Verification (`http://localhost:5173`)

Executed with synthetic Citizen A (`aarav.s.demo@samanvay.ai`) on the running isolated QA stack:

| Step | Check | Result |
|---|---|---|
| 1–3 | Sign in as Citizen A and open `/citizen` | **PASS** |
| 4–5 | Submit multi-service move query; SSE reaches `100% Completed` (`REQ-2026-001-D91D3E`) | **PASS** |
| 6 | Review card loads 3 backend-validated services (`AADHAAR`, `PAN`, `VOTER_ID`) with all consent checkboxes **unchecked** and confirm button **disabled** | **PASS** |
| 7 | Deselect `VOTER_ID` → button reads `"Create 2 Draft Applications"` and stays disabled until **both** `AADHAAR` and `PAN` consents are checked | **PASS** |
| 8 | Confirm creates `SR-981014-CFB8` with exactly 2 `DRAFT` apps (`AP-AADHAAR-B5C2` / `APP-B5C2C0C1` and `AP-PAN-BC50` / `APP-BC50A7E5`), excluding `VOTER_ID`, with government-portal disclaimer | **PASS** |
| 9 | Clicking `AADHAAR` app link opens `/citizen/applications/APP-B5C2C0C1` showing status `DRAFT` and timeline `"Not yet submitted to government portal."` | **PASS** |
| 10 | Console errors: **0** · Failed HTTP >= 400 requests: **0** | **PASS** |

*Observed Minor UI Note (fixed immediately after browser QA):* On `/citizen/applications/APP-B5C2C0C1` and its list card, the badge and timeline accurately displayed `DRAFT` ("Not yet submitted to government portal"), while the summary metadata labels previously read `Submitted: 29 Dec 2026` and `Current Stage: Submitted`. Updated [Applications.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/Applications.jsx) so `DRAFT` / `READY_FOR_SUBMISSION` applications display `Created` instead of `Submitted` and `Draft (Not Submitted)` / `Ready for Submission` for `Current Stage`.

---

## 8. Known Limitations & Remaining Phase 7 Work

- **Not Yet Implemented:**
  - **Phase 7.2** — Secure Document Vault (private storage, magic-byte validation, malware scanning, reuse UI, authorized streaming downloads).
  - **Phase 7.4** — Admin Reassignment Modal & live SQL-backed SLA analytics.
  - **Phase 7.5** — Scoped real-time SSE streams for citizen/operator queues (replacing workspace query-param SSE token and 7.1 polling).
- **CI Verification Pending Push:** `.github/workflows/postgres-integration-tests.yml` has been updated locally for Phase 7.3; remote GitHub Actions execution will occur once changes are pushed.
- **Uncommitted Work:** All Phase 7.3 changes remain uncommitted locally awaiting review/approval. `knowledge/uploads/chromadb/chroma.sqlite3` remains untracked/uncommitted as requested.
