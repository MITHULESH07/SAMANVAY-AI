# SAMANVAY AI — Operator Assignment & Manual Verification Workflow

## Authorization Model

SAMANVAY AI strictly separates **platform roles** (`CITIZEN`, `OPERATOR`, `ADMIN`) from **government service authorization**.

- An `OPERATOR` does **not** automatically have access to Aadhaar, PAN, or Voter ID applications.
- A platform `ADMIN` grants explicit, revocable rows in `operator_service_assignments` (`V3__operator_assignments_and_address_primary.sql`).
- One operator can be assigned to multiple services; multiple operators can share the same service.
- Duplicate active assignments for the same `(operator_id, service_code)` are blocked by a PostgreSQL partial unique index (`HTTP 409`).

## Service-Level Permissions

| Permission | Required For |
|------------|-------------|
| `VIEW_APPLICATIONS` | Listing and inspecting applications for the assigned service |
| `VERIFY_DOCUMENTS` | `prepare`, `start-verification` (or `UPDATE_STATUS`) |
| `UPDATE_STATUS` | `prepare`, `record-submission`, `start-verification` |
| `REQUEST_INFORMATION` | `request-info` |
| `APPROVE_APPLICATION` | `approve` |
| `REJECT_APPLICATION` | `reject` |

## Exact Application Lifecycle

SAMANVAY AI **never** automatically submits applications to government portals or fabricates approvals.

```text
DRAFT
  │  POST /api/operator/applications/{id}/prepare
  ▼
READY_FOR_SUBMISSION
  │  POST /api/operator/applications/{id}/record-submission
  │  (requires confirmedExternalSubmission=true + reference or evidence)
  ▼
SUBMITTED
  │  POST /api/operator/applications/{id}/start-verification
  ▼
UNDER_VERIFICATION ◄──────────────────────────┐
  │            │                              │
  │            │ request-info                 │ citizen respond-info
  │            ▼                              │ (POST /api/applications/{id}/respond-info)
  │     ADDITIONAL_INFO_REQUIRED ─────────────┘
  │
  ├──► POST /api/operator/applications/{id}/approve  ──► APPROVED (terminal)
  └──► POST /api/operator/applications/{id}/reject   ──► REJECTED (terminal)
```

### Strict Rules Enforced at the Backend
1. **No shortcut from `DRAFT` to `SUBMITTED` or `UNDER_VERIFICATION`:** Calling `start-verification` on a `DRAFT` or `READY_FOR_SUBMISSION` application returns **`HTTP 409 INVALID_TRANSITION`**.
2. **Explicit external submission confirmation:** `record-submission` requires `confirmedExternalSubmission: true` AND either `externalPortalReference` or submission evidence `remarks`.
3. **Strict claim ownership (NO silent admin bypass):**
   - When an application is unclaimed (`assigned_operator_id IS NULL`), the first eligible actor acquires the claim atomically inside the same PostgreSQL transaction (`SELECT ... FOR UPDATE`).
   - If another operator already owns the claim, **any** actor (including `ADMIN`) receives **`HTTP 409 ALREADY_CLAIMED`** and an `OPERATOR_CLAIM_CONFLICT` audit record is persisted.
   - To take over or reassign an application, an `ADMIN` must explicitly call `POST /api/admin/applications/{id}/reassign` with a required `reason`. This atomically updates ownership and records previous owner, new owner, admin ID, timestamp, and reason in both `application_status_history` and `audit_logs`.
4. **Citizen response preserves ownership:** `POST /api/applications/{id}/respond-info` is strictly owner-only, moves `ADDITIONAL_INFO_REQUIRED → UNDER_VERIFICATION`, and leaves `assigned_operator_id` unchanged.
5. **Single-connection transactional consistency:** `OperatorTransactionalService` runs row-locking, claim verification/acquisition, transition validation, `application_records` update, `service_operations` update, parent `service_requests` status aggregation, `application_status_history` insert, `application_execution_events` insert, and `audit_logs` insert on **one PostgreSQL connection**. If any step fails (including invalid transition or DB error), the entire transaction rolls back — leaving zero dangling claims or unrecorded status changes.
6. **Parent request status aggregation:** Derived strictly from child `service_operations`. Approving one service (e.g. `AADHAAR`) while `PAN`/`VOTER_ID` remain open sets the parent request to **`PARTIALLY_COMPLETED`** (never `COMPLETED`).

## Portal Login Redirects
- `OPERATOR`-only users redirect automatically from `/admin/login` to **`/admin/queue`**.
- `ADMIN` users continue to redirect to **`/admin`**.
