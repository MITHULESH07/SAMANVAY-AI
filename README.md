# Samanvay AI — Multi-Agent Government Coordination Platform

> One intelligent coordination interface for India's fragmented public services.

**Demo Mode**: All government services and department APIs are simulated for demonstration. No real government APIs are called.

---

## AI & System Architecture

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

    Orchestrator --> Identity["Identity Agent"]
    Orchestrator --> Document["Document Agent"]
    Orchestrator --> GovService["Government Service Agent"]
    Orchestrator --> Eligibility["Eligibility Agent"]
    Orchestrator --> Status["Status Agent"]

    Identity --> MCP["MCP Tool Registry"]
    Document --> MCP
    GovService --> MCP
    Eligibility --> MCP
    Status --> MCP

    MCP --> Connectors["Service Connectors\n(Identity, Address, Revenue, Welfare, Registry)"]
    Connectors --> MockAPIs["Mock Government APIs\n(SIMULATED ONLY)"]

    Orchestrator -.-> SSE["Server-Sent Events Stream (SSE)"]
    SSE -.-> Admin["Admin Console Trace & Metrics"]
    SSE -.-> CitizenUI["Citizen Friendly Progress View"]
```

### Key Architectural Tenets

1. **Why LangChain is Used**: LangChain provides modular prompt templates, structured output bindings, and clean model interoperability across providers (OpenAI, Groq, Anthropic, etc.).
2. **What the LLM Does**: The LLM understands citizen intent, extracts relevant entities (city, application IDs), and produces an ordered task list conforming strictly to a Zod schema.
3. **What the Orchestrator Does**: The Orchestrator remains 100% deterministic. It receives the validated plan and coordinates agent dispatching, execution timing, and result aggregation.
4. **What Specialized Agents & MCP Do**: Agents delegate tasks exclusively through the MCP Tool Registry, which communicates with external systems via Service Connectors.
5. **Strict Safety Boundaries**: The LLM **never** directly executes tools, never calls connectors or mock APIs, and cannot hallucinate services outside the allowed registry.
6. **Plan Validation Layer**: Every LLM-generated plan passes through strict schema, allowed-agent, and registered-tool validation. Any malformed plan is safely rejected before reaching execution.
7. **Zero-Config Fallback**: If LLM credentials are not configured or if an LLM call fails/is rejected, the system automatically and seamlessly falls back to the deterministic rule-based planner.

---

## Environment Variables

Create a `.env` file in the `backend/` directory:

```env
# Server Configuration
PORT=3001

# LLM Configuration (Optional — works in fallback mode if omitted)
LLM_PROVIDER=openai       # openai | groq | anthropic
LLM_MODEL=gpt-4o-mini     # e.g. gpt-4o-mini, llama-3.3-70b-versatile
LLM_API_KEY=your-api-key  # Provider API Key
LLM_BASE_URL=             # Optional custom API base URL
LLM_TEMPERATURE=0         # Deterministic planning temperature
```

---

## Quick Start

```bash
# 1. Backend Setup
cd backend
npm install
npm start   # http://localhost:3001

# 2. Frontend Setup
cd ../frontend
npm install
npm run dev # http://localhost:5173
```

---

## Endpoints

### Citizen & Orchestration
- `POST /api/orchestrate` — Starts asynchronous multi-agent coordination (returns `requestId` immediately).
- `GET /api/orchestrate/:requestId/events` — Server-Sent Events (SSE) real-time execution stream.
- `POST /api/agents/plan` — Plans a request using LangChain AI (or fallback).
- `GET /api/applications` — List submitted citizen applications.
- `GET /api/services` — List simulated service registry.
- `GET /api/schemes` — List welfare schemes.

### Admin Observability
- `GET /api/admin/requests` — All citizen orchestration requests.
- `GET /api/admin/requests/:id` — Full execution trace, MCP tool calls, timings, and log.
- `GET /api/admin/planner` — AI Planner telemetry, framework status, and model metadata.
- `GET /api/admin/dashboard` — System dashboard metrics.
- `GET /api/admin/health` — Component health checks.

