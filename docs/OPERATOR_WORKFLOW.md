# SAMANVAY AI — Operator Assignment & Manual Verification Workflow

## Overview

SAMANVAY AI separates **platform roles** (`CITIZEN`, `OPERATOR`, `ADMIN`) from **government service authorization**.

An `OPERATOR` does **not** automatically have access to Aadhaar, PAN, or Voter ID applications. Instead, a platform `ADMIN` grants explicit, revocable rows in `operator_service_assignments` (`V3__operator_assignments_and_address_primary.sql`).

- One operator can be assigned to multiple services (e.g., `AADHAAR` + `PAN`).
- Multiple operators can be assigned to the same service.
- Duplicate **active** assignments for the same `(operator_id, service_code)` are prevented by a PostgreSQL partial unique index.

## Permissions

| Permission | Description |
|------------|-------------|
| `VIEW_APPLICATIONS` | View queue and detail for the assigned service |
| `VERIFY_DOCUMENTS` | Claim and begin manual verification |
| `UPDATE_STATUS` | Advance eligible status transitions |
| `REQUEST_INFORMATION` | Move application to `ADDITIONAL_INFO_REQUIRED` with instructions |
| `APPROVE_APPLICATION` | Record an external portal approval (requires external ref or remarks) |
| `REJECT_APPLICATION` | Record an external portal rejection (requires rejection reason) |

## Manual Verification Lifecycle

SAMANVAY AI **never** automatically submits applications to live government portals or fabricates government approvals.

1. Citizen creates a parent `ServiceRequest` containing one or more independent `ServiceOperation`s (`AADHAAR`, `PAN`, `VOTER_ID`), each initialized with its own `DRAFT` `ApplicationRecord`.
2. Authorized operator opens **`/admin/queue`**, sees **only** applications for their assigned services, and clicks **Start Verification** (atomic claim prevents conflicting simultaneous claims).
3. If details or proofs are missing, the operator clicks **Request Info** with a clear message. The application moves to `ADDITIONAL_INFO_REQUIRED`.
4. The citizen responds via `POST /api/applications/{id}/respond-info`, returning the application to `UNDER_VERIFICATION`.
5. After performing verification manually on the official government portal, the operator clicks:
   - **Record Approval** (requires `externalPortalReference` or `remarks`), OR
   - **Record Rejection** (requires `reason`).
6. Every transition writes an immutable record to `application_status_history` and `audit_logs`, and recalculates the parent `service_requests.overall_status`:
   - Approving `AADHAAR` while `PAN`/`VOTER_ID` remain open sets the parent request to **`PARTIALLY_COMPLETED`** (never `COMPLETED`).
   - Only when **all** child operations are approved does the parent request become **`COMPLETED`**.

## Admin Management UI

- **`/admin/assignments`**: View all `OPERATOR` accounts, assign `AADHAAR` / `PAN` / `VOTER_ID`, toggle permissions, deactivate or reactivate assignments.
- **`/admin/users`**: Search users by name/email/phone, filter by role, enable/disable accounts (no password hashes or refresh tokens exposed).
- **`/admin/audit-logs`**: Read-only trail of authentication events, assignment updates, operator actions, and unauthorized access attempts.
