export default function AdminArchitecture(){
  return (
    <div className="max-w-5xl mx-auto px-6 py-6 text-center">
      <h2 className="text-2xl font-bold dark:text-white">System Architecture (Phase 6)</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Multi-Agent Coordination Platform with LangChain LLM Planning & OpenRAG Knowledge Layer</p>
      
      <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-8 mt-6 font-mono text-sm leading-relaxed dark:text-slate-100 shadow-sm">
        <div className="text-xs font-bold text-slate-400 tracking-wider">CITIZEN INPUT</div>
        <div>│</div><div>▼</div>
        <div className="inline-block border-2 border-[#0f2140] dark:border-blue-500 rounded-lg px-6 py-2 bg-blue-50 dark:bg-night-elevated font-semibold">React + Vite Frontend (SSE Stream)</div>
        <div>│</div><div>▼</div>
        <div className="inline-block border rounded-lg px-6 py-2 bg-slate-100 dark:bg-night-elevated">Node.js Express API (Async Start)</div>
        <div>│</div><div>▼</div>
        <div className="inline-block bg-purple-100 dark:bg-purple-950/50 border border-purple-300 dark:border-purple-800 text-purple-900 dark:text-purple-200 rounded-lg px-6 py-2">
          LangChain AI Planner (LLM Structured Output)
        </div>
        <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">ChatPromptTemplate • Zod Schema • Deterministic Fallback</div>
        <div>│</div><div>▼</div>
        <div className="inline-block bg-emerald-50 dark:bg-emerald-950/40 border border-emerald-300 dark:border-emerald-800 text-emerald-800 dark:text-emerald-200 rounded-lg px-6 py-2">
          Plan Validation Layer (Schema + Tool Boundary Check)
        </div>
        <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Rejects unauthorized agents, unknown tools & hallucinations</div>
        <div>│</div><div>▼</div>
        <div className="inline-block bg-[#0f2140] dark:bg-night-primary text-white rounded-lg px-6 py-2">
          Orchestrator (Deterministic Dispatcher)
        </div>
        
        <div className="grid md:grid-cols-2 gap-6 mt-6 text-left border-t dark:border-night-border pt-6">
          {/* Path 1: Service Execution */}
          <div className="bg-slate-50 dark:bg-night-elevated border border-slate-200 dark:border-night-border rounded-xl p-4 text-center">
            <div className="text-xs font-bold text-blue-600 dark:text-blue-400 tracking-wider uppercase mb-2">⚡ Path 1: Service Execution</div>
            <div className="inline-block bg-slate-800 text-white rounded-lg px-4 py-1.5 text-xs">
              Specialized Service Agents (5)
            </div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-1">Identity • Document • Eligibility • GovService • Status</div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block bg-amber-100 dark:bg-amber-900/30 border border-amber-300 dark:border-amber-700 text-amber-900 dark:text-amber-200 rounded-lg px-4 py-1.5 text-xs">
              MCP Tool Registry (6 Tools)
            </div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block bg-blue-50 dark:bg-night-elevated border border-blue-300 dark:border-night-border rounded-lg px-4 py-1.5 text-xs">
              Service Connectors (5)
            </div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block border border-dashed border-red-300 dark:border-red-800 bg-red-50/50 dark:bg-red-950/20 text-red-800 dark:text-red-300 rounded-lg px-4 py-1.5 text-xs">
              Mock Government APIs [SIMULATED]
            </div>
          </div>

          {/* Path 2: Knowledge Retrieval */}
          <div className="bg-slate-50 dark:bg-night-elevated border border-slate-200 dark:border-night-border rounded-xl p-4 text-center">
            <div className="text-xs font-bold text-emerald-600 dark:text-emerald-400 tracking-wider uppercase mb-2">📖 Path 2: Knowledge Retrieval</div>
            <div className="inline-block bg-emerald-700 text-white rounded-lg px-4 py-1.5 text-xs">
              RAG / Knowledge Agent
            </div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-1">Grounded Querying • Citation Verification • Schema Output</div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block bg-teal-100 dark:bg-teal-900/30 border border-teal-300 dark:border-teal-700 text-teal-900 dark:text-teal-200 rounded-lg px-4 py-1.5 text-xs">
              OpenRAG Subsystem (FastAPI :8000 / Langflow :7860)
            </div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block bg-indigo-100 dark:bg-indigo-900/30 border border-indigo-300 dark:border-indigo-700 text-indigo-900 dark:text-indigo-200 rounded-lg px-4 py-1.5 text-xs">
              OpenSearch Vector DB (:9200) + Docling Parser
            </div>
            <div className="text-xs text-slate-400 my-1">│ ▼</div>
            <div className="inline-block border border-dashed border-emerald-400 dark:border-emerald-800 bg-emerald-50/50 dark:bg-emerald-950/20 text-emerald-800 dark:text-emerald-300 rounded-lg px-4 py-1.5 text-xs">
              Government Knowledge Base [DEMO / SYNTHETIC]
            </div>
          </div>
        </div>

      </div>
      <div className="text-xs text-slate-500 dark:text-slate-400 mt-4">
        Strict Separation: Orchestrator remains Single Source of Truth • OpenRAG is strictly external RAG Knowledge Subsystem
      </div>
    </div>
  )
}

