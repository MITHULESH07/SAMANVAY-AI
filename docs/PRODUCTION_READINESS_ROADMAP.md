# SAMANVAY AI — Production Readiness Roadmap (Operational)

This operational roadmap is an **independent track**, separate from Phase 7 feature development. Every item below addresses deployment, security, reliability, or scaling requirements that must be resolved before serving real citizen traffic.

> **Note:** Classifications distinguish *Implemented & Verified*, *Deployment/Configuration Dependent*, and *Not Implemented*. No item in this document implies that production deployment is already complete.

---

## Status Matrix

| # | Area | Classification | Priority | Target Owner |
|---|------|----------------|----------|--------------|
| 1 | Production Secret Management | Deployment/configuration dependent | **P0** | DevOps / Platform |
| 2 | HTTPS / TLS & `COOKIE_SECURE=true` | Deployment/configuration dependent (env flag implemented) | **P0** | DevOps / Platform |
| 3 | Restricted `CORS_ALLOWED_ORIGINS` | Deployment/configuration dependent (env flag implemented) | **P0** | DevOps / Platform |
| 4 | PostgreSQL & Object-Storage Backups, PITR & DR | Deployment/configuration dependent | **P0** | DBA / Cloud |
| 5 | PostgreSQL High Availability & Pooling | Deployment/configuration dependent | **P1** | DBA / Cloud |
| 6 | Centralized Observability (Logs, Metrics, Tracing, Alerts) | Not implemented (local logs + `/actuator/health` exist) | **P1** | SRE / Platform |
| 7 | JWT Signing-Key Rotation (separate from Refresh Rotation) | Not implemented (single active `JWT_SECRET`) | **P1** | Security / Backend |
| 8 | Multi-Replica Distributed Rate Limiting | Not implemented (`LoginRateLimiter` is in-memory per replica) | **P2** *(P0 prerequisite before multi-replica public deploy)* | Backend / Infra |

---

## Detailed Operational Requirements

### 1. Production Secret Management (P0)
- **Requirement:** Store `JWT_SECRET` (≥ 48 random bytes), `INTERNAL_SERVICE_TOKEN` (≥ 32 random bytes), `DB_PASSWORD`, object-storage credentials/KMS keys, and optional `LLM_API_KEY` in a managed secret manager (AWS Secrets Manager / GCP Secret Manager / HashiCorp Vault / platform env vault).
- **Acceptance Criteria:**
  - Zero `.env` files or real secrets committed in Git.
  - Application fails fast on startup in `prod` profile if required secrets are missing or weak.

### 2. HTTPS Termination & Secure Cookies (P0)
- **Requirement:** Terminate TLS 1.2+/1.3 at load balancer/ingress, redirect HTTP → HTTPS, enable HSTS, and set `COOKIE_SECURE=true` so `samanvay_rt` (and any future SSE session cookie) is never transmitted over plaintext HTTP.
- **Acceptance Criteria:**
  - Browser confirms `Secure; HttpOnly; SameSite=Lax` on auth cookies.
  - Plaintext HTTP redirects `301`/`308` to HTTPS.

### 3. Restricted `CORS_ALLOWED_ORIGINS` (P0)
- **Requirement:** Set `CORS_ALLOWED_ORIGINS` to exact production frontend origin(s) only (no `localhost`, no wildcards).
- **Acceptance Criteria:**
  - Preflight `OPTIONS` requests from disallowed origins receive no `Access-Control-Allow-Origin` header.

### 4. Backups, Disaster Recovery & PITR (P0)
- **Explicit RPO / RTO Targets:** Finalize and approve exact numeric **RPO** (maximum acceptable data loss window) and **RTO** (maximum acceptable recovery time) with stakeholders **before** production deployment (e.g., baseline starting target for review: RPO ≤ 15 min, RTO ≤ 1 hour).
- **PostgreSQL Backups:** Automated daily encrypted snapshots plus continuous WAL archiving / **point-in-time recovery (PITR)** stored in a separate account/region where possible.
- **Document Object Storage Backups:** Versioning, cross-region replication or encrypted snapshot backups, and aligned retention policies for the private S3-compatible document vault (Module 7.2) so database `document_metadata` rows and stored binary objects remain recoverable together.
- **Periodic Restore Drills:** Scheduled isolated restore drill into a non-production staging environment.
- **Post-Restore Verification:** Verify row counts, checksums, **Flyway/SQL migration state consistency**, and spot-check document-object reachability after every restore drill.
- **Acceptance Criteria:**
  - Signed-off RPO/RTO document exists.
  - At least one successful isolated restore drill passes migration and data-integrity checks prior to go-live.

### 5. PostgreSQL High Availability & Connection Pooling (P1)
- **Requirement:** Multi-AZ primary/standby failover plus connection pooling (HikariCP / PgBouncer) sized across all Spring Boot replicas so `SELECT ... FOR UPDATE` locking and login flows stay resilient under load.
- **Acceptance Criteria:**
  - Simulated failover completes within the approved RTO with zero data loss.

### 6. Observability — Logs, Metrics, Tracing & Alerting (P1)
- **Structured JSON Logs:** Emit structured JSON logs across Gateway and all microservices.
- **Correlation IDs:** Propagate a consistent `X-Request-Id` / correlation ID from API Gateway through every downstream service call and log line.
- **Metrics & Dashboards:** Export Micrometer/OpenTelemetry metrics (HTTP latency/error rates, JVM, HikariCP pool utilization, health-probe status, login lockouts, operator conflicts).
- **Distributed Tracing:** Propagate W3C trace context (`traceparent`) across Gateway → Orchestrator → downstream/MCP services.
- **Sensitive-Data Redaction:** Never log passwords, JWTs, refresh tokens, `INTERNAL_SERVICE_TOKEN`, raw Aadhaar/PAN/Voter numbers, or binary document contents.
- **Alerting:** Configure actionable alerts for:
  - Service health probe `DOWN` / sustained `DEGRADED`
  - Database connection-pool exhaustion or elevated query latency
  - Authorization anomalies (`UNAUTHORIZED_*`, `OPERATOR_CLAIM_CONFLICT`, `REFRESH_TOKEN_REUSE_DETECTED`, `ADMIN_CLAIM_OVERRIDE` spikes)
  - Elevated 5xx / 4xx error rates
- **Acceptance Criteria:**
  - Dashboards active in staging, correlation ID traced end-to-end across ≥ 2 services, redaction spot-checked, and at least one synthetic alert verified.

### 7. JWT Signing-Key Rotation & Refresh-Token Rotation (P1)
- **Important Distinction:** **JWT signing-key rotation** (rotating the cryptographic secret that signs short-lived access tokens) and **refresh-token rotation** (already implemented in Module 1: issuing a new opaque refresh token on every `/api/auth/refresh` with SHA-256 hashing and reuse detection) are **separate mechanisms**.
- **JWT Signing-Key Rotation Design:**
  - Include a **`kid`** (key identifier) header on every issued JWT.
  - Sign new access tokens strictly with the **active** signing key (`JWT_ACTIVE_KID`).
  - Verify incoming access tokens against the **active key AND grace-period previous key(s)** from a configured keyring (`JWT_KEYS`).
  - **Reject retired keys** immediately once removed from the keyring after the grace period (≥ max access token TTL).
- **Acceptance Criteria:**
  - Automated tests prove: (a) active-key token verifies, (b) previous-key token verifies during grace period, (c) retired-key token is rejected (`401`), and (d) refresh-token rotation/reuse detection remains unaffected.

### 8. Multi-Replica Distributed Rate Limiting (P2 Single-Instance / Prerequisite for Multi-Replica Public Deploy)
- **Priority Note:** Retained as **P2** while running a single local/development instance. **Becomes a mandatory deployment prerequisite** before enabling multiple public-facing replicas.
- **Requirement:** Replace/back the in-memory per-instance `LoginRateLimiter` with a shared distributed store (e.g., Redis) or centralized API Gateway rate limiter so brute-force limits apply consistently across all replicas.
- **Acceptance Criteria:**
  - Load test against 2+ replicas accurately enforces the configured per-IP and per-account rate limit.
