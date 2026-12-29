# SAMANVAY AI — Post-QA Remediation Report (Cycle 2)

**Date:** 2026-12-28
**Environment:** Isolated Local Temporary PostgreSQL 18 (`127.0.0.1:5433/samanvay_qa`) — production Supabase untouched.
**Baseline Report:** `docs/QA_MANUAL_TEST_REPORT.md`

---

## Executive Summary

All **7 remediation priorities** have been implemented, built cleanly (`mvn package` + `vite build`), executed against an isolated PostgreSQL 18 instance, and verified through **both automated live API/security checks and real browser QA (Cycle 2)**.

| Priority | Capability | Status | Verification Evidence |
|----------|-----------|--------|----------------------|
| **P1** | Citizen Address Persistence (PostgreSQL) | **PASS** | `POST/GET/PUT/DELETE /api/citizen/addresses`, `isPrimary` support, `IDOR PUT -> HTTP 403`, `/citizen/profile` reload persistence verified in browser. |
| **P2** | Service-Specific Operator Assignments & Manual Verification | **PASS** | `V3` migration applied, duplicate active assignment rejected (`409`), operator assigned `AADHAAR`+`PAN` only, unassigned `VOTER_ID` queue blocked (`403`), full lifecycle (`start-verification` -> `request-info` -> citizen `respond-info` -> `approve` with `UIDAI-ACK-2026-QA01`), parent request derived `PARTIALLY_COMPLETED`. Browser `/admin/assignments` & `/admin/queue` verified. |
| **P3** | Aadhaar, PAN, Voter ID REST APIs | **PASS** | `GET /api/aadhaar/applications`, `/api/pan/applications`, `/api/voter/applications`, `/api/voter-id/applications` all return `HTTP 200` with RBAC/ownership enforcement and masked identifiers. |
| **P4** | Admin User Management & Security Audit UI | **PASS** | `/admin/users` displays all 4 synthetic accounts (no hashes/tokens). `/admin/audit-logs` displays read-only immutable trail including `OPERATOR_ASSIGNMENT_CREATED`, `OPERATOR_APPROVAL_RECORDED`, `UNAUTHORIZED_SERVICE_QUEUE_ACCESS`. |
| **P5** | Real Service Health Monitoring | **PASS** | `AdminController.getSystemHealth()` probes all 12 services with 2s timeout and 10s cache. Live browser `/admin/health` displayed real latencies (e.g. Gateway `15ms`, Orchestrator `21ms`, ChromaDB `DEGRADED 1528ms`). |
| **P6** | Safe RAG Markdown Rendering | **PASS** | Created pure-React `SafeMarkdown.jsx` (zero `dangerouslySetInnerHTML`, safe `http/https` links only). Verified bold, headings, lists, and inline code render cleanly on `/admin/knowledge`. Fixed nested `` **`code`** `` polish edge case. |
| **P7** | Gateway Internal Route Blocking | **PASS** | Added `InternalPathBlockWebFilter` at `Ordered.HIGHEST_PRECEDENCE`. Verified `/internal/test`, `/mcp/aadhaar`, and `/actuator/env` return explicit **`HTTP 403`** JSON (not SPA `index.html`). |

---

## Database Migration Added

- `backend-spring/orchestrator-service/src/main/resources/db/migration/V3__operator_assignments_and_address_primary.sql`
  - Added `citizen_addresses.is_primary` + partial index
  - Added `application_records.assigned_operator_id` and `application_records.additional_info_request`
  - Created `operator_service_assignments` with unique partial index `idx_operator_service_active_unique` preventing duplicate active `(operator_id, service_code)` rows
  - Existing `V1` and `V2` migrations were **not** modified.

---

## Files Added / Modified

### Backend
- `backend-spring/orchestrator-service/src/main/resources/db/migration/V3__operator_assignments_and_address_primary.sql` (new)
- `backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/DomainDtos.java` (`isPrimary` on `CitizenAddressDto`)
- `backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/OperatorDtos.java` (new shared DTOs & permissions)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java` (apply `V3` migration)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/DomainDataRepository.java` (`updateAddress`, `deleteAddress`, `findAddressById`, `isPrimary` support)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/DomainApiController.java` (`GET/POST/PUT/DELETE /api/citizen/addresses`)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/OperatorAssignmentRepository.java` (new)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/OperatorWorkflowController.java` (new)
- `backend-spring/api-gateway/src/main/java/ai/samanvay/gateway/config/InternalPathBlockWebFilter.java` (new)
- `backend-spring/api-gateway/src/main/java/ai/samanvay/gateway/config/GatewayHealthAndSpaConfig.java` (added `/actuator/health` alias)
- `backend-spring/api-gateway/src/main/resources/application.yml` (added routes for `/api/operator/**`, `/api/admin/operators`, `/api/admin/assignments/**`, `/api/citizen/addresses/**`, `/api/voter-id/**`)
- `backend-spring/voter-id-service/src/main/java/ai/samanvay/voter/VoterIdController.java` (added `/api/voter-id/applications` aliases)
- `backend-spring/admin-service/src/main/java/ai/samanvay/admin/controller/AdminController.java` (real 12-service health probes + 10s cache)

### Frontend
- `frontend/src/services/api.js` (address CRUD + `respondToApplicationInfo`)
- `frontend/src/services/adminApi.js` (operator assignment & queue APIs)
- `frontend/src/components/SafeMarkdown.jsx` (new XSS-safe Markdown renderer)
- `frontend/src/pages/CitizenProfile.jsx` (loads/saves primary address via PostgreSQL APIs)
- `frontend/src/pages/KnowledgeBase.jsx` (uses `<SafeMarkdown />`)
- `frontend/src/pages/admin/Assignments.jsx` (new)
- `frontend/src/pages/admin/OperatorQueue.jsx` (new — includes external portal reference display)
- `frontend/src/pages/admin/Users.jsx` (new)
- `frontend/src/pages/admin/AuditLogs.jsx` (new)
- `frontend/src/pages/admin/Health.jsx` (displays `UP`/`DOWN`/`DEGRADED` + real errors)
- `frontend/src/components/AdminNavbar.jsx` & `frontend/src/App.jsx` (wired all new routes)

### Documentation
- `docs/API_DOCUMENTATION.md` (new)
- `docs/OPERATOR_WORKFLOW.md` (new)
- `docs/QA_REMEDIATION_REPORT.md` (this report)

---

## Remaining Limitations & Production Requirements
1. **Production Secrets & TLS:** Configure real `JWT_SECRET`, `INTERNAL_SERVICE_TOKEN`, `COOKIE_SECURE=true`, restricted `CORS_ALLOWED_ORIGINS`, and managed PostgreSQL credentials before any production deployment.
2. **ChromaDB Latency:** Local ChromaDB sidecar responded with `HTTP 200` around `1528ms`, correctly flagged as `DEGRADED` (>1500ms threshold) by the concurrent health probe.

---

## Cycle 3 — Critical Operator Workflow Corrections (Verified)

### Fixes Applied
1. **Separated manual submission from starting verification** (`OperatorWorkflowController.java`, `OperatorDtos.java`, `OperatorQueue.jsx`):
   - Added `POST /api/operator/applications/{id}/prepare` (`DRAFT → READY_FOR_SUBMISSION`).
   - Added `POST /api/operator/applications/{id}/record-submission` (`READY_FOR_SUBMISSION → SUBMITTED`), requiring explicit `confirmedExternalSubmission=true` and `externalPortalReference` or submission evidence `remarks`.
   - Removed the automatic `DRAFT → READY → SUBMITTED` shortcut from `start-verification`; now returns `HTTP 409 SUBMISSION_REQUIRED` unless status is `SUBMITTED` or `ADDITIONAL_INFO_REQUIRED`.
2. **Atomic claim ownership enforcement & audited admin override** (`OperatorWorkflowController.java`, `OperatorAssignmentRepository.java`, `application.yml`):
   - Added shared `enforceClaimOwnership()` checked on **every** operator action (`prepare`, `record-submission`, `start-verification`, `request-info`, `approve`, `reject`).
   - Conflicting claims return **`HTTP 409 ALREADY_CLAIMED`** and log `OPERATOR_CLAIM_CONFLICT` in `audit_logs`.
   - Added `POST /api/admin/applications/{id}/reassign` (`ADMIN`-only, requires `reason`), logging `ADMIN_CLAIM_OVERRIDE` in both `audit_logs` and `application_status_history`.
3. **Concurrent bounded health monitoring** (`AdminController.java`):
   - Probes all 12 services concurrently via `CompletableFuture.allOf` + 12-thread pool with configurable `samanvay.health.probe-timeout-ms` (`2000ms`) and `samanvay.health.overall-timeout-ms` (`3500ms`).
   - Timed-out probes report `UNKNOWN` without blocking the health dashboard.
4. **Operator login redirect** (`AdminLogin.jsx`):
   - `OPERATOR`-only accounts redirect automatically to `/admin/queue`; `ADMIN` accounts continue to land on `/admin`.

### Cycle 3 Test Results (Isolated PostgreSQL `samanvay_qa` + Real Browser)

| Test ID | Scenario | Expected | Actual | Result |
|---------|----------|----------|--------|--------|
| **C3-01** | `DRAFT → start-verification` (bypass attempt) | `HTTP 409` | `HTTP 409` | **PASS** |
| **C3-02** | `OPR-A` prepares `AADHAAR` (`DRAFT → READY_FOR_SUBMISSION`) | `HTTP 200`, claimed by `OPR-A` | `HTTP 200`, `owner=OPR-2026-0001` | **PASS** |
| **C3-03** | `record-submission` without `confirmedExternalSubmission=true` | `HTTP 400` | `HTTP 400` | **PASS** |
| **C3-04** | `OPR-B` attempts `start-verification` on `OPR-A`'s claimed app | `HTTP 409` | `HTTP 409` | **PASS** |
| **C3-05** | `OPR-B` attempts `request-info` on `OPR-A`'s claimed app | `HTTP 409` | `HTTP 409` | **PASS** |
| **C3-06** | `OPR-B` attempts `approve` on `OPR-A`'s claimed app | `HTTP 409` | `HTTP 409` | **PASS** |
| **C3-07** | `OPR-B` attempts `reject` on `OPR-A`'s claimed app | `HTTP 409` | `HTTP 409` | **PASS** |
| **C3-08** | `OPR-A` records explicit external submission | `HTTP 200`, `SUBMITTED` | `HTTP 200`, `SUBMITTED` | **PASS** |
| **C3-09** | `OPR-A` starts verification after submission | `HTTP 200`, `UNDER_VERIFICATION` | `HTTP 200`, `UNDER_VERIFICATION` | **PASS** |
| **C3-10** | `ADMIN` reassigns claim `OPR-A → OPR-B` with reason | `HTTP 200` + audit log | `HTTP 200`, `ADMIN_CLAIM_OVERRIDE` logged | **PASS** |
| **C3-11** | `OPR-B` approves after reassignment | `HTTP 200`, `APPROVED` | `HTTP 200`, `APPROVED` | **PASS** |
| **C3-12** | Parent request status with 1/3 child services approved | `PARTIALLY_COMPLETED` | `PARTIALLY_COMPLETED` | **PASS** |
| **C3-13** | Concurrent health check across 12 services | `concurrent=true`, bounded | `concurrent=true`, `1878ms`, 12 components | **PASS** |
| **C3-14** | Browser: `OPERATOR` login redirect | `/admin/queue` | `/admin/queue` (Prepare/Record/Start visible) | **PASS** |
| **C3-15** | Browser: `ADMIN` login redirect | `/admin` | `/admin` | **PASS** |

PostgreSQL `audit_logs` verified: `ADMIN_CLAIM_OVERRIDE (1)`, `OPERATOR_CLAIM_CONFLICT (4)`, `OPERATOR_APPLICATION_PREPARED (1)`, `OPERATOR_SUBMISSION_RECORDED (1)`, `OPERATOR_VERIFICATION_STARTED (2)`, `OPERATOR_APPROVAL_RECORDED (2)`.

---

## Cycle 4 — Authorization Policy & Single-Connection Transaction Integrity

### Changes Applied
1. **Removed silent administrator claim bypass** (`OperatorTransactionalService.java`, `OperatorWorkflowController.java`):
   - Ordinary operator actions and administrator calls on operator endpoints now share **one strict claim ownership check** (`SELECT ... FOR UPDATE`).
   - If another operator owns the claim, **any** actor (including `ADMIN`) receives **`HTTP 409 ALREADY_CLAIMED`**, and `OPERATOR_CLAIM_CONFLICT` is logged.
   - Administrators must explicitly call `POST /api/admin/applications/{id}/reassign` with a required `reason` (may reassign to an actively assigned operator, take over to themselves, or unassign). Both previous and new owners, admin ID, timestamp, and reason are recorded in `application_status_history` and `audit_logs`.
2. **True single-connection PostgreSQL transaction** (`OperatorTransactionalService.java`):
   - All 8 state-changing operations (`prepare`, `record-submission`, `start-verification`, `request-info`, citizen `respond-info`, `approve`, `reject`, `admin reassign`) execute on **one JDBC `Connection`** (`setAutoCommit(false)` with `commit()` / `rollback()`).
   - Atomically wraps: row lock → ownership check → transition validation → claim update → `application_records` → `service_operations` → parent `service_requests` status aggregation → `application_status_history` → `application_execution_events` → `audit_logs`.
   - Any failure (invalid transition, history failure, audit failure, or DB exception) rolls back **all** writes cleanly.
3. **Documentation synced** (`docs/OPERATOR_WORKFLOW.md`):
   - Documented exact lifecycle (`DRAFT → READY_FOR_SUBMISSION → SUBMITTED → UNDER_VERIFICATION → APPROVED / REJECTED` plus `ADDITIONAL_INFO_REQUIRED`), permissions, explicit submission confirmation, claim ownership, reassignment, citizen response, and parent status aggregation.

### Cycle 4 Verification Results (Isolated PostgreSQL `samanvay_qa`)

| Test ID | Scenario | Expected | Actual | Result |
|---------|----------|----------|--------|--------|
| **C4-01** | Failed transition (`DRAFT → start-verification`) rollback | `HTTP 409`, `owner=NULL` | `HTTP 409`, `owner='NULL'` | **PASS** |
| **C4-02** | `OPR-A` prepares `AADHAAR` (acquires claim atomically) | `HTTP 200`, `READY_FOR_SUBMISSION` | `HTTP 200`, `owner=OPR-2026-0001` | **PASS** |
| **C4-03** | `OPR-B` blocked on `record-submission` & `approve` | `HTTP 409` both | `409`, `409` | **PASS** |
| **C4-04** | `ADMIN` silent bypass blocked on `OPR-A`'s claimed app | `HTTP 409` | `HTTP 409` | **PASS** |
| **C4-05** | `OPR-A` full flow (`sub → verify → request-info`) | `200` each | `SUBMITTED → UNDER_VERIFICATION → ADDITIONAL_INFO_REQUIRED` | **PASS** |
| **C4-06** | Citizen `respond-info` preserves claim ownership | `HTTP 200`, `owner=OPR-A` | `HTTP 200`, `owner='OPR-2026-0001'` | **PASS** |
| **C4-07** | `ADMIN` explicit reassign `OPR-A → OPR-B` with reason | `HTTP 200`, `newOwner=<OPR-B actual ID>` | `HTTP 200`, `newOwner=CIT-21101E14` *(note: Operator B was registered via `/api/auth/register` which assigns a `CIT-` prefix ID, then promoted to `OPERATOR` role; see Cycle 5 below for `OPR-C5A-* → OPR-C5B-*` automated verification)* | **PASS (ID clarified in Cycle 5)** |
| **C4-08** | Audit log contains previous & new owner + reason | JSON metadata match | `{"reason":"Cycle 4 explicit takeover test","previousOperatorId":"OPR-2026-0001","newOperatorId":"CIT-21101E14","serviceCode":"AADHAAR"}` | **PASS** |
| **C4-09** | Post-reassign: old owner `409`, new owner `200`, parent `PARTIALLY_COMPLETED` | `409` / `200` / `PARTIALLY_COMPLETED` | `409` / `200` / `PARTIALLY_COMPLETED` | **PASS** |

### Assessment Note
These corrections close the operator claim-bypass and partial-transaction-write defects in the local isolated test environment. Full production readiness still requires production secret management, TLS/HTTPS termination (`COOKIE_SECURE=true`), restricted `CORS_ALLOWED_ORIGINS`, managed PostgreSQL HA/backups, and automated CI integration tests running against PostgreSQL.

---

## Cycle 5 — Authorization TOCTOU Elimination, Transactional Target Validation & Automated PostgreSQL Suite

### Changes Applied
1. **Eliminated authorization TOCTOU** (`OperatorTransactionalService.java`, `OperatorWorkflowController.java`):
   - Moved authoritative role, `account_status = 'ACTIVE'`, active `operator_service_assignments`, and service-permission checks **inside the PostgreSQL transaction** with row-level `FOR UPDATE` locks.
   - Removed duplicate controller-level permission pre-checks that could race with concurrent revocation.
2. **Transactional reassignment target validation** (`OperatorTransactionalService.executeAdminReassign()`):
   - Locks the application row, calling admin account row, target operator account row, and target assignment row inside one transaction.
   - Rejects inactive targets, non-`OPERATOR` (e.g. `CITIZEN`) targets, and revoked/missing assignments with zero ownership change and zero misleading history.
3. **Failure-injection hook & observable audit logging** (`OperatorTransactionalService.java`):
   - Added package-private `FailureStage` hook (`AFTER_APP_UPDATE`, `AFTER_OP_UPDATE`, `AFTER_PARENT_AGGREGATION`, `AFTER_HISTORY_INSERT`, `AFTER_EVENT_INSERT`, `AFTER_AUDIT_INSERT`) used by integration tests to prove complete rollback.
   - `recordClaimConflictAudit()` logs at `ERROR` level if persistence fails (never silently swallowed).
4. **C4-07 Discrepancy Clarified**:
   - In Cycle 4, `CIT-21101E14` **was** Operator B's actual user ID because `/api/auth/register` generates `CIT-`-prefixed IDs before promotion to `OPERATOR`. Cycle 5 additionally verifies reassignment using explicitly prefixed `OPR-C5A-*` → `OPR-C5B-*` accounts.

### Test Results Separated by Category

#### A. Automated PostgreSQL Integration Tests (`OperatorCycle5PostgresIntegrationTests`)
Executed against live isolated PostgreSQL 18 (`127.0.0.1:5433/samanvay_qa`) via:
`mvn -o -pl orchestrator-service -am test "-Dtest=OperatorCycle5PostgresIntegrationTests" "-Dsurefire.failIfNoSpecifiedTests=false"`
- **Result:** `Tests run: 6, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`, `17.75s`).

| Test Method | Verified Behavior | Result |
|-------------|-------------------|--------|
| `revokedAssignmentBlockedInsideTransaction` | Revoked assignment throws `ForbiddenException`; status stays `DRAFT`, owner stays `NULL`. | **PASS** |
| `disabledOperatorAccountBlockedInsideTransaction` | Disabled account throws `ForbiddenException`; status stays `DRAFT`. | **PASS** |
| `removedPermissionBlockedInsideTransaction` | Permission stripped to `VIEW_APPLICATIONS` throws `ForbiddenException`. | **PASS** |
| `reassignValidatesTargetTransactionallyAndTransfersOprAToOprB` | Blocks citizen target (`BadRequestException`), disabled target (`BadRequestException`), revoked assignment (`ForbiddenException`), transfers `OPR-C5A-* → OPR-C5B-*`, blocks old owner (`ClaimConflictException`), allows new owner (`SUBMITTED`). | **PASS** |
| `concurrentClaimsAllowExactlyOneWinner` | Two threads race to claim the same unclaimed app under `FOR UPDATE`; exactly 1 wins. | **PASS** |

#### B. Failure-Injection Rollback Tests (Part of Automated Suite)
| Stage Injected | Verified Rollback Across App, Op, Parent, History, Events, Audit | Result |
|----------------|------------------------------------------------------------------|--------|
| `AFTER_APP_UPDATE` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |
| `AFTER_OP_UPDATE` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |
| `AFTER_PARENT_AGGREGATION` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |
| `AFTER_HISTORY_INSERT` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |
| `AFTER_EVENT_INSERT` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |
| `AFTER_AUDIT_INSERT` | Status `DRAFT`, owner `NULL`, counts unchanged | **PASS** |

#### C. Manual API & Browser Tests (Cycles 1–4)
- Cycle 1–4 manual API, RBAC, IDOR, SSE, and real browser workflows remain verified in the sections above (rebuilt frontend `vite build`: `EXIT 0`, 1924 modules; packaged `orchestrator-service`: `EXIT 0`; all 13 isolated QA services `UP`).

---

## Cycle 6 — Lock Ordering, Full Rollback Assertions, Permission Matrix & CI PostgreSQL Workflow

### Hardening Changes Applied
1. **P1 — Canonical deadlock-free lock ordering across role, account, and assignment mutations**:
   - `SamanvayDatabaseService.setUserRoles()`: now locks `user_accounts` (`FOR UPDATE`) **before** modifying `user_roles` in a single JDBC transaction.
   - `SamanvayDatabaseService.updateAccountStatus()`: now locks `user_accounts` (`FOR UPDATE`) before updating `account_status` in a single JDBC transaction.
   - `OperatorAssignmentRepository.updateAssignment()`: now locks `user_accounts` (`FOR UPDATE`) **before** locking/updating `operator_service_assignments`.
   - `OperatorTransactionalService.executeAdminReassign()`: locks multiple `user_accounts` rows in deterministic lexicographical `citizen_id` order to prevent AB/BA deadlocks.
2. **P2 — Full 7-invariant rollback assertions**:
   - Every `FailureStage` on `executeOperatorTransition` asserts baseline equality for: `application_records.application_status`, `application_records.assigned_operator_id`, `service_operations.operation_status`, `service_requests.overall_status`, `application_status_history` count, `application_execution_events` count, and `audit_logs` count.
   - Added `adminReassignFailureInjectionRollsBackAllWrites()` covering `AFTER_APP_UPDATE`, `AFTER_HISTORY_INSERT`, `AFTER_EVENT_INSERT`, and `AFTER_AUDIT_INSERT`.
3. **P3 — Strengthened invalid reassignment target tests**:
   - `invalidReassignmentTargetsLeaveOwnerAndAuditUnchanged()` verifies owner AND history/event/audit counts remain unchanged for: nonexistent target, citizen target, target lacking `VIEW_APPLICATIONS`, inactive admin, and admin without `ADMIN` role.
4. **P4 — Permission semantics audit & documentation**:
   - Created `docs/SECURITY_AUTHORIZATION_MATRIX.md` documenting exact canonical lock order and `ANY` vs `ALL` permission requirements for every operator endpoint.
   - Added `negativePermissionChecksEnforcedForEveryAction()` verifying `ForbiddenException` for `prepare`, `record-submission`, `request-info`, `approve`, and `reject`.
5. **P5 — PostgreSQL Integration CI Workflow**:
   - Added `.github/workflows/postgres-integration-tests.yml` with a `postgres:16` service container, explicit `QA_DB_URL`/`QA_DB_USER`/`QA_DB_PASSWORD`, clean `V1`/`V2`/`V3` migration execution, `REQUIRE_POSTGRES_IT=true` (fails if Postgres unavailable or skipped), Surefire skipped-count assertion, and artifact upload.

### Cycle 6 Evidence Separated by Category
- **Automated PostgreSQL Integration Tests (`OperatorCycle5PostgresIntegrationTests`):**
  - Command: `mvn -o -pl orchestrator-service -am test "-Dtest=OperatorCycle5PostgresIntegrationTests" "-Dsurefire.failIfNoSpecifiedTests=false"` (with `REQUIRE_POSTGRES_IT=true`)
  - Actual Result: **`Tests run: 10, Failures: 0, Errors: 0, Skipped: 0`** (`BUILD SUCCESS`, `30.28 s`, against live `127.0.0.1:5433/samanvay_qa`).
- **Concurrency Tests (within automated suite):**
  - `concurrentClaimsAllowExactlyOneWinner` — **PASS**
  - `concurrentRoleRevocationAndMutationSerializeProperly` — **PASS**
- **Failure-Injection Tests (within automated suite):**
  - `failureInjectionRollsBackEveryStageCleanly` (all 6 stages, all 7 invariants) — **PASS**
  - `adminReassignFailureInjectionRollsBackAllWrites` (all 4 stages) — **PASS**
- **Frontend Build:** `npm run build` → `vite build` **`EXIT 0`** (1,924 modules, `4.89s`).
- **CI Execution Result (GitHub Actions — Commit `0cfb7fb40ea4a988a86e9c6bc917d2ad9166ee33`):**
  - **PostgreSQL Integration Tests:** **SUCCESS** — https://github.com/MITHULESH07/SAMANVAY-AI/actions/runs/52532837598
    - **Database:** `PostgreSQL 16.16 (Debian 16.16-1.pgdg13+1) on x86_64-pc-linux-gnu`
    - **Migrations (`V1`, `V2`, `V3`):** Applied cleanly from an empty database (`ON_ERROR_STOP=1`).
    - **Exact Result:** `Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.308 s`
  - **Spring Boot Microservices CI:** **SUCCESS** — https://github.com/MITHULESH07/SAMANVAY-AI/actions/runs/52532837553
- **Local Regression (`orchestrator-service` + `samanvay-common`):**
  - `samanvay-common`: `Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`
  - `orchestrator-service`: `Tests run: 34, Failures: 0, Errors: 0, Skipped: 1` (`PostgresAuthIntegrationTests` skipped locally when its separate flag is unset; `OperatorCycle5PostgresIntegrationTests` ran **10/10**)
- **Browser / Manual API Tests:** Previously verified in Cycles 1–4 against isolated `samanvay_qa` (no UI changes in Cycle 6).

### Phase 5 — Production Readiness Classification
| Requirement | Classification |
|-------------|----------------|
| Production secret management | Deployment/configuration dependent |
| `COOKIE_SECURE=true` behind HTTPS | Deployment/configuration dependent (implemented via env var) |
| Restricted `CORS_ALLOWED_ORIGINS` | Deployment/configuration dependent (implemented via env var) |
| Managed PostgreSQL backups & recovery | Deployment/configuration dependent |
| PostgreSQL high availability | Deployment/configuration dependent |
| Production logging & monitoring | Not implemented (structured logs/health probes exist; external APM/alerting needed) |
| JWT & refresh-token secret rotation | Not implemented (single active `JWT_SECRET`) |
| Multi-replica distributed rate limiting | Not implemented (`LoginRateLimiter` is in-memory per instance) |

### Remaining Limitations
- Full production readiness requires closing the deployment-dependent and not-implemented items above before serving real citizen traffic.
