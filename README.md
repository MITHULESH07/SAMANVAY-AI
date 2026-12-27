# Samanvay AI — Multi-Agent Government Coordination Platform

> One intelligent coordination interface for India's fragmented public services.

**Demo Mode**: All government services, department APIs, and knowledge base files are simulated for demonstration. No real government APIs are called.

---

## System Architecture (Spring Boot Microservices + Local RAG)

```mermaid
flowchart TB
    subgraph Client ["Client Tier — React 19 + Vite + Tailwind (:5173)"]
        CitizenUI["Citizen Portal\n(Landing, Home, Workspace,\nApplications, KnowledgeBase, MyProfile)"]
        AdminUI["Admin Console\n(Dashboard, Requests, RequestDetail,\nAgents, Services, Tools, Health, Architecture)"]
    end

    subgraph Edge ["Edge / Routing Tier"]
        Gateway["API Gateway (:3001)\nSpring Cloud Gateway + CORS\n+ Static SPA Fallback"]
    end

    subgraph Microservices ["Application Tier — Spring Boot 3.4.2 / Java 21"]
        Orch["orchestrator-service (:8081)\nPlanner • Validator • Fallback\nApproval • SSE EventBus"]
        Gov["gov-connector-service (:8082)\nMCP Tool Registry • Mock Gov APIs"]
        Doc["document-service (:8083)\nDocument Verification"]
        Rag["rag-service (:8084)\nPDFBox Ingest • RagSearchService\nKnowledgeIndex Fallback"]
        Voice["voice-service (:8085)\nVoice Proxy"]
        Admin["admin-service (:8086)\nTelemetry & Health Aggregation"]
        Common[["samanvay-common\nShared Models & Utilities"]]
    end

    subgraph Sidecars ["Local Python Sidecars (FastAPI)"]
        VoicePy["voice_server.py (:8001)\nfaster-whisper STT • pyttsx3 TTS"]
        ChromaPy["chroma_server.py (:8002)\nChromaDB Vector Store"]
    end

    subgraph AI ["AI / LLM Layer"]
        Ollama["Ollama (:11434)\nqwen3-embedding:0.6b • qwen3:4b"]
        CloudLLM["External LLMs (Optional)\nOpenAI / Groq / Anthropic"]
    end

    subgraph Data ["Data & Knowledge Layer (DEMO / SYNTHETIC)"]
        KB[("knowledge/")]
        ChromaDB[("knowledge/uploads/chromadb")]
    end

    CitizenUI & AdminUI -- "REST / Multipart / SSE" --> Gateway
    Gateway --> Orch & Gov & Doc & Rag & Voice & Admin
    Orch -- "MCP Tool Calls" --> Gov
    Orch -- "Read-Only RAG" --> Rag
    Orch -. "Planning" .-> CloudLLM
    Admin --> Orch & Gov & Rag
    Voice --> VoicePy
    Rag --> ChromaPy & Ollama & KB
    ChromaPy --> Ollama & ChromaDB
    Orch & Gov & Rag & Admin -.-> Common
```

### Key Architectural Tenets

1. **Strict Boundary Separation**:
   - **Service Agents** exclusively handle state-changing citizen actions (updating addresses, applying for certificates) through `orchestrator-service` → `gov-connector-service` (`McpToolRegistry`).
   - **The RAG Subsystem** (`rag-service` + `rag-chroma`) is strictly read-only for grounded knowledge queries (document requirements, scheme guidelines, FAQs).
2. **Plan Validation Layer**: Every LLM-generated plan passes through strict schema, allowed-agent, and registered-tool validation (`PlanValidatorService`) before execution.
3. **Resilience & Zero-Config Fallbacks**:
   - If LLM API credentials are omitted or a plan fails validation, `FallbackPlannerService` handles deterministic rule-based planning.
   - If ChromaDB or Ollama are offline, `rag-service` falls back to its local `KnowledgeIndexService` over `knowledge/`.

---

## Project Structure

```text
Samanvay AI/
├── backend-spring/
│   ├── api-gateway/             # Spring Cloud Gateway (:3001)
│   ├── orchestrator-service/    # AI planner, validator, SSE orchestrator (:8081)
│   ├── gov-connector-service/   # MCP tool registry & mock gov APIs (:8082)
│   ├── document-service/        # Document verification (:8083)
│   ├── rag-service/             # RAG search, PDFBox ingest & local fallback (:8084)
│   ├── voice-service/           # Proxy to local FastAPI voice server (:8085)
│   ├── admin-service/           # Admin observability & health aggregation (:8086)
│   ├── samanvay-common/         # Shared Java models & utilities
│   ├── rag-chroma/              # Python FastAPI ChromaDB sidecar (:8002)
│   ├── voice/                   # Python FastAPI faster-whisper + pyttsx3 (:8001)
│   ├── pom.xml                  # Maven parent project (Java 21, Spring Boot 3.4.2)
│   └── start-microservices.ps1
├── frontend/                    # React 19 + Vite + Tailwind CSS UI (:5173)
├── knowledge/                   # Synthetic demo knowledge base & uploads
├── start-all.ps1                # Unified launcher (microservices + sidecars + UI)
└── start-samanvay.bat           # Windows double-click wrapper for start-all.ps1
```

---

## Synthetic Knowledge Base (`knowledge/`)

> **DISCLAIMER: DEMO / SYNTHETIC KNOWLEDGE BASE**
> The documents in `knowledge/` are synthetic prototype materials created for technology demonstration. They do NOT represent official Government of India regulations.

- `knowledge/certificates/` — Income, Residence, Community Certificate guidelines.
- `knowledge/schemes/` — Higher Education Assistance, Health Support, Farmer Support schemes.
- `knowledge/services/` — Address Update, Income Certificate workflows, Application Status tracking.
- `knowledge/documents/` — Official Identity standards, Proof of Income standards.
- `knowledge/faq/` — Government Services FAQ.

---

## Quick Start

### Start Everything (Recommended)

```powershell
.\start-all.ps1
```

Optional flags:

```powershell
.\start-all.ps1 -Rebuild       # Rebuild Maven JARs before starting
.\start-all.ps1 -NoVoice       # Skip local Python voice server (:8001)
.\start-all.ps1 -NoChroma      # Skip local Python ChromaDB sidecar (:8002)
.\start-all.ps1 -NoFrontend    # Skip Vite dev server (:5173)
.\start-all.ps1 -NoBrowser     # Do not auto-open browser
```

- **Frontend UI**: `http://localhost:5173`
- **API Gateway**: `http://localhost:3001`

### Local Environment Variables

Copy `.env.example` to `backend-spring/.env` (optional — deterministic fallbacks work without external keys):

```env
PORT=3001
LLM_PROVIDER=openai
LLM_MODEL=gpt-4o-mini
LLM_API_KEY=your-api-key-here
CHROMA_SERVICE_URL=http://127.0.0.1:8002
OLLAMA_BASE_URL=http://127.0.0.1:11434
OLLAMA_EMBED_MODEL=qwen3-embedding:0.6b
OLLAMA_RAG_MODEL=qwen3:4b
OLLAMA_RAG_ENABLED=true
VOICE_SERVICE_URL=http://127.0.0.1:8001
```

---

## Key API Endpoints (via API Gateway `:3001`)

### Citizen, Orchestration & RAG
- `POST /api/orchestrate` — Starts asynchronous multi-agent coordination (returns `requestId` immediately).
- `GET /api/orchestrate/{requestId}/events` — Server-Sent Events (SSE) real-time execution stream.
- `POST /api/agents/plan` — Plans a request using the LLM planner (or deterministic fallback).
- `POST /api/rag/search` — Knowledge base semantic search with grounded citations.
- `POST /api/documents/**` — Document verification endpoints.
- `POST /api/voice/**` — Local speech-to-text (`/stt`) and text-to-speech (`/tts`).
- `GET /api/applications`, `GET /api/services`, `GET /api/schemes`, `GET /api/tools`, `GET /api/citizen` — Simulated government connector endpoints.

### Admin Observability
- `GET /api/admin/**` — Aggregated citizen requests, execution traces, planner telemetry, RAG metrics, dashboard stats, and live service health checks (requires `ADMIN` or `OPERATOR` JWT; system-level stats/profiles require `ADMIN`).

---

## Module 1 — Authentication & Authorization Architecture

### Overview
SAMANVAY AI uses a unified, stateless **HS256 JWT + rotating HttpOnly Refresh Token** security model shared across the API Gateway and every Spring Boot microservice via `samanvay-common`:

1. **Passwords**: Hashed using **BCrypt (cost factor 12)**. Legacy PBKDF2 accounts auto-upgrade transparently on successful login. Strong password policy enforced (≥ 8 chars, upper, lower, digit, special char).
2. **Access Token (JWT HS256)**: Short-lived (default **15 min** / `JWT_ACCESS_TTL_SECONDS=900`), signed with `JWT_SECRET` (≥ 32 bytes), includes `iss`, `sub`, `jti`, `typ=access`, `roles`, `iat`, `exp`. Never contains passwords or Aadhaar/PAN/Voter numbers.
3. **Refresh Token**: Cryptographically random opaque token. Stored in PostgreSQL **only as a SHA-256 hash** (`refresh_tokens`). Delivered via an `HttpOnly`, `SameSite=Lax` cookie (`samanvay_rt`, `Secure` controlled by `COOKIE_SECURE`).
   - **Rotation**: Every `POST /api/auth/refresh` issues a brand new refresh token and revokes the previous one (`replaced_by_token_id`).
   - **Reuse Detection**: Presenting an already-revoked refresh token immediately revokes **all** active refresh tokens for that user and logs `REFRESH_TOKEN_REUSE_DETECTED`.
4. **Roles & Permissions (RBAC)**:
   - `CITIZEN`: Personal profile, own applications/workflows, citizen approvals. Cannot access other citizens' records or admin endpoints.
   - `OPERATOR`: Operational review endpoints (`/api/admin/dashboard`, `/api/admin/requests`, `/api/admin/health`). Cannot change citizen identity info or grant admin roles.
   - `ADMIN`: Administrative endpoints, user/role/status management, security audit logs. **Cannot** approve/reject citizen operations or modify citizen profiles without citizen consent.
5. **Defense-in-Depth**:
   - **API Gateway** enforces CORS allowlist, security headers, strips spoofed identity/internal headers, blocks external `/internal/**` & `/mcp/**`, and validates JWTs.
   - **Downstream Services** independently validate JWTs and enforce ownership checks (`citizenId == auth.userId`).
   - **Internal Service Calls** (`/internal/**`, `/mcp/**`) require constant-time `X-Internal-Service-Token` (`INTERNAL_SERVICE_TOKEN`).
6. **Brute-Force Protection**: Sliding-window rate limiter (`LoginRateLimiter`) plus per-account failed-attempt lockout (`AUTH_MAX_FAILED_ATTEMPTS`, `AUTH_LOCKOUT_MINUTES`).
7. **Database Migration**: Versioned SQL schema at `backend-spring/orchestrator-service/src/main/resources/db/migration/V1__auth_and_authorization.sql` (applied idempotently on startup).

### Authentication Endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `POST` | `/api/auth/register` | Public | Register a new `CITIZEN` account (no Aadhaar/PAN/Voter ID collected) |
| `POST` | `/api/auth/login` | Public | Sign in with email or phone + password (rate-limited, lockout-aware) |
| `POST` | `/api/auth/refresh` | Cookie/Body | Rotate refresh token and issue new access token |
| `POST` | `/api/auth/logout` | Public/Cookie | Revoke current refresh token and clear cookie |
| `POST` | `/api/auth/logout-all` | Bearer JWT | Revoke all active refresh tokens for the authenticated user |
| `GET` | `/api/auth/me` | Bearer JWT | Return authenticated user DTO (no entity/hash exposure) |
| `GET` | `/api/auth/admin/users` | `ADMIN` | List all user accounts (without password hashes) |
| `PUT` | `/api/auth/admin/users/{id}/roles` | `ADMIN` | Update user roles (`CITIZEN`, `OPERATOR`, `ADMIN`) |
| `PUT` | `/api/auth/admin/users/{id}/status` | `ADMIN` | Set account status (`ACTIVE`, `DISABLED`, `LOCKED`) |
| `GET` | `/api/auth/admin/audit-logs` | `ADMIN` | Retrieve security audit logs |

### Required Security Environment Variables

```env
JWT_SECRET=<random-secret-at-least-32-bytes>
JWT_ISSUER=samanvay-ai
JWT_ACCESS_TTL_SECONDS=900
JWT_REFRESH_TTL_SECONDS=604800
COOKIE_SECURE=false
INTERNAL_SERVICE_TOKEN=<random-hex-token>
CORS_ALLOWED_ORIGINS=http://localhost:5173,http://127.0.0.1:5173,http://localhost:3001,http://127.0.0.1:3001
AUTH_MAX_FAILED_ATTEMPTS=5
AUTH_LOCKOUT_MINUTES=15
AUTH_RATE_LIMIT_PER_MINUTE=20
ADMIN_EMAIL=
ADMIN_PASSWORD=
OPERATOR_EMAIL=
OPERATOR_PASSWORD=
DEMO_CITIZEN_PASSWORD=
```

### Sample `curl` Requests (Synthetic Credentials Only)

```bash
# 1. Register a citizen
curl -i -c cookies.txt -X POST http://localhost:3001/api/auth/register \
  -H "Content-Type: application/json" \
  -d '{"fullName":"Priya Demo","email":"priya.demo@example.com","phone":"+919876543210","password":"ChangeMe@2026!"}'

# 2. Login (email or phone)
curl -i -c cookies.txt -X POST http://localhost:3001/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"identifier":"priya.demo@example.com","password":"ChangeMe@2026!"}'

# 3. Get current user profile
curl -s http://localhost:3001/api/auth/me \
  -H "Authorization: Bearer <ACCESS_TOKEN>"

# 4. Rotate refresh token using HttpOnly cookie
curl -i -b cookies.txt -c cookies.txt -X POST http://localhost:3001/api/auth/refresh

# 5. Logout (revoke current refresh token)
curl -i -b cookies.txt -X POST http://localhost:3001/api/auth/logout

# 6. Logout from all devices
curl -i -X POST http://localhost:3001/api/auth/logout-all \
  -H "Authorization: Bearer <ACCESS_TOKEN>"
```
