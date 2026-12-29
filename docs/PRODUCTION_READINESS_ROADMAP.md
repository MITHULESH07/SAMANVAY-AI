# SAMANVAY AI — Production Readiness Roadmap (Operational)

This operational roadmap is intentionally separate from Phase 7 feature development. Every item below addresses deployment, security, reliability, or scaling requirements that must be resolved before serving real citizen traffic.

---

## Status Matrix

| # | Area | Current Status | Priority | Target Owner |
|---|------|----------------|----------|--------------|
| 1 | Production Secret Management | Deployment / configuration dependent | **P0** | DevOps / Platform |
| 2 | HTTPS / TLS & `COOKIE_SECURE=true` | Deployment / configuration dependent (code ready) | **P0** | DevOps / Platform |
| 3 | Restricted `CORS_ALLOWED_ORIGINS` | Deployment / configuration dependent (code ready) | **P0** | DevOps / Platform |
| 4 | Managed PostgreSQL Backups & PITR | Deployment / configuration dependent | **P0** | DBA / Cloud |
| 5 | PostgreSQL High Availability | Deployment / configuration dependent | **P1** | DBA / Cloud |
| 6 | Centralized Logging, Metrics & Alerting | Not implemented (local logs + `/actuator/health` exist) | **P1** | SRE / Platform |
| 7 | JWT & Refresh-Token Secret Rotation | Not implemented (single active `JWT_SECRET`) | **P1** | Security / Backend |
| 8 | Multi-Replica Distributed Rate Limiting | Not implemented (`LoginRateLimiter` is in-memory) | **P2** | Backend / Infra |

---

## Detailed Action Items

### 1. Production Secret Management (P0)
- **Requirement:** Store `JWT_SECRET` (≥ 48 random bytes), `INTERNAL_SERVICE_TOKEN` (≥ 32 random bytes), `DB_PASSWORD`, and optional `LLM_API_KEY` in a managed secret manager (AWS Secrets Manager / GCP Secret Manager / HashiCorp Vault / platform env vault).
- **Acceptance:** Zero `.env` files or secrets committed in Git; fail-fast startup if `JWT_SECRET` or `INTERNAL_SERVICE_TOKEN` is missing in `prod` profile.

### 2. HTTPS Termination & Secure Cookies (P0)
- **Requirement:** Terminate TLS 1.2+/1.3 at load balancer/ingress, redirect HTTP → HTTPS, enable HSTS header, and set `COOKIE_SECURE=true` so `samanvay_rt` refresh cookie is never sent over plaintext HTTP.
- **Acceptance:** Browser DevTools confirms `Secure; HttpOnly; SameSite=Lax` on `samanvay_rt`; plain HTTP requests redirect `301`/`308` to HTTPS.

### 3. Restricted `CORS_ALLOWED_ORIGINS` (P0)
- **Requirement:** Set `CORS_ALLOWED_ORIGINS` to the exact production frontend origin(s) only (no `localhost`, no wildcards).
- **Acceptance:** Preflight `OPTIONS` from unauthorized origins is rejected without `Access-Control-Allow-Origin`.

### 4. Managed PostgreSQL Backups, Recovery & PITR (P0)
- **Requirement:** Automated daily snapshots + point-in-time recovery (PITR) with encrypted backups and tested restore drill into an isolated staging DB.
- **Acceptance:** Documented RTO/RPO targets and a successful restore drill verified with row-count and migration checksum checks.

### 5. PostgreSQL High Availability & Connection Pooling (P1)
- **Requirement:** Multi-AZ primary/standby failover plus connection pooling (HikariCP / PgBouncer) sized across all Spring Boot replicas so `SELECT ... FOR UPDATE` and login paths stay resilient under load.
- **Acceptance:** Simulated failover completes with bounded downtime and zero data loss.

### 6. Production Logging, Metrics & Alerting (P1)
- **Requirement:** Emit structured JSON logs with correlation/request IDs (never logging tokens, passwords, or raw ID numbers), scrape `/actuator/prometheus` or OpenTelemetry metrics, and configure alerts on:
  - 5xx error rate spike
  - Elevated `OPERATOR_CLAIM_CONFLICT` / `UNAUTHORIZED_*` / `REFRESH_TOKEN_REUSE_DETECTED` events
  - Any service reporting `DOWN` / `DEGRADED` on `/api/admin/health`
  - PostgreSQL pool exhaustion or high query latency
- **Acceptance:** Dashboards live in staging and synthetic alert verified.

### 7. JWT & Refresh-Token Secret Rotation (P1)
- **Requirement:** Add `kid` header + keyring support (`JWT_ACTIVE_KID` + `JWT_KEYS` list) in `JwtTokenUtil` so signing keys can rotate with zero downtime (sign with active key, verify with active + grace-period previous key).
- **Acceptance:** Automated test proving tokens signed with previous `kid` verify during grace period and fail after retirement.

### 8. Multi-Replica Distributed Rate Limiting (P2)
- **Requirement:** Replace/back in-memory `LoginRateLimiter` with Redis or Gateway-level distributed rate limiting so brute-force limits hold across multiple horizontally scaled `orchestrator-service` replicas.
- **Acceptance:** Load test across 2+ replicas enforces the configured per-IP/per-account rate limit accurately.
