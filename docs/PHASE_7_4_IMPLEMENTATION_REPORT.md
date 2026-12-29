# SAMANVAY AI — Phase 7.4 Implementation Report

**Module:** Phase 7.4 — Admin Reassignment & SLA Analytics  
**Date:** 2026-12-30  
**Environment:** Isolated local PostgreSQL 18 (`127.0.0.1:5439/samanvay_qa`), `orchestrator-service`, `api-gateway`, React 19 + Vite frontend. Production Supabase and `backend-spring/.env` were untouched.

---

## 1. Architecture Reused

Phase 7.4 extends the existing architecture without duplicating authorization or transaction logic:
- Reuses **`OperatorTransactionalService.executeAdminReassign()`** for all application claim reassignments (canonical lexicographical `user_accounts` locking, in-transaction `ADMIN` + target `OPERATOR` / `ACTIVE` / assignment / `VIEW_APPLICATIONS` validation, atomic history/event/audit writes).
- Reuses **`application_records`**, **`application_status_history`**, **`operator_service_assignments`**, and **`audit_logs`**.
- Reuses Module 1 JWT-derived `AuthPrincipal` (`ADMIN`-only access on all Phase 7.4 endpoints).

---

## 2. Database Migration (`V7__sla_policies.sql`)

- **File:** [V7__sla_policies.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V7__sla_policies.sql) (registered in [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java); `V1`–`V6` untouched).
- Creates `sla_policies` (`service_code`, `stage`, `target_hours`, `warning_threshold_pct`, `pause_on_additional_info`, `active`, `updated_by`, timestamps, `UNIQUE(service_code, stage)`).
- Seeds 9 idempotent operational development defaults across `AADHAAR` (24/48/72h), `PAN` (24/72/96h), and `VOTER_ID` (24/72/96h). Explicitly documented as **SAMANVAY internal operational targets**, NOT official government processing timelines.
- Adds indexes: `idx_sla_policies_active`, `idx_app_records_operator_status`, `idx_app_status_history_status_time`.

---

## 3. Files Added / Modified

### Backend
- [V7__sla_policies.sql](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/resources/db/migration/V7__sla_policies.sql)
- [SlaDtos.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/samanvay-common/src/main/java/ai/samanvay/common/domain/SlaDtos.java)
- [SlaAnalyticsService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/SlaAnalyticsService.java) — injectable `Clock`, batched history loading (zero N+1), `DRAFT` exclusion, `ADDITIONAL_INFO_REQUIRED` pause/resume calculation, policy CRUD, eligible operators, reassignment history.
- [SlaAndReassignmentController.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/domain/SlaAndReassignmentController.java) — `ADMIN`-only REST APIs.
- [SamanvayDatabaseService.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/main/java/ai/samanvay/orchestrator/data/SamanvayDatabaseService.java) (registered `V7`).
- [application.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/api-gateway/src/main/resources/application.yml) (routed `/api/admin/analytics/sla` and `/api/admin/sla/**` to `orchestrator-service`).

### Frontend
- [adminApi.js](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/services/adminApi.js) — added `getEligibleOperators`, `getReassignmentHistory`, `getAdminSlaAnalytics`, `getAdminSlaPolicies`, `upsertAdminSlaPolicy`.
- [ReassignApplicationModal.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/ReassignApplicationModal.jsx) — modal showing app ref, service, status, current operator, live eligible operators dropdown, mandatory reason (min 5 chars), duplicate-submit guard, reassignment history.
- [OperatorQueue.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/admin/OperatorQueue.jsx) — added `ADMIN`-only **Reassign** button wired to `<ReassignApplicationModal />`.
- [SlaAnalyticsPanel.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/components/SlaAnalyticsPanel.jsx) — KPI strip, service/date filters, average durations, service breakdown table, operator workload table, at-risk & overdue lists linking to `/admin/queue`.
- [Dashboard.jsx](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/frontend/src/pages/admin/Dashboard.jsx) — embedded `<SlaAnalyticsPanel />`.

### Tests & CI
- [Phase74ReassignmentAndSlaTests.java](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/backend-spring/orchestrator-service/src/test/java/ai/samanvay/orchestrator/domain/Phase74ReassignmentAndSlaTests.java)
- [postgres-integration-tests.yml](file:///c:/Users/mithu/OneDrive/Documents/Samanvay%20AI/.github/workflows/postgres-integration-tests.yml) (applies `V7`, executes all 5 suites with zero-skipped assertions).

---

## 4. APIs Implemented (Strictly `ADMIN`-Only)

| Method | Path | Description |
|---|---|---|
| `GET` | `/api/admin/applications/{applicationId}/eligible-operators` | Returns `ACTIVE` users with `OPERATOR` role, active assignment for the app's service, `VIEW_APPLICATIONS` permission, and live active workload count. |
| `GET` | `/api/admin/applications/{applicationId}/reassignment-history` | Returns `ADMIN_CLAIM_OVERRIDE` records (previous/new operator, admin actor, reason, timestamp). |
| `POST` | `/api/admin/applications/{applicationId}/reassign` | *(Existing Module 3 endpoint reused)* — delegates to `OperatorTransactionalService.executeAdminReassign()`. |
| `GET` | `/api/admin/analytics/sla?serviceCode=&fromDate=&toDate=&page=0&size=20` | Live batched SQL SLA analytics excluding `DRAFT`/`READY_FOR_SUBMISSION` and pausing on `ADDITIONAL_INFO_REQUIRED`. |
| `GET` | `/api/admin/sla/policies` | Lists configured operational SLA policies. |
| `PUT` | `/api/admin/sla/policies` | Upserts an SLA policy (validated & audited in `audit_logs`). |

---

## 5. Hardening Pass (Post-`6c03fff`)

1. **Stage-Specific SLA Calculations:** Added `SlaAnalyticsService.calculateStageHours()` computing exact cumulative hours spent in `SUBMITTED`, `UNDER_VERIFICATION`, `ADDITIONAL_INFO_REQUIRED`, and `PLATFORM_TOTAL` across repeated transitions and multiple pauses, plus explicit `POLICY_INACTIVE` handling when `active = false`.
2. **Scalable Scoped History Queries:** Replaced full-table `application_status_history` scan in `loadApplicationSnapshots()` with application-first filtering followed by chunked `WHERE application_id = ANY(?)` batches (500 IDs/chunk, zero N+1, immediate short-circuit when 0 apps match).
3. **Strict Date & Service Validation:** Malformed ISO dates (`YYYY-MM-DD`), `fromDate > toDate`, date ranges `> 366` days, and invalid `serviceCode` values now return **`HTTP 400`** instead of silently becoming `null`. UTC boundaries (`00:00:00Z`–`23:59:59Z`) apply to `application_records.created_at`.
4. **Transactional SLA Policy Updates:** `upsertPolicy()` now writes `sla_policies` and `audit_logs` on the **same PostgreSQL connection/transaction**, verified via injected `SlaFailureStage.AFTER_POLICY_AUDIT` rollback test.
5. **Strengthened Reassignment & SLA Tests:** Added deterministic repeated-transition / multi-pause / inactive-policy tests, strict date validation tests, policy rollback test, and negative reassignment auth tests (non-admin `403`, missing app `404`, non-operator target `400`, missing `VIEW_APPLICATIONS` `403`).

---

## 6. Final Analytics Correction (Post-`5c776f3`)

1. **Stage-Specific SLA Integration:** Added `StageSlaBreakdownDto` (`stage`, `enteredCount`, `notEnteredCount`, `inactivePolicyCount`, `withinSlaCount`, `atRiskCount`, `overdueCount`) and `stageBreakdown` to `SlaAnalyticsResponse` for `SUBMITTED`, `UNDER_VERIFICATION`, and `ADDITIONAL_INFO_REQUIRED`, rendered in `SlaAnalyticsPanel.jsx`.
2. **Operator Workload Sorting Fix:** Fixed the double-`.reversed()` comparator bug in `SlaAnalyticsService.sortOperatorWorkload()` to sort deterministically by `overdue DESC → active DESC → operatorName ASC → operatorId ASC`.
3. **Bounded Retrieval:** Added `LIMIT 10000` cap to `loadApplicationSnapshots()` alongside chunked `ANY(?)` history lookup (500 IDs/chunk).

## 7. Reliability Pass — Missing History & Truncation Semantics (Post-`1b9821c`)

1. **Missing Status-History Fix:** Added `calculateStageHoursOrNull()` returning `null` when no authoritative history event exists for a stage (falling back to `submittedAt` ONLY while the application is still in `SUBMITTED`). `evaluateApplication()` now returns **`MISSING_TIMESTAMP`** (never `0.0` / `WITHIN_SLA`) and `StageSlaBreakdownDto` exposes `missingTimestampCount`.
2. **Transparent 10,000-Application Limit:** `loadApplicationSnapshots()` executes an exact SQL `SELECT COUNT(*)` with identical filters plus deterministic `ORDER BY a.created_at DESC, a.id DESC LIMIT 10000`. `SlaAnalyticsResponse` exposes `datasetTruncated`, `processedApplicationCount`, and `totalMatchingApplicationCount`. `SlaAnalyticsPanel.jsx` renders an amber partial-analytics warning banner when truncated and a `Missing Data` column in **Stage-Wise SLA Breakdown**.

## 8. Exact Test & Build Results

### PostgreSQL Integration & Unit Tests (`REQUIRE_POSTGRES_IT=true` on `127.0.0.1:5439/samanvay_qa`)
| Suite | Tests | Failures | Errors | Skipped |
|---|---:|---:|---:|---:|
| `OperatorCycle5PostgresIntegrationTests` | 10 | 0 | 0 | 0 |
| `Phase71NotificationsPostgresIntegrationTests` | 3 | 0 | 0 | 0 |
| `Phase72DocumentVaultPostgresIntegrationTests` | 9 | 0 | 0 | 0 |
| `Phase73WorkflowBridgePostgresIntegrationTests` | 4 | 0 | 0 | 0 |
| `Phase74ReassignmentAndSlaTests` | 6 | 0 | 0 | 0 |
| **Total** | **32** | **0** | **0** | **0** |

**Result:** `BUILD SUCCESS` (`53.749 s`, `EXIT 0`).

### Frontend Production Build
- `npm run build` (`vite build`): **EXIT 0** (`1,929` modules, `2.42s`).

---

## 6. Known Limitations & Remaining Work

- **Not Run in This Pass:** Live browser E2E click-through against the rebuilt stack was not executed in this turn (all UI components verified via Vite production build; backend verified via real PostgreSQL integration tests).
- **CI Pending Push:** Remote GitHub Actions (`postgres-integration-tests.yml`) will execute all 5 suites after commit & push.
- **Scale Optimization Note:** `SlaAnalyticsService.loadApplicationSnapshots()` currently loads matching applications plus a single batched `application_status_history` query (zero N+1); for very large multi-million-row datasets, move aggregation to SQL materialized views/CTEs.
- **Remaining Phase 7 Module:** **7.5** (Scoped Real-Time SSE).
