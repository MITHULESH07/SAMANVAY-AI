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
1. **Admin Landing Redirect for Operators:** Operators logging into `/admin/login` currently land on `/admin` (which calls `/api/admin/rag` & `/api/admin/planner`, returning expected `403` for operator role). Consider auto-redirecting `OPERATOR`-only users to `/admin/queue`.
2. **Production Secrets & TLS:** Configure real `JWT_SECRET`, `INTERNAL_SERVICE_TOKEN`, `COOKIE_SECURE=true`, restricted `CORS_ALLOWED_ORIGINS`, and managed PostgreSQL credentials before any production deployment.
3. **ChromaDB Latency:** Local ChromaDB sidecar responded with `HTTP 200` at `1528ms`, correctly flagged as `DEGRADED` (>1500ms threshold) by the new live health probe.
