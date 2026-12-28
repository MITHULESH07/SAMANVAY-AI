# SAMANVAY AI — Complete End-to-End Manual QA Audit Report

**Audit Date:** 2026-12-28
**Environment:** Isolated Local Temporary Environment (Production / Supabase DB Untouched)
**Auditor Role:** Senior QA Engineer, Full-Stack Application Tester, Security Tester & Exploratory Testing Specialist
**Final Health Assessment:** **FUNCTIONALLY STABLE FOR DEMONSTRATION** (all 6 discovered P1/P2 bugs fixed and retested in a real browser; remaining items are documented below).

---

## A. Environment & Test Setup

### Isolated Temporary Database
To comply with the strict requirement **not to modify production**, `backend-spring/.env` (which points to a remote Supabase PostgreSQL pooler) was **not loaded or modified**. Instead, an isolated temporary **PostgreSQL 18** cluster was initialized locally in the session scratch directory:
- **Host / Port:** `127.0.0.1:5433`
- **Database:** `samanvay_qa`
- **Schema Applied:** All 18 tables from Module 1 (`V1__auth_and_authorization.sql`) and Module 2 (`V2__domain_data_architecture.sql`) applied idempotently on startup.

### Services Started & Ports

| Service | Port | Technology | Health Check Result |
|---------|------|------------|---------------------|
| `frontend` | `5173` | React 19 + Vite + Tailwind | `HTTP 200` (`http://localhost:5173`) |
| `api-gateway` | `3001` | Spring Cloud Gateway | `HTTP 200` (`/health`) |
| `orchestrator-service` | `8081` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `gov-connector-service` | `8082` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `document-service` | `8083` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `rag-service` | `8084` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `voice-service` | `8085` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `admin-service` | `8086` | Spring Boot 3.4.2 / Java 21 | `HTTP 200` (`/actuator/health`) |
| `aadhaar-service` | `8091` | Spring Boot + MCP Server | `HTTP 200` (`/actuator/health`, `mcpServer: true`) |
| `pan-service` | `8092` | Spring Boot + MCP Server | `HTTP 200` (`/actuator/health`, `mcpServer: true`) |
| `voter-id-service` | `8093` | Spring Boot + MCP Server | `HTTP 200` (`/actuator/health`, `mcpServer: true`) |
| `voice-python` | `8001` | FastAPI (`faster-whisper` + `pyttsx3`) | `HTTP 200` (`/health`) |
| `chroma-python` | `8002` | FastAPI + ChromaDB | `HTTP 200` (`/health`) |

> Note: Downstream Spring Boot services intentionally return `HTTP 401` on `/health` and `/api/health` under Module 1 security; `/actuator/health` is the public health endpoint.

### Configuration Note
- `LLM_PROVIDER=none`, `LLM_API_KEY=""`, `OLLAMA_RAG_ENABLED=false` (deterministic planner fallback + local markdown RAG fallback exercised).
- `AUTH_RATE_LIMIT_PER_MINUTE=100` (local QA session only).

### Synthetic Test Accounts Created

| Role | Account ID | Email | Phone | Password (QA Only) | Source |
|------|-----------|-------|-------|--------------------|--------|
| `ADMIN` | `ADM-2026-0001` | `admin.qa@samanvay.local` | — | `QaAdmin@2026!` | Seeded via env var |
| `OPERATOR` | `OPR-2026-0001` | `operator.qa@samanvay.local` | — | `QaOperator@2026!` | Seeded via env var |
| `CITIZEN` | `CIT-2026-8841` | `aarav.s.demo@samanvay.ai` | `9876540001` | `QaCitizen@2026!` | Seeded via env var |
| `CITIZEN` | `CIT-48BA1B83` | `meera.qa@example.com` | `+919800001122` | `MeeraQa@2026!` | Registered via Browser UI |

*(No real Aadhaar, PAN, Voter ID, passwords, or personal documents were used.)*

---

## B. Feature Inventory & Status Matrix

| Feature Area | Route / Endpoint | Status | Notes |
|--------------|------------------|--------|-------|
| Landing Page | `/` | PASS | Clean render, 0 console errors. No Admin link on landing page (separation of portals). |
| Citizen Registration | `/login` (Register) | PASS | HTML5 + strong password policy, duplicate email (409), duplicate phone (409) all verified. |
| Citizen Login & Session | `/login`, `/api/auth/**` | PASS | Invalid creds (401), reload persistence, logout revocation, post-logout redirect all verified. |
| Citizen Profile | `/citizen/profile`, `/api/citizen/profile` | PASS (Fixed) | Originally leaked across accounts & never called backend. Fixed to per-user cache + PostgreSQL `GET/PUT /api/citizen/profile`. |
| Citizen AI Workspace / SSE | `/citizen/workspace`, `/api/orchestrate/**` | PASS (Fixed) | Originally HTTP 500 on SSE + ID collision on restart (403). Fixed & verified streaming to 100% Completed. |
| Multi-Service Orchestration | `POST /api/requests` | PASS | 1 parent request (`SR-676002-A038`) creates 3 independent operations & `DRAFT` apps (`AADHAAR`, `PAN`, `VOTER_ID`). |
| Application Tracking | `/citizen/applications`, `/:id` | PASS (Fixed) | Detail page heading, `DRAFT` badge, and department label fixed for Module 2 DTOs. |
| Document Verification Templates | `/api/documents/templates` | PASS | HTTP 200 verified. |
| Consent & Approvals | `/api/requests/:id/consents` | PASS | Citizen grant/revoke works; Admin impersonation blocked (`403`, audit-logged). |
| Voice TTS | `POST /api/voice/speak` | PASS | Returned HTTP 200 during Workspace completion. |
| RAG Knowledge Base | `/citizen/knowledge`, `/admin/knowledge`, `/api/rag/search` | PARTIALLY WORKING | Search returns grounded HTTP 200 with clean UTF-8. Raw markdown syntax (`**`, `##`) shown verbatim. |
| Admin Login & RBAC | `/admin/login`, `/api/admin/auth/login` | PASS | Invalid login (401), citizen rejected (`403`: `"Admin or operator privileges are required."`). |
| Admin Dashboard | `/admin`, `/api/admin/dashboard` | PASS (Fixed) | Originally added hardcoded baselines (`3 + reqs`, `87 + completed`). Fixed to live counts. |
| Admin Requests & Trace | `/admin/requests`, `/:id` | PASS (Fixed) | SSE stream now returns HTTP 200 with live technical event log. |
| Admin Agents & Tools | `/admin/agents`, `/admin/tools` | PASS (Fixed) | Originally added fake baseline executions/latencies. Fixed to live metrics. |
| Admin Services | `/admin/services` | PASS | Shows simulated connectors (`Aadhaar :8091`, `PAN :8092`, `Voter ID :8093`). |
| Admin Health | `/admin/health` | PARTIALLY WORKING | Returns HTTP 200, but component list still uses static latencies/uptimes instead of live `/actuator/health` probes. |
| Admin Architecture | `/admin/architecture` | PASS | Renders topology cleanly. |
| Admin User Management / Audit UI | `/api/auth/admin/**` | PASS (API) / NOT IMPLEMENTED (UI) | APIs work with strict RBAC; no dedicated React page for user/role/audit management yet. |
| Operator Service Assignment | — | NOT IMPLEMENTED | No service-specific operator queue/claim workflow yet. |
| Direct Gov Service REST Lists | `/api/aadhaar/records`, `/api/pan/records`, `/api/voter/records` | NOT IMPLEMENTED | Gateway routes exist, endpoints return 404 (services expose MCP JSON-RPC tools). |

---

## C. Summary of Manual Browser & API Test Results

### 1. Citizen Portal (Browser QA)
- **TC-C01 Landing Page (`/`):** PASS — `HTTP 200`, 0 console errors, 0 failed requests.
- **TC-C02 Unauthenticated Redirect (`/citizen`):** PASS — Redirected cleanly to `/login`.
- **TC-C03 Registration Validation (empty, weak password, mismatch, invalid email):** PASS — Client/HTML5 validation blocked invalid submits.
- **TC-C04 Valid Registration (`Meera QA`):** PASS — `POST /api/auth/register` -> `HTTP 201` (`CIT-48BA1B83`).
- **TC-C05 Duplicate Email & Phone:** PASS — Both returned `HTTP 409 Conflict` with clear UI error messages.
- **TC-C06 Wrong Password Login:** PASS — `HTTP 401`, `"Invalid credentials."`.
- **TC-C07 Valid Login + Refresh:** PASS — Session persisted across page reload (`GET /api/auth/me` -> `HTTP 200`).
- **TC-C08 Citizen Profile Update & Isolation:** FAIL initially (BUG-02) -> **PASS after fix** (`PUT /api/citizen/profile` -> `HTTP 200`, persisted in PostgreSQL `citizen_profiles`, zero leakage when switching to `aarav.s.demo@samanvay.ai`).
- **TC-C09 Ask Samanvay / Workspace SSE:** FAIL initially (BUG-01 HTTP 500, then BUG-06 HTTP 403 after restart) -> **PASS after fix** (`POST /api/orchestrate` -> `REQ-2026-002-EF434F`, `GET .../events` -> `HTTP 200`, streamed all 7 steps to `100% Completed`).
- **TC-C10 Multi-Service Request & Applications (`/citizen/applications`):** PASS — Parent `SR-676002-A038` + 3 child `DRAFT` apps (`AADHAAR`, `PAN`, `VOTER_ID`) displayed; detail page fixed (BUG-05).
- **TC-C11 Logout & Post-Logout Protection:** PASS — `POST /api/auth/logout` -> `HTTP 200`, `/citizen` redirects back to `/login`.

### 2. Admin Console (Browser QA)
- **TC-A01 Unauthenticated Redirect (`/admin`):** PASS — Redirected to `/admin/login`.
- **TC-A02 Invalid Admin Login:** PASS — `HTTP 401`, `"Invalid credentials."`.
- **TC-A03 Citizen Account on Admin Login:** PASS — `HTTP 403`, `"Admin or operator privileges are required."`.
- **TC-A04 Admin Dashboard Metrics:** FAIL initially (BUG-03 fake `87`) -> **PASS after fix** (`Completed Today: 0`, `Active Requests: 4`, matching live DB).
- **TC-A05 Admin Request Detail SSE (`/admin/requests/REQ-2026-001`):** FAIL initially (BUG-01 HTTP 500) -> **PASS after fix** (`HTTP 200`, live technical events rendered).
- **TC-A06 Admin Agents / Tools / Services / Architecture / Knowledge:** PASS (0 console errors, 0 HTTP errors).

### 3. Security & RBAC Matrix (Verified via Live HTTP Requests)
- **Anonymous access to protected routes** (`/api/auth/admin/users`, `/api/applications`, `/api/requests`, `/api/admin/dashboard`, `/api/mcp/servers`): **ALL `HTTP 401`** (PASS).
- **24/24 RBAC Matrix Checks** (Citizen vs Operator vs Admin across 24 endpoints): **24/24 PASS**.
- **IDOR Cross-Citizen Checks** (`Meera QA` attempting to read `Aarav`'s request, application, history, consents): **4/4 `HTTP 403`** (PASS).
- **Tampered JWT** (`Bearer invalid.jwt.token`): **`HTTP 401`** (PASS).
- **Admin Consent Impersonation** (`Admin` calling `POST /api/requests/{id}/consents`): **`HTTP 403`** (PASS, logged as `CONSENT_IMPERSONATION_BLOCKED` in `audit_logs`).
- **Citizen Self-Approval** (`Citizen` calling `POST /api/applications/{id}/status` with `APPROVED`): **`HTTP 403`** (PASS).

### 4. PostgreSQL Persistence Verification (`samanvay_qa`)
- `user_accounts`: 4 synthetic users persisted.
- `citizen_profiles`: Both `CIT-48BA1B83` (`Meera QA`, `COMPLETE`) and `CIT-2026-8841` (`Aarav Demo`, `COMPLETE`) persisted via `PUT /api/citizen/profile`.
- `service_requests`: 1 multi-service parent request (`SR-676002-A038`).
- `application_records`: 3 independent `DRAFT` applications (`AADHAAR`, `PAN`, `VOTER_ID`).
- `consent_records`: 1 explicit consent record (granted & revoked).
- `workflow_states`: 5 orchestration rows including unique `REQ-2026-001-3283E2`.
- `audit_logs`: Verified recording `LOGIN`, `LOGOUT`, `REGISTER`, `CONFLICT_EMAIL`, `CONFLICT_PHONE`, `INVALID_CREDENTIALS`, `SERVICE_REQUEST_CREATED`, and `CONSENT_IMPERSONATION_BLOCKED`.

---

## D. Bugs Discovered & Fixed

| Bug ID | Severity | Affected Feature | Root Cause | Fix Applied | Retest Result |
|--------|----------|------------------|------------|-------------|---------------|
| **BUG-01** | **P1** | SSE Live Event Stream (`/api/orchestrate/:id/events`) | `OrchestratorController.streamEvents()` returned `ResponseEntity.ok().body(SseEmitter)`, causing `HttpMessageNotWritableException` (`HTTP 500`) in Spring MVC. | Returned `SseEmitter` directly and set SSE headers via `HttpServletResponse`; used `ResponseStatusException` for 401/403. | **PASS** (`HTTP 200`, live progress to 100%) |
| **BUG-02** | **P1** | Citizen Profile Isolation & DB Persistence | `CitizenProfile.jsx` & `citizenProfile.js` used a single shared `localStorage` key with hardcoded `Mithulesh S` / `CIT-2026-001` defaults and never called `PUT /api/citizen/profile`. | Scoped cache by authenticated `userId`, cleared session cache on logout, hydrated from `GET /api/citizen/profile`, persisted via `PUT /api/citizen/profile`. | **PASS** (Zero leakage, DB persisted) |
| **BUG-03** | **P2** | Admin Dashboard, Agents & Tools Metrics | `AdminController.java` added hardcoded baseline constants (`3 + reqs`, `87 + completed`, `BASELINE_EXECS`, `12 + ...`). | Removed fake baseline offsets so metrics reflect real runtime/DB counts. | **PASS** (`Completed Today: 0`, `Active: 4`) |
| **BUG-04** | **P2** | Workspace Mount Guard & SSE Error Handling | `Workspace.jsx` fired `orchestrate()` before profile check completed and spun forever on dropped SSE streams. | Guarded `useEffect` with `if (!getCitizenProfile()) return` and added `es.onerror` handler. | **PASS** |
| **BUG-05** | **P2** | Application Detail Page Display | `Applications.jsx` rendered empty `<h1>`, `Submitted` badge for `DRAFT`, and `Revenue Department` for `VOTER_ID`. | Mapped `serviceCode`, `applicationStatus`, and service-specific department labels cleanly. | **PASS** |
| **BUG-06** | **P0/P1** | Request ID Collision on Restart | `IdGenerator.genRequestId()` used an in-memory counter that reset to `REQ-2026-001` on restart, colliding with existing PostgreSQL records and triggering `403` on SSE. | Appended a 6-character random UUID suffix (`REQ-YYYY-NNN-XXXXXX`). | **PASS** (`REQ-2026-002-EF434F`, SSE `HTTP 200`) |

---

## E. Files Modified

1. `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/controller/OrchestratorController.java` — Fixed `SseEmitter` return type (BUG-01).
2. `backend-spring/samanvay-common/src/main/java/ai/samanvay/common/util/IdGenerator.java` — Added UUID suffix to `genRequestId()` to prevent restart collisions (BUG-06).
3. `backend-spring/admin-service/src/main/java/ai/samanvay/admin/controller/AdminController.java` — Removed fake baseline offsets from Dashboard, Agents, and Tools (BUG-03).
4. `frontend/src/utils/citizenProfile.js` — Scoped profile cache by authenticated user ID (BUG-02).
5. `frontend/src/services/api.js` — Cleared profile/workspace localStorage keys on `clearCitizenSession()` (BUG-02).
6. `frontend/src/pages/CitizenProfile.jsx` — Hydrated from authenticated user + `GET /api/citizen/profile`, saved to PostgreSQL via `PUT /api/citizen/profile` (BUG-02).
7. `frontend/src/pages/Workspace.jsx` — Guarded `orchestrate()` when no profile exists and added `es.onerror` fallback message (BUG-04).
8. `frontend/src/pages/Applications.jsx` — Fixed detail page heading, status badge, and department label for Module 2 DTOs (BUG-05).

---

## F. Remaining Problems & Observations

### Remaining Bugs / Minor Improvements (Low Priority)
1. **Admin Health Static Latencies (`AdminController.getSystemHealth()`):** Currently probes `rag-service` live but still returns static component latencies/uptimes for other services; should probe `/actuator/health` across all 10 microservices.
2. **Gateway Blocking of `/internal/**` and `/mcp/**`:** Currently returns SPA `index.html` (`HTTP 200`, no data leaked; `/api/internal/**` returns `404`). Consider returning explicit `HTTP 403`/`404` for `/internal/**` and `/mcp/**`.
3. **RAG Markdown Rendering:** Search snippets in `/citizen/knowledge` and `/admin/knowledge` display raw markdown syntax (`**`, `##`, backticks).
4. **Citizen Address Persistence:** `CitizenProfile.jsx` persists `fullName`, `dateOfBirth`, and `phone` to PostgreSQL `citizen_profiles`, while street/city/state/PIN still save to the per-user browser cache; wire `POST /api/citizen/addresses` for full cross-device address persistence.

### Not Implemented Yet
- Dedicated React UI pages for Admin User/Role/Status management and Security Audit Logs (APIs exist and pass RBAC).
- Service-specific Operator queue / claim / manual verification workflow.
- Direct REST list endpoints for Aadhaar/PAN/Voter ID services (currently MCP JSON-RPC servers).

---

## G. Commands to Reproduce

```powershell
# 1. Start the application (loads backend-spring/.env for configured DB)
.\start-all.ps1

# 2. Rebuild modified modules if needed
Push-Location backend-spring
mvn -pl orchestrator-service,admin-service -am package -DskipTests
Pop-Location

# 3. Verify frontend production build
Push-Location frontend
npm run build
Pop-Location
```

## H. Recommended Git Commit Message

```text
fix(qa): resolve SSE 500, profile leakage, ID collisions, and fake admin metrics

- Return SseEmitter directly from OrchestratorController.streamEvents() to fix HTTP 500
- Append random UUID suffix in IdGenerator.genRequestId() to prevent restart collisions
- Scope citizen profile cache per user and persist via PUT /api/citizen/profile
- Remove hardcoded baseline offsets from AdminController dashboard/agent/tool metrics
- Guard Workspace orchestration when profile is missing and add SSE error handling
- Fix Applications detail heading, status badge, and department label for Module 2 DTOs
- Add comprehensive manual QA audit report in docs/QA_MANUAL_TEST_REPORT.md
```
