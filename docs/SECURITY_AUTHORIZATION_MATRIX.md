# SAMANVAY AI — Security & Authorization Matrix

## Canonical Lock Acquisition Order (Deadlock Prevention)

All transactional authorization and mutation paths follow a strict global lock order:

1. `application_records` (`FOR UPDATE OF ar`) — application lifecycle & reassignment mutations only
2. `user_accounts` (`FOR UPDATE`, ordered lexicographically by `citizen_id ASC` when locking multiple users)
3. `operator_service_assignments` (`FOR UPDATE`)

This guarantees that `setUserRoles()`, `updateAccountStatus()`, `updateAssignment()`, `executeOperatorTransition()`, and `executeAdminReassign()` strictly serialize without TOCTOU races or AB/BA deadlocks.

## Operator Endpoint Permission Matrix

Platform roles (`CITIZEN`, `OPERATOR`, `ADMIN`) remain strictly separate from service-specific assignments (`AADHAAR`, `PAN`, `VOTER_ID`).

| Endpoint | Platform Role | Active Service Assignment | Permission Semantics | Claim Ownership |
|----------|---------------|---------------------------|---------------------|-----------------|
| `GET /api/operator/services` | `OPERATOR` or `ADMIN` | Listed | N/A | N/A |
| `GET /api/operator/applications` | `OPERATOR` or `ADMIN` | Required (filters queue; `403` on unassigned `serviceCode`) | `VIEW_APPLICATIONS` | N/A |
| `GET /api/operator/applications/{id}` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | `VIEW_APPLICATIONS` | N/A |
| `POST .../prepare` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ANY** of `VERIFY_DOCUMENTS`, `UPDATE_STATUS` | Unclaimed or Caller |
| `POST .../record-submission` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ALL** (`UPDATE_STATUS`) + `confirmedExternalSubmission=true` + ref/remarks | Unclaimed or Caller |
| `POST .../start-verification` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ANY** of `VERIFY_DOCUMENTS`, `UPDATE_STATUS` | Unclaimed or Caller |
| `POST .../request-info` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ALL** (`REQUEST_INFORMATION`) + message | Unclaimed or Caller |
| `POST .../approve` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ALL** (`APPROVE_APPLICATION`) + external ref or remarks | Unclaimed or Caller |
| `POST .../reject` | `OPERATOR` or `ADMIN` | Required for `OPERATOR` | **ALL** (`REJECT_APPLICATION`) + reason | Unclaimed or Caller |
| `POST /api/admin/applications/{id}/reassign` | Active `ADMIN` only | Target must hold active assignment + `VIEW_APPLICATIONS` (unless unassign or admin self-takeover) | `ADMIN` + required `reason` | Audited override |
| `POST /api/applications/{id}/respond-info` | Owning `CITIZEN` | N/A | Owner of `service_requests.citizen_id` | Preserves `assigned_operator_id` |

### Why `ANY` for `prepare` / `start-verification`?
Both document-verification officers (`VERIFY_DOCUMENTS`) and status-progression officers (`UPDATE_STATUS`) are authorized to prepare a draft or begin manual portal verification. Destructive/consequential actions (`record-submission`, `request-info`, `approve`, `reject`) strictly require their single dedicated permission.

### Administrator Claim Policy
- **NO silent admin bypass:** An `ADMIN` calling an operator mutation endpoint on an application claimed by another operator receives **`HTTP 409 ALREADY_CLAIMED`** and logs `OPERATOR_CLAIM_CONFLICT`.
- To intervene, an `ADMIN` must explicitly call `POST /api/admin/applications/{id}/reassign` with a non-blank `reason`.
