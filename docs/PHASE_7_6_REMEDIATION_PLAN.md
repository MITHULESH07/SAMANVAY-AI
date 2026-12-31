# SAMANVAY AI — Phase 7.6 Remediation Plan

Based directly on verified source inspection in [PHASE_7_6_FULL_SYSTEM_AUDIT.md](PHASE_7_6_FULL_SYSTEM_AUDIT.md) (baseline `18a354d9b269adfe624010fa92b4e97ec6b269a2`).

| ID | Priority | Component | Issue Summary | Status |
|---|---|---|---|---|
| `F-76-01` | **P1** | `DomainApiController.java` | Legacy read endpoints allow any `OPERATOR` to read unassigned services | **RESOLVED (Phase 7.7)** |
| `F-76-02` | **P1** | `DomainApiController.java` | Legacy `POST /api/applications/{id}/status` bypasses assignment/permission/claim checks | **RESOLVED (Phase 7.7)** |
| `F-76-03` | **P1** | `DocumentVaultService.java` | Unknown `VAULT_STORAGE_PROVIDER` silently falls back to `LOCAL_PRIVATE` | **RESOLVED (Phase 7.7)** |
| `F-76-04` | **P2** | `ScopedSseService.java` | `Executors.newFixedThreadPool()` uses unbounded `LinkedBlockingQueue` | **RESOLVED (Phase 7.7)** |
| `F-76-05` | **P2** | `frontend/src/services/api.js` | Legacy `/api/orchestrate/{id}/events?token=` passes JWT in query string | **RESOLVED (Phase 7.7)** |
| `F-76-06` | **P2** | `FileContentValidator.java` / `DocumentVaultService.java` | Validated bytes up to `5 MB` materialized into `byte[]` | **RESOLVED (Phase 7.8)** |
| `F-76-07` | **P2** | `VaultOrphanReconciler.java` | Implemented reconciler lacks scheduled background trigger | **RESOLVED (Phase 7.8)** |
| `F-76-08` | **P3** | `frontend/src/pages/CitizenLogin.jsx` | Operator signing in via `/login` lands on `/citizen` instead of `/admin/queue` | **RESOLVED (Phase 7.8)** |

---

## Detailed Remediation Items

### `F-76-01` (P1) — Legacy Operator Over-Broad Read Access
- **File & Method:** `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/DomainApiController.java` → `canReadCitizen()` (lines 454–456), `listRequests()` (188–195), `listApplications()` (229–236).
- **Root Cause:** `canReadCitizen()` grants unconditional read access to any principal with role `OPERATOR`, without checking active `operator_service_assignments`.
- **Impact:** An operator assigned only to `AADHAAR` can call `GET /api/applications` or `GET /api/requests/{id}` to view `PAN` / `VOTER_ID` records or another citizen's legacy document metadata.
- **Correction:** Restrict `DomainApiController` citizen endpoints to `p.isOwner(ownerId) || p.isAdmin()`, OR delegate operator reads through `OperatorAssignmentRepository` (enforcing active assignment + `VIEW_APPLICATIONS` for the specific `service_code`). Operators should use `/api/operator/**` as the authoritative queue API.
- **Required Regression Test:** PostgreSQL/controller test asserting an `AADHAAR`-only operator receives `403` when reading a `PAN` application via `GET /api/applications/{panId}` and cannot list unassigned services via `GET /api/applications`.

### `F-76-02` (P1) — Legacy Status Mutation Bypassing `OperatorTransactionalService`
- **File & Method:** `DomainApiController.java` → `updateApplicationStatus()` (`POST /api/applications/{id}/status`, lines 290–329).
- **Root Cause:** Directly calls `lifecycle.transitionApplicationStatus()` when `p.isOperator()` without verifying active service assignment, required permission, or claim ownership.
- **Impact:** An operator could transition an application belonging to an unassigned service or claimed by another operator via the legacy endpoint.
- **Correction:** Restrict `POST /api/applications/{id}/status` to owning citizen `CANCELLED` transitions (and `ADMIN` explicit override), or delegate all operator/admin mutations strictly to `OperatorTransactionalService.executeOperatorTransition()`.
- **Required Regression Test:** Test asserting an unassigned operator receives `403` and a non-owning operator receives `409` when invoking `POST /api/applications/{id}/status`.

### `F-76-03` (P1) — Unknown `VAULT_STORAGE_PROVIDER` Silent Fallback
- **File & Method:** `DocumentVaultService.java` constructor (lines 112–116).
- **Root Cause:** `if ("S3" || "S3_COMPATIBLE") ... else new LocalPrivateDocumentStorageProvider(...)` silently uses local disk on typos or unsupported values.
- **Impact:** Misconfigured production deployment could silently write sensitive documents to ephemeral container disk instead of failing startup.
- **Correction:** Explicitly accept only `LOCAL_PRIVATE`, `S3`, or `S3_COMPATIBLE`; throw `IllegalStateException` for any other value. Refuse `LOCAL_PRIVATE` when `prod`/`production` profile is active unless an explicit opt-in flag is set.
- **Required Regression Test:** Unit test passing `"S3_TYPO"` asserting `IllegalStateException`, and `"LOCAL_PRIVATE"` under `production` profile asserting failure without opt-in flag.

### `F-76-04` (P2) — Explicit Bounded Queue in `ScopedSseService`
- **File & Method:** `ScopedSseService.java` constructor (line 122).
- **Correction:** Replace `Executors.newFixedThreadPool(this.workerThreads, ...)` with `new ThreadPoolExecutor(workerThreads, workerThreads, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(maxConnections), threadFactory, new ThreadPoolExecutor.AbortPolicy())` (already caught cleanly by `RejectedExecutionException` resetting `inFlight`).
- **Required Regression Test:** Verify queue capacity equals `maxConnections` and rejected execution resets `inFlight` cleanly.

### `F-76-05` (P2) — Legacy Workspace SSE Query-Param Token
- **File & Method:** `frontend/src/services/api.js` → `getEventsUrl()` (lines 208–212).
- **Correction:** Migrate `/api/orchestrate/{requestId}/events` consumer in `Workspace.jsx` to `connectScopedSse()` (`fetch()` + `Authorization: Bearer`) and remove `?token=` from URLs.
- **Required Regression Test:** Verify zero `token=` query params in browser network requests during workspace orchestration.

### `F-76-06` (P2) — End-to-End Streaming for Vault Uploads
- **File & Method:** `FileContentValidator.java` & `DocumentVaultService.java`.
- **Correction:** Evolve `MalwareScannerProvider` and `DocumentStorageProvider` to accept `Path`/`InputStream` directly from the bounded temporary file if `maxFileSizeBytes` is raised above `5 MB`.

### `F-76-07` (P2) — Schedule `VaultOrphanReconciler`
- **File & Method:** `VaultOrphanReconciler.java`.
- **Correction:** Wire a configurable `@Scheduled` Spring job (disabled by default in tests) invoking `reconcile(Duration.ofMinutes(orphanGraceMinutes))` and emitting metrics/alerts on `missingObjectsForMetadata`.

### `F-76-08` (P3) — Role-Aware Redirect in `CitizenLogin.jsx`
- **File & Method:** `frontend/src/pages/CitizenLogin.jsx` (line 64).
- **Correction:** Redirect `OPERATOR` (without `CITIZEN`) to `/admin/queue` and `ADMIN` (without `CITIZEN`) to `/admin` after login via `/login`, matching `/admin/login`.
