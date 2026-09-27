# Samanvay AI — Multi-Agent Government Coordination Platform

> One intelligent coordination interface for India's fragmented public services.

**Demo Mode**: All government services, department APIs, and knowledge base files are simulated for demonstration. No real government APIs are called.

---

## AI & System Architecture (Phase 6: Multi-Agent + OpenRAG)

```mermaid
flowchart TD
    Citizen["Citizen Natural Language Query"] --> API["Node.js Express API"]
    API --> Planner["LangChain AI Planner\n(ChatPromptTemplate + Zod Schema)"]
    Planner --> LLM["LLM (OpenAI / Groq / Anthropic)"]
    LLM --> RawPlan["Structured Output"]
    RawPlan --> Validator{"Plan Validator\n(Schema & Tool Boundary)"}
    
    Validator -- "Valid Plan" --> Orchestrator["Orchestrator\n(Deterministic Dispatcher)"]
    Validator -- "Invalid / Error / No Key" --> Fallback["Deterministic Rule-Based Fallback"]
    Fallback --> Orchestrator

    subgraph ServiceExecution ["Path 1: Service Execution"]
        Orchestrator --> Identity["Identity Agent"]
        Orchestrator --> Document["Document Agent"]
        Orchestrator --> GovService["Government Service Agent"]
        Orchestrator --> Eligibility["Eligibility Agent"]
        Orchestrator --> Status["Status Agent"]

        Identity & Document & GovService & Eligibility & Status --> MCP["MCP Tool Registry"]
        MCP --> Connectors["Department Service Connectors"]
        Connectors --> MockAPIs["Mock Government APIs\n(SIMULATED ONLY)"]
    end

    subgraph KnowledgeRetrieval ["Path 2: Grounded Knowledge Retrieval"]
        Orchestrator --> RAGAgent["RAG / Knowledge Agent"]
        RAGAgent --> OpenRAGModule["OpenRAG Client Module\n(backend/src/rag/)"]
        OpenRAGModule --> OpenRAG["OpenRAG Subsystem\n(FastAPI :8000 / Langflow :7860)"]
        OpenRAG --> OpenSearch[("OpenSearch Vector DB :9200\n+ Docling Parser")]
        OpenSearch --> KB["Government Knowledge Base\n(DEMO / SYNTHETIC)"]
    end

    Orchestrator -.-> SSE["Server-Sent Events Stream (SSE)"]
    SSE -.-> Admin["Admin Console Trace & Metrics"]
    SSE -.-> CitizenUI["Citizen Friendly Progress View"]
```

### Key Architectural Tenets

1. **Why OpenRAG is Kept Separate from the Orchestrator**: OpenRAG (`langflow-ai/openrag`) is a specialized RAG engine responsible for document ingestion, chunking, embedding, vector storage (OpenSearch), and semantic retrieval. The Samanvay Orchestrator remains the single deterministic source of truth for workflow state, citizen security, and cross-agent execution.
2. **Strict Boundary Separation**:
   - **Service Agents** exclusively handle state-changing citizen actions (updating addresses, applying for certificates) through the MCP Tool Registry and Connectors.
   - **The RAG Agent** is strictly read-only and handles knowledge queries (document requirements, scheme guidelines, citizen FAQs). The RAG agent never executes service mutations.
3. **Plan Validation Layer**: Every LLM-generated plan passes through strict Zod schema, allowed-agent, and registered-tool validation before execution.
4. **Resilience & Zero-Config Fallbacks**:
   - If LLM API credentials are not set, the system falls back to the deterministic rule-based planner.
   - If OpenRAG services are offline or disabled, the RAG layer gracefully falls back to the local structured knowledge index without failing citizen requests or hallucinating.
5. **100% Grounded Citations**: Citizen and Admin interfaces only present verified citations returned by the knowledge subsystem.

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

## Environment Variables

Create a `.env` file in the `backend/` directory:

```env
# Server Configuration
PORT=3001

# LLM Configuration (Optional — deterministic fallback works if omitted)
LLM_PROVIDER=openai       # openai | groq | anthropic
LLM_MODEL=gpt-4o-mini     # e.g. gpt-4o-mini, llama-3.3-70b-versatile
LLM_API_KEY=your-api-key  # Provider API Key
LLM_BASE_URL=             # Optional custom API base URL
LLM_TEMPERATURE=0         # Deterministic planning temperature

# OpenRAG Subsystem Configuration (Optional — local markdown fallback works if omitted)
OPENRAG_ENABLED=true
OPENRAG_BASE_URL=http://localhost:8000
OPENRAG_API_KEY=
OPENRAG_MCP_URL=http://localhost:8000/mcp
```

---

## Quick Start

### 1. (Optional) Run OpenRAG via Docker Compose
```bash
# Clone and start OpenRAG services (FastAPI on 8000, Langflow on 7860, OpenSearch on 9200)
git clone https://github.com/langflow-ai/openrag.git
cd openrag
docker compose up -d
```

### 2. Start Samanvay Backend
```bash
cd backend
npm install
npm start   # Running on http://localhost:3001
```

### 3. Start Samanvay Frontend
```bash
cd ../frontend
npm install
npm run dev # Running on http://localhost:5173
```

---

## API Endpoints

### Citizen & Orchestration
- `POST /api/orchestrate` — Starts asynchronous multi-agent coordination (returns `requestId` immediately).
- `GET /api/orchestrate/:requestId/events` — Server-Sent Events (SSE) real-time execution stream.
- `POST /api/agents/plan` — Plans a request using LangChain AI (or fallback).
- `POST /api/rag/search` — Direct knowledge base semantic search with citations.
- `GET /api/applications` — List submitted citizen applications.
- `GET /api/services` — List simulated service registry.
- `GET /api/schemes` — List welfare schemes.

### Admin Observability
- `GET /api/admin/requests` — All citizen orchestration requests.
- `GET /api/admin/requests/:id` — Full execution trace, MCP tool calls, RAG traces, and timing.
- `GET /api/admin/planner` — AI Planner telemetry, framework status, and model metadata.
- `GET /api/admin/rag` — RAG Subsystem telemetry, OpenRAG health, and search metrics.
- `GET /api/admin/dashboard` — System dashboard metrics.
- `GET /api/admin/health` — Component and OpenRAG live health checks.


