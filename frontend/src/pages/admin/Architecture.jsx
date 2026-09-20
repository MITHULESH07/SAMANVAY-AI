export default function AdminArchitecture(){
  return (
    <div className="max-w-4xl mx-auto px-6 py-6 text-center">
      <h2 className="text-2xl font-bold dark:text-white">System Architecture</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Multi-Agent Coordination Platform with LangChain LLM Planning & MCP Registry</p>
      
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
        <div>│</div><div>▼</div>
        <div className="inline-block bg-slate-800 text-white rounded-lg px-6 py-2">
          Specialized Agents (5 Agents)
        </div>
        <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Identity • Document • Eligibility • Government Service • Status</div>
        <div>│</div><div>▼</div>
        <div className="inline-block bg-amber-100 dark:bg-amber-900/30 border border-amber-300 dark:border-amber-700 text-amber-900 dark:text-amber-200 rounded-lg px-6 py-2">
          MCP Tool Registry (6 Tools)
        </div>
        <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">verify_identity • get_required_documents • update_address • apply_income_certificate • get_scheme_eligibility • check_application_status</div>
        <div>│</div><div>▼</div>
        <div className="inline-block bg-blue-50 dark:bg-night-elevated border border-blue-300 dark:border-night-border rounded-lg px-6 py-2">
          Service Connectors (5 Connectors)
        </div>
        <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">IdentityConnector • AddressConnector • RevenueConnector • WelfareConnector • CentralRegistryConnector</div>
        <div>│</div><div>▼</div>
        <div className="inline-block border border-dashed border-red-300 dark:border-red-800 bg-red-50/50 dark:bg-red-950/20 text-red-800 dark:text-red-300 rounded-lg px-6 py-2">
          Mock Government APIs [<span className="font-bold text-red-600 dark:text-red-400">SIMULATED ONLY</span>]
        </div>
        <div>│</div><div>▼</div>
        <div className="text-xs text-slate-500 dark:text-slate-400 font-sans">In-Memory Synthetic Data • No real Government of India APIs are accessed</div>
      </div>
      <div className="text-xs text-slate-500 dark:text-slate-400 mt-4">
        AI Planner → Plan Validator → Orchestrator → Specialized Agents → MCP Tool Registry → Connectors → Simulated APIs
      </div>
    </div>
  )
}

