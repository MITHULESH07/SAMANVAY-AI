# SAMANVAY AI — API Documentation (Post-QA Remediation Module)

All protected routes are accessed via the API Gateway (`http://localhost:3001`) with `Authorization: Bearer <ACCESS_TOKEN>`.

## Security & Internal Route Restrictions
- `/internal/**`, `/mcp/**`, and non-health `/actuator/**` are blocked at the Gateway by `InternalPathBlockWebFilter` with explicit **`HTTP 403 Forbidden`** JSON responses.
- Client-supplied identity headers (`X-User-Id`, `X-User-Roles`, `X-Internal-Service-Token`) are stripped at the edge.

## 1. Citizen Profile & Addresses (P1)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/citizen/profile` | Authenticated | Load citizen profile from PostgreSQL |
| `PUT` | `/api/citizen/profile` | Authenticated (owner) | Update `fullName`, `dateOfBirth`, `phone` |
| `GET` | `/api/citizen/addresses` | Authenticated (owner) | List authenticated citizen's addresses (`isPrimary` first) |
| `POST` | `/api/citizen/addresses` | Authenticated (owner) | Create address; supports `isPrimary` (atomically unsets prior primary) |
| `PUT` | `/api/citizen/addresses/{addressId}` | Authenticated (owner) | Update owned address (`403` on cross-citizen attempt) |
| `DELETE` | `/api/citizen/addresses/{addressId}` | Authenticated (owner) | Delete owned address (`403` on cross-citizen attempt) |

## 2. Admin Operator Assignments (P2)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/admin/operators` | `ADMIN` | List all `OPERATOR` accounts with their assignments |
| `GET` | `/api/admin/assignments` | `ADMIN` | List assignments (optional `?operatorId=&serviceCode=&activeOnly=`) |
| `GET` | `/api/admin/assignments/operator/{operatorId}` | `ADMIN` | List assignments for one operator |
| `POST` | `/api/admin/assignments` | `ADMIN` | Create assignment (`409` if duplicate active assignment exists) |
| `PUT` | `/api/admin/assignments/{assignmentId}` | `ADMIN` | Update permissions or active status |
| `DELETE` | `/api/admin/assignments/{assignmentId}` | `ADMIN` | Deactivate assignment (soft deactivation) |

## 3. Operator Queue & Manual Verification (P2)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/operator/services` | `OPERATOR` / `ADMIN` | Return caller's active assigned services & permissions |
| `GET` | `/api/operator/applications` | `OPERATOR` / `ADMIN` | Filtered queue (`?serviceCode=&status=&search=&fromDate=&toDate=`). `403` if `serviceCode` is unassigned. |
| `GET` | `/api/operator/applications/{id}` | `OPERATOR` / `ADMIN` | Application detail + full history including internal remarks |
| `POST` | `/api/operator/applications/{id}/start-verification` | `OPERATOR` (`VERIFY_DOCUMENTS` or `UPDATE_STATUS`) / `ADMIN` | Atomic claim + move to `UNDER_VERIFICATION` |
| `POST` | `/api/operator/applications/{id}/request-info` | `OPERATOR` (`REQUEST_INFORMATION`) / `ADMIN` | Move to `ADDITIONAL_INFO_REQUIRED` with instructions |
| `POST` | `/api/operator/applications/{id}/approve` | `OPERATOR` (`APPROVE_APPLICATION`) / `ADMIN` | Record manual external approval (requires `externalPortalReference` or `remarks`) |
| `POST` | `/api/operator/applications/{id}/reject` | `OPERATOR` (`REJECT_APPLICATION`) / `ADMIN` | Record manual rejection (requires `reason`) |
| `POST` | `/api/applications/{id}/respond-info` | Owning `CITIZEN` | Provide requested info; moves application back to `UNDER_VERIFICATION` |

## 4. Service-Specific REST Endpoints (P3)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/aadhaar/applications` | Auth (owner / operator / admin) | List Aadhaar applications |
| `GET` | `/api/aadhaar/applications/{id}` | Auth (owner / operator / admin) | Get Aadhaar application detail |
| `GET` | `/api/pan/applications` | Auth (owner / operator / admin) | List PAN applications |
| `GET` | `/api/pan/applications/{id}` | Auth (owner / operator / admin) | Get PAN application detail |
| `GET` | `/api/voter/applications` & `/api/voter-id/applications` | Auth (owner / operator / admin) | List Voter ID applications |
| `GET` | `/api/voter/applications/{id}` & `/api/voter-id/applications/{id}` | Auth (owner / operator / admin) | Get Voter ID application detail |

## 5. Health Monitoring (P5)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/admin/health` | `OPERATOR` / `ADMIN` | Live actuator probe aggregator across all 12 services (2s timeout, 10s cache) |
| `GET` | `/actuator/health` | Public | Lightweight service health endpoint |

## 6. Citizen Notifications (Phase 7.1)

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/notifications?page=0&size=20&unreadOnly=false` | `CITIZEN` (owner-scoped) | Paginated notifications (`created_at DESC, id DESC`, max `size=50`) + `unreadCount`. Operators without `CITIZEN` role receive `403`. |
| `POST` | `/api/notifications/{id}/read` | `CITIZEN` (owner-scoped) | Idempotently sets `read_at = COALESCE(read_at, NOW())`. Returns `404` for nonexistent or cross-citizen IDs. |

## 7. AI Workspace to Structured Application Bridge (Phase 7.3)

All endpoints are strictly `CITIZEN`-only. Citizen identity is derived exclusively from the verified JWT principal (`401` if unauthenticated, `403` for non-citizen roles or cross-citizen workflow access).

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/workflows/{workflowId}/review` | `CITIZEN` (owner-scoped) | Loads the citizen's `workflow_states` plan, maps AI-proposed services through `TrustedServiceCatalog`, and returns backend-validated operations, required documents, eligibility notes, warnings, consent purposes, and any existing confirmation summary. |
| `PUT` | `/api/workflows/{workflowId}/selection` | `CITIZEN` (owner-scoped) | Validates and persists selected service subset / permitted request data prior to confirmation. Rejects unknown, unsupported, or duplicate services (`400`) and already-confirmed workflows (`409`). |
| `POST` | `/api/workflows/{workflowId}/confirm` | `CITIZEN` (owner-scoped) | Atomically creates 1 parent `service_requests` + N `service_operations` + N **`DRAFT`** `application_records` + N `consent_records` + initial history, execution events, and audit logs inside a single PostgreSQL transaction. Requires explicit `consentGranted: true` per selected service and a stable `idempotencyKey`. Replays identical confirmed payloads (`replayed: true`); rejects key reuse with a different payload (`409 IDEMPOTENCY_KEY_CONFLICT`) or duplicate confirmation (`409 WORKFLOW_ALREADY_CONFIRMED`). |
| `GET` | `/api/workflows/{workflowId}/applications` | `CITIZEN` (owner-scoped) | Returns the structured creation result (`serviceRequestId`, `requestReference`, `overallStatus`, and independent `DRAFT` applications) for a confirmed workflow owned by the caller. |

## 8. Secure Document Vault (Phase 7.2)

### Citizen Endpoints (JWT-derived ownership; zero `storageKey`/`internalRemarks`/`scanDetail` leakage)
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/applications/{applicationId}/documents/requirements` | Owner / Assigned `OPERATOR` / `ADMIN` | Returns backend-defined document requirements from `TrustedServiceCatalog`. |
| `GET` | `/api/applications/{applicationId}/documents` | Owning `CITIZEN` | Lists active and historical (`REPLACED`/`DETACHED`) documents for the application. |
| `POST` | `/api/applications/{applicationId}/documents` | Owning `CITIZEN` | Multipart upload (`file`, `requirementCode`, optional `documentType`). Validates magic bytes (PDF/JPEG/PNG), structure, size (`<= 5 MB`), active content, and malware scan (fail-closed). Always starts `UNVERIFIED`. |
| `GET` | `/api/documents/{documentId}/content?download=false` | Owning `CITIZEN` | Authenticated streaming download/preview with `X-Content-Type-Options: nosniff`, `Cache-Control: private, no-store, max-age=0`, and safe `Content-Disposition`. |
| `POST` | `/api/documents/{documentId}/replace` | Owning `CITIZEN` | Uploads replacement document while preserving old document metadata and history (`REPLACED`). |
| `DELETE` | `/api/documents/{documentId}?applicationId=` | Owning `CITIZEN` | Detaches from `DRAFT` application; soft-deletes metadata only when zero other `ACTIVE` associations remain (`409 RETENTION_HOLD` for non-`DRAFT` apps). |

### Operator Endpoints (active assignment + permission + claim ownership enforced)
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/operator/applications/{applicationId}/documents` | Assigned `OPERATOR` (`VIEW_APPLICATIONS`) / `ADMIN` | Lists attached documents including `scanStatus`, `scanDetail`, and `internalRemarks`. |
| `GET` | `/api/operator/documents/{documentId}/content?applicationId=&download=false` | Assigned `OPERATOR` (`VIEW_APPLICATIONS`) / `ADMIN` | Authenticated streaming preview/download strictly scoped to an active association on an assigned service. |
| `POST` | `/api/operator/documents/{documentId}/verify` | Assigned `OPERATOR` (`VERIFY_DOCUMENTS`) / `ADMIN` | Marks a `CLEAN` document `VERIFIED` (`409 DOCUMENT_QUARANTINED` if not `CLEAN`). Never auto-approves the parent application. |
| `POST` | `/api/operator/documents/{documentId}/reject` | Assigned `OPERATOR` (`VERIFY_DOCUMENTS`) / `ADMIN` | Marks document `REJECTED` with required citizen-visible `reason` and separate operator-only `internalRemarks`. |

## 9. Admin Reassignment & SLA Analytics (Phase 7.4)

Strictly `ADMIN`-only (JWT-derived identity; zero sensitive citizen identity data exposed).

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/admin/applications/{applicationId}/eligible-operators` | `ADMIN` | Lists `ACTIVE` `OPERATOR` accounts with active assignment for the app's service, `VIEW_APPLICATIONS`, and active workload count. |
| `GET` | `/api/admin/applications/{applicationId}/reassignment-history` | `ADMIN` | Returns `ADMIN_CLAIM_OVERRIDE` entries from `application_status_history`. |
| `GET` | `/api/admin/analytics/sla?serviceCode=&fromDate=&toDate=&page=0&size=20` | `ADMIN` | Live batched SLA analytics (exact SQL `totalMatchingApplicationCount`, deterministic `ORDER BY created_at DESC, id DESC LIMIT 10000`, `datasetTruncated` + `processedApplicationCount`, chunked `ANY(?)` history lookup). Returns `stageBreakdown` (including `missingTimestampCount` — missing history never yields `WITHIN_SLA`) and deterministically sorted `operatorWorkload`. Strict ISO `YYYY-MM-DD` validation on `fromDate`/`toDate` (UTC `created_at`, max 366 days). |
| `GET` | `/api/admin/sla/policies` | `ADMIN` | Lists configured operational SLA policies (not official government timelines). |
| `PUT` | `/api/admin/sla/policies` | `ADMIN` | Atomically creates/updates an SLA policy and writes its `audit_logs` entry inside one PostgreSQL transaction. |

## 10. Scoped Real-Time SSE (Phase 7.5)

All endpoints require **`Authorization: Bearer <JWT>`** (zero tokens accepted in URL query parameters). Consumed via `fetch()` + `ReadableStream` (`frontend/src/services/sseClient.js`). Supports `Last-Event-ID` cursor replay (24h window, deterministic `(occurred_at ASC, id ASC)` order), heartbeats (`15s`), and continuous authorization/expiry revalidation on every poll tick (`~2s` max revocation lag).

| Method | Path | Auth | Scope |
|--------|------|------|-------|
| `GET` | `/api/events/citizen` | `CITIZEN` | Authenticated citizen's own `notifications` only. |
| `GET` | `/api/events/operator` | `OPERATOR` | `application_execution_events` for actively assigned services with `VIEW_APPLICATIONS` permission only (excluding other operators' claimed apps except `ADMIN_CLAIM_OVERRIDE`). |
| `GET` | `/api/events/admin` | `ADMIN` | Platform operational `application_execution_events`. |
