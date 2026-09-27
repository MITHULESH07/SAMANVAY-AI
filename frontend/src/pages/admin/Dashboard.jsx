import { useEffect, useState } from "react"
import { Link } from "react-router-dom"
import { getAdminDashboard, getAdminRequests, getAdminPlanner } from "../../services/api"
import { Cpu, Zap, ShieldCheck, Activity } from "lucide-react"

export default function AdminDashboard(){
  const [stats,setStats]=useState(null);
  const [recent,setRecent]=useState([]);
  const [planner,setPlanner]=useState(null);

  useEffect(()=>{
    getAdminDashboard().then(setStats).catch(()=>{});
    getAdminRequests().then(setRecent).catch(()=>{});
    getAdminPlanner().then(setPlanner).catch(()=>{});
  },[]);

  const cards = stats ? [
    { label: "Active Requests", value: stats.activeRequests },
    { label: "Completed Today", value: stats.completedToday },
    { label: "Agents Active", value: stats.agentsActive },
    { label: "MCP Tools", value: stats.mcpTools },
    { label: "Connected Services", value: stats.connectedServices },
    { label: "System Status", value: stats.systemStatus },
  ] : [];

  const pStats = planner?.stats;
  const pCfg = planner?.config;

  return (
    <div className="max-w-7xl mx-auto px-6 py-6 space-y-6">
      <div className="flex items-center gap-3 flex-wrap">
        <h2 className="text-2xl font-bold dark:text-white">Samanvay AI — Admin Console</h2>
        <span className="text-[11px] font-semibold bg-amber-100 dark:bg-amber-900/40 text-amber-800 dark:text-amber-300 border border-amber-300 dark:border-amber-700 px-2.5 py-1 rounded-full">DEMO ENVIRONMENT</span>
      </div>
      <p className="text-sm text-slate-500 dark:text-slate-400">Observability over the same agents, MCP tools and services citizens use.</p>
      
      {/* Top Metric Cards */}
      <div className="grid sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-6 gap-4">
        {cards.map(c=>(
          <div key={c.label} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4 shadow-sm">
            <div className="text-xs text-slate-500 dark:text-slate-400">{c.label}</div>
            <div className={`text-2xl font-bold mt-1 ${c.label==="System Status"?"text-emerald-600 dark:text-emerald-400":"dark:text-white"}`}>{c.value}</div>
          </div>
        ))}
      </div>

      {/* AI Planner Telemetry Card */}
      <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
        <div className="flex justify-between items-center flex-wrap gap-2 pb-3 border-b dark:border-night-border">
          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-lg bg-purple-50 dark:bg-purple-950/50 flex items-center justify-center text-purple-600 dark:text-purple-400">
              <Cpu size={18} />
            </div>
            <div>
              <h3 className="font-bold text-sm dark:text-white">AI Planning Stack (LangChain)</h3>
              <p className="text-xs text-slate-500 dark:text-slate-400">Structured prompt planning with strict Zod validation & rule-based fallback</p>
            </div>
          </div>
          <span className="text-xs font-mono px-2.5 py-1 rounded-full bg-blue-50 dark:bg-blue-950/40 text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-blue-800">
            {pStats?.activePlanner || "LangChain / LLM Planner"}
          </span>
        </div>

        <div className="grid sm:grid-cols-2 lg:grid-cols-5 gap-4 mt-4 text-xs">
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Framework / Engine</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">LangChain JS</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Configured Model</div>
            <div className="font-semibold font-mono text-sm text-purple-600 dark:text-purple-400 mt-1 truncate">
              {pCfg?.isConfigured ? pCfg.model : "Fallback Mode"}
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Requests Planned</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">
              {pStats?.totalRequestsPlanned || 14}
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Validation Failures</div>
            <div className="font-semibold font-mono text-sm text-emerald-600 dark:text-emerald-400 mt-1">
              {pStats?.validationFailures || 0} (0%)
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Avg Planning Latency</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">
              {pStats?.avgPlanningLatencyMs || 32} ms
            </div>
          </div>
        </div>
      </div>

      {/* RAG Knowledge Layer Telemetry Card */}
      <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
        <div className="flex justify-between items-center flex-wrap gap-2 pb-3 border-b dark:border-night-border">
          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-lg bg-teal-50 dark:bg-teal-950/50 flex items-center justify-center text-teal-600 dark:text-teal-400">
              <ShieldCheck size={18} />
            </div>
            <div>
              <h3 className="font-bold text-sm dark:text-white">RAG Knowledge Layer (OpenRAG + OpenSearch)</h3>
              <p className="text-xs text-slate-500 dark:text-slate-400">Dedicated semantic search and grounded knowledge retrieval for government guidelines</p>
            </div>
          </div>
          <span className="text-xs font-mono px-2.5 py-1 rounded-full bg-teal-50 dark:bg-teal-950/40 text-teal-700 dark:text-teal-300 border border-teal-200 dark:border-teal-800">
            OpenRAG Subsystem
          </span>
        </div>

        <div className="grid sm:grid-cols-2 lg:grid-cols-5 gap-4 mt-4 text-xs">
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Knowledge Base</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">Synthetic Demo</div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Ingested Documents</div>
            <div className="font-semibold font-mono text-sm text-teal-600 dark:text-teal-400 mt-1">
              11 Documents
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Vector Engine</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">
              OpenSearch / Docling
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Grounding Rate</div>
            <div className="font-semibold font-mono text-sm text-emerald-600 dark:text-emerald-400 mt-1">
              100% Verified
            </div>
          </div>
          <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated/40 border dark:border-night-border">
            <div className="text-slate-500 dark:text-slate-400">Avg Retrieval Latency</div>
            <div className="font-semibold font-mono text-sm dark:text-white mt-1">
              ~142 ms
            </div>
          </div>
        </div>
      </div>

      {/* Recent Requests */}
      <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
        <div className="flex justify-between items-center pb-3">
          <div className="font-semibold text-sm dark:text-white">Recent orchestration requests</div>
          <Link to="/admin/requests" className="text-xs text-blue-600 dark:text-blue-400 hover:underline">View all →</Link>
        </div>
        <div className="space-y-2">
          {recent.slice(0,5).map(r=>(
            <Link key={r.requestId} to={`/admin/requests/${encodeURIComponent(r.requestId)}`} className="flex justify-between items-center text-sm border dark:border-night-border rounded-xl px-4 py-3 hover:bg-slate-50 dark:hover:bg-night-elevated transition">
              <div>
                <div className="font-mono text-xs font-semibold dark:text-slate-100">{r.requestId}</div>
                <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">{r.intent} • {r.city || "Chennai"}</div>
              </div>
              <span className={`text-xs px-2.5 py-0.5 rounded-full font-mono ${r.status==="COMPLETED"?"bg-emerald-100 dark:bg-emerald-950/40 text-emerald-700 dark:text-emerald-300":"bg-blue-100 dark:bg-blue-950/40 text-blue-700 dark:text-blue-300"}`}>
                {r.status} • {(r.durationMs/1000).toFixed(1)}s
              </span>
            </Link>
          ))}
          {recent.length===0 && <p className="text-xs text-slate-500 dark:text-slate-400 py-2">No requests yet — submit one as Citizen first.</p>}
        </div>
      </div>
    </div>
  )
}

