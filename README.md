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
- `GET /api/admin/**` — Aggregated citizen requests, execution traces, planner telemetry, RAG metrics, dashboard stats, and live service health checks.
