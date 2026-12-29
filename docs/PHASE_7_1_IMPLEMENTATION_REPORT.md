# SAMANVAY AI — Phase 7.1 Implementation Report

**Module:** 7.1 — Citizen Notifications & Additional-Info Response
**Date:** 2026-12-29
**Status:** **Implemented & Verified Locally** (not yet committed/pushed; CI workflow updated to apply `V4` and run `Phase71NotificationsPostgresIntegrationTests`).

---

## 1. Files Changed / Added

### Database Migration
- `backend-spring/orchestrator-service/src/main/resources/db/migration/V4__notifications.sql` (new, idempotent; `V1`–`V3` untouched)

### Backend
- `backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/NotificationDtos.java` (new — SSE-ready `NotificationDto` and `NotificationPageResponse`)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java` (applies `V4__notifications.sql`)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/NotificationRepository.java` (new — transactional `insertInTransaction`, owner-scoped pagination/counts, idempotent `markRead`)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/NotificationController.java` (new — `GET /api/notifications`, `POST /api/notifications/{id}/read`, strictly `CITIZEN`-scoped)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/OperatorTransactionalService.java` (added `AFTER_NOTIFICATION_INSERT` failure stage, `ar.version` in locked row, safe citizen notification insert inside the **same JDBC connection/transaction** on `ADDITIONAL_INFO_REQUIRED`, `APPROVED`, `REJECTED`)
- `backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/DomainApiController.java` (`GET /api/applications/{id}` now includes safe `additionalInfoRequest` and `assignedOperatorId` without internal remarks)
- `backend-spring/api-gateway/src/main/resources/application.yml` (routed `/api/notifications,/api/notifications/**` to `orchestrator-service`)

### Tests & CI
- `backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/domain/Phase71NotificationsPostgresIntegrationTests.java` (new — 3 comprehensive integration tests)
- `.github/workflows/postgres-integration-tests.yml` (applies `V4__notifications.sql` and runs both `OperatorCycle5PostgresIntegrationTests` and `Phase71NotificationsPostgresIntegrationTests` with skipped-test assertions)

### Frontend
- `frontend/src/services/api.js` (`getNotifications` with `AbortSignal`, `markNotificationRead`)
- `frontend/src/components/NotificationBell.jsx` (new — 30s polling while visible, pauses on `visibilitychange` hidden, aborts on unmount/logout, no overlapping requests, unread badge, mark-as-read, navigate to `/citizen/applications/:id`)
- `frontend/src/components/CitizenNavbar.jsx` (renders `<NotificationBell />` for authenticated citizens)
- `frontend/src/pages/Applications.jsx` (prominent `Additional Information Required` action card with inline response form wired to `POST /api/applications/{id}/respond-info`)

---

## 2. Migration Details (`V4__notifications.sql`)
- Table `notifications`: `id`, `user_id` (FK → `user_accounts`, `ON DELETE CASCADE`), `application_id` (FK → `application_records`, `ON DELETE CASCADE`), `service_code` (`CHECK IN ('AADHAAR','PAN','VOTER_ID')`), `notification_type` (`CHECK IN ('ADDITIONAL_INFO_REQUIRED','APPROVED','REJECTED')`), `message`, `idempotency_key` (`UNIQUE`), `created_at`, `read_at` (nullable).
- Indexes: `idx_notifications_user_created`, `idx_notifications_user_unread` (partial `WHERE read_at IS NULL`), `idx_notifications_application`.

---

## 3. API Contracts
- **`GET /api/notifications?page=0&size=20&unreadOnly=false`**: `CITIZEN` only (`401` unauthenticated, `403` non-citizen). Deterministic ordering `created_at DESC, id DESC`, max `size=50`, single aggregate count query (no N+1).
- **`POST /api/notifications/{id}/read`**: `CITIZEN` only. Idempotent (`SET read_at = COALESCE(read_at, NOW())`). Returns `404` for nonexistent or cross-citizen IDs (does not disclose existence).
- **`POST /api/applications/{id}/respond-info`**: Reused existing endpoint (`ADDITIONAL_INFO_REQUIRED → UNDER_VERIFICATION`, owner-only, preserves `assigned_operator_id`).

---

## 4. Transaction & Security Design
- Notification insertion executes on the **same JDBC `Connection`** inside `OperatorTransactionalService.executeOperatorTransition()`, preserving Cycle 6's canonical lock order (`application_records → user_accounts → operator_service_assignments`).
- Deterministic idempotency key: `applicationId + ":" + targetStatus + ":" + version` with `ON CONFLICT (idempotency_key) DO NOTHING`.
- `internal_remarks`, raw Aadhaar/PAN/Voter numbers, and admin-only metadata are **never** included in notification messages or DTOs.

---

## 5. Actual Verification Results

### Automated PostgreSQL Integration Tests (`REQUIRE_POSTGRES_IT=true` against `127.0.0.1:5433/samanvay_qa`)
- Command: `mvn -o -pl orchestrator-service -am test "-Dtest=OperatorCycle5PostgresIntegrationTests,Phase71NotificationsPostgresIntegrationTests" "-Dsurefire.failIfNoSpecifiedTests=false"`
- **`OperatorCycle5PostgresIntegrationTests`:** `Tests run: 10, Failures: 0, Errors: 0, Skipped: 0` (`64.14 s`)
- **`Phase71NotificationsPostgresIntegrationTests`:** `Tests run: 3, Failures: 0, Errors: 0, Skipped: 0` (`20.33 s`)
  - Covers `ADDITIONAL_INFO_REQUIRED` / `APPROVED` / `REJECTED` creation, internal remark non-leakage, cross-citizen read/mark-read rejection, idempotent mark-read, pagination + `unreadCount`, citizen response preserving `assigned_operator_id`, multi-service `PARTIALLY_COMPLETED`, `idempotency_key` deduplication, and full rollback on `AFTER_NOTIFICATION_INSERT`.
- **Total:** `Tests run: 13, Failures: 0, Errors: 0, Skipped: 0` (`BUILD SUCCESS`).

### Builds
- **Frontend:** `npm run build` → `vite build` **`EXIT 0`** (1,925 modules, `6.50 s`).
- **Backend JARs:** `mvn -o -pl orchestrator-service,api-gateway -am package -DskipTests -q` → **`EXIT 0`**.

### Live API Security Checks (via Gateway `:3001`)
- `Operator GET /api/notifications` → **`HTTP 403`**
- `Citizen A GET /api/notifications` → **`unread=1`, `leakedSecret=False`**
- `Citizen B POST /api/notifications/{citA_id}/read` → **`HTTP 404`**

### End-to-End Browser Verification (`http://localhost:5173`) — ALL PASS
- Citizen A (`aarav.s.demo@samanvay.ai`): Bell badge showed `1`, dropdown showed `AADHAAR` `ADDITIONAL_INFO_REQUIRED` message with no `SECRET-E2E-INTERNAL`, clicking marked read (`200`) and opened `/citizen/applications/APP-2ED4E558`.
- Citizen A submitted response → status updated to **`UNDER_VERIFICATION`** (55%), confirmation card shown, unread badge cleared (`0`).
- Operator (`operator.qa@samanvay.local`): `/admin/queue` showed `APP-2ED4E558` in **`UNDER_VERIFICATION`** with `Operations Officer` (`OPR-2026-0001`) preserved and full history visible.
- Zero console errors; all HTTP calls returned `200`.

---

## 6. Known Limitations & Remaining Production Blockers
- Notification delivery currently uses 30s visible-tab polling (scoped SSE is deferred to **Module 7.5**).
- Remote GitHub Actions run for `V4` + `Phase71NotificationsPostgresIntegrationTests` will execute once changes are pushed.
- Remaining production blockers are tracked in [PRODUCTION_READINESS_ROADMAP.md](PRODUCTION_READINESS_ROADMAP.md) (secret manager, HTTPS/`COOKIE_SECURE=true`, restricted CORS, backups/PITR, HA, centralized observability, JWT signing-key rotation, distributed rate limiting).
