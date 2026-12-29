# SAMANVAY AI — Phase 7.5 Implementation Report

**Module:** Phase 7.5 — Secure Scoped Real-Time SSE  
**Date:** 2026-12-30  
**Baseline Commit:** `7474799e0aebcda22907a2d4fa67295feec7d053`  
**Environment:** Isolated local PostgreSQL 18 (`127.0.0.1:5439/samanvay_qa`, stopped after test run). Production Supabase and `backend-spring/.env` were untouched.

---

## 1. Architecture Summary

Phase 7.5 implements secure, authorization-scoped Server-Sent Events (SSE) using **PostgreSQL (`application_execution_events` and `notifications`) as the authoritative event source of truth** — zero unbounded in-memory event bus, zero open database transactions across stream lifetime, and safe for multi-instance deployments.

- **Authentication:** Strictly **`Authorization: Bearer <JWT>`** via `CitizenJwtFilter`. **Zero** JWT access/refresh tokens in URL query parameters.
- **Browser Transport:** **`fetch()` + `ReadableStream` + `AbortController`** (`frontend/src/services/sseClient.js`), sending `Authorization: Bearer` and `Last-Event-ID` headers, with single-flight token refresh and bounded exponential backoff + jitter.
- **Delivery Semantics:** Reconnectable **at-least-once** delivery with deterministic `(occurred_at ASC, id ASC)` cursor replay and client-side deduplication by event `id`. Does **not** claim guaranteed exactly-once delivery.

---

## 2. Database Migration (`V8__sse_event_cursor_indexes.sql`)

- **File:** [V8__sse_event_cursor_indexes.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V8__sse_event_cursor_indexes.sql) (registered in [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java); `V1`–`V7` untouched).
- Adds indexes:
  - `idx_exec_events_cursor ON application_execution_events (occurred_at ASC, id ASC)`
  - `idx_notifications_user_cursor ON notifications (user_id, created_at ASC, id ASC)`

---

## 3. Files Added / Modified

### Backend
- [V8__sse_event_cursor_indexes.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V8__sse_event_cursor_indexes.sql)
- [SseEventDto.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/SseEventDto.java) — minimal payload (`id`, `eventType`, `resourceId`, `resourceType`, `serviceCode`, `occurredAt`, `summary`). Zero raw IDs, tokens, internal remarks, or document bytes.
- [ScopedSseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/sse/ScopedSseService.java) — bounded concurrent connections (`maxConnections=200`), heartbeats (`15s`), continuous revalidation on every poll tick (`2s`), cursor replay (`Last-Event-ID`, 24h max replay window with `cursor-reset`), graceful `@PreDestroy` shutdown.
- [ScopedSseController.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/sse/ScopedSseController.java) — `GET /api/events/citizen`, `/api/events/operator`, `/api/events/admin`.
- [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java) (registered `V8`).
- [application.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/api-gateway/src/main/resources/application.yml) (routed `/api/events/**` to `orchestrator-service`).

### Frontend
- [sseClient.js](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/services/sseClient.js) — reusable `fetch()`-based SSE client.
- [NotificationBell.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/NotificationBell.jsx) — connects to `/api/events/citizen`; automatically falls back to 30s polling **only** when SSE is disconnected/unavailable.
- [OperatorQueue.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/admin/OperatorQueue.jsx) — live refresh on `/events/operator` (or `/events/admin` for admins).
- [SlaAnalyticsPanel.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/SlaAnalyticsPanel.jsx) — live refresh on `/events/admin`.

### Tests & CI
- [Phase75ScopedSsePostgresIntegrationTests.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/sse/Phase75ScopedSsePostgresIntegrationTests.java)
- [postgres-integration-tests.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/.github/workflows/postgres-integration-tests.yml) (applies `V8`, runs all 6 suites with zero-skipped assertions).

---

## 4. Security & Revocation Strategy

On **each completed poll tick** (target `pollIntervalMs = 2000`; actual latency depends on worker-pool capacity and DB latency — NOT a hard fixed SLA under database saturation):
1. Checks JWT expiration (`expiresAtEpochSeconds()`). Expired → emits `auth-expired` and closes emitter.
2. Re-queries `user_accounts.account_status` (`ACTIVE`) and live `user_roles`.
3. For `OPERATOR`: re-queries active `operator_service_assignments` with `VIEW_APPLICATIONS` permission, filters strictly to authorized `service_code`s, and excludes applications claimed by other operators (except `ADMIN_CLAIM_OVERRIDE` reassignment events).
4. Disabled account, revoked role, or empty active assignment → emits `auth-revoked` and closes stream immediately.

---

## 5. Exact Test & Build Results (Post-Hardening)

### PostgreSQL Integration & Unit Tests (`REQUIRE_POSTGRES_IT=true` on `127.0.0.1:5439/samanvay_qa`)
| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `OperatorCycle5PostgresIntegrationTests` | 10 | 0 | 0 | 0 |
| `Phase71NotificationsPostgresIntegrationTests` | 3 | 0 | 0 | 0 |
| `Phase72DocumentVaultPostgresIntegrationTests` | 9 | 0 | 0 | 0 |
| `Phase73WorkflowBridgePostgresIntegrationTests` | 4 | 0 | 0 | 0 |
| `Phase74ReassignmentAndSlaTests` | 6 | 0 | 0 | 0 |
| `Phase75ScopedSsePostgresIntegrationTests` | 5 | 0 | 0 | 0 |
| **Total** | **37** | **0** | **0** | **0** |

### Frontend Production Build
- `npm run build` (`vite build`): **EXIT 0** (`1,930` modules, `2.12s`).

---

## 6. Known Limitations

- **Browser E2E Not Run in This Turn:** Live browser verification of SSE reconnect/fallback across citizen/operator/admin tabs was not run (stack was stopped prior to this task; backend authorization/replay/revocation verified via real PostgreSQL integration tests and frontend via Vite production build).
- **CI Pending Push:** Remote GitHub Actions (`postgres-integration-tests.yml`) will execute all 6 suites (35 tests) once committed and pushed.
- **Polling Overhead at High Scale:** Each active SSE stream polls PostgreSQL every 2s with a short read-only indexed query. For thousands of concurrent streams, consider PostgreSQL `LISTEN/NOTIFY` or a shared Redis Pub/Sub fanout layer.
- **Legacy Workspace SSE:** Existing `/api/orchestrate/{id}/events` query-param endpoint remains unchanged for backward compatibility; all new Phase 7.5 streams strictly require `Authorization: Bearer`.
