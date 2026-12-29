import { useEffect, useState } from "react"
import { Link } from "react-router-dom"
import { getAdminDashboard, getAdminRequests, getAdminPlanner, getAdminRag } from "../../services/adminApi"
import {
  Cpu,
  ShieldCheck,
  Activity,
  Bot,
  Wrench,
  Layers,
  CheckCircle2,
  ArrowRight,
  RotateCcw,
} from "lucide-react"
import Button from "../../components/ui/Button"
import Badge from "../../components/ui/Badge"
import { CardSkeleton, Skeleton } from "../../components/ui/Skeleton"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"
import EmptyState from "../../components/ui/EmptyState"
import SlaAnalyticsPanel from "../../components/SlaAnalyticsPanel"

export default function AdminDashboard() {
  const [stats, setStats] = useState(null)
  const [recent, setRecent] = useState([])
  const [planner, setPlanner] = useState(null)
  const [rag, setRag] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const loadAll = async () => {
    setLoading(true)
    setError(null)
    try {
      const [dashRes, reqRes, planRes, ragRes] = await Promise.allSettled([
        getAdminDashboard(),
        getAdminRequests(),
        getAdminPlanner(),
        getAdminRag(),
      ])
      if (dashRes.status === "fulfilled") setStats(dashRes.value)
      if (reqRes.status === "fulfilled") setRecent(Array.isArray(reqRes.value) ? reqRes.value : [])
      if (planRes.status === "fulfilled") setPlanner(planRes.value)
      if (ragRes.status === "fulfilled") setRag(ragRes.value)
      if (dashRes.status === "rejected" && reqRes.status === "rejected") {
        setError("Unable to reach the Admin Service. Make sure the Spring Boot microservices are running.")
      }
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    loadAll()
  }, [])

  const cards = stats
    ? [
        { label: "Active Requests", value: stats.activeRequests, icon: Activity, tone: "text-blue-600 dark:text-blue-400" },
        { label: "Completed Today", value: stats.completedToday, icon: CheckCircle2, tone: "text-emerald-600 dark:text-emerald-400" },
        { label: "Agents Active", value: stats.agentsActive, icon: Bot, tone: "text-violet-600 dark:text-violet-400" },
        { label: "MCP Tools", value: stats.mcpTools, icon: Wrench, tone: "text-amber-600 dark:text-amber-400" },
        { label: "Services", value: stats.connectedServices, icon: Layers, tone: "text-indigo-600 dark:text-indigo-400" },
        { label: "System Status", value: stats.systemStatus, icon: ShieldCheck, tone: "text-emerald-600 dark:text-emerald-400" },
      ]
    : []

  const pStats = planner?.stats
  const pCfg = planner?.config
  const rTel = rag?.telemetry || {}
  const rHealth = rag?.health || {}
  const ragHealthy = Boolean(rHealth.ok)

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Live Observability"
        title="Admin Console Overview"
        description="Unified telemetry across the Spring Boot orchestrator, specialist agents, MCP tools, and local RAG pipeline."
        actions={
          <>
            <Badge tone="warning">DEMO ENVIRONMENT</Badge>
            <Button size="sm" variant="secondary" onClick={loadAll}>
              <RotateCcw size={13} />
              Refresh
            </Button>
          </>
        }
      />

      {error && <ErrorBanner message={error} onRetry={loadAll} />}

      {/* KPI Strip */}
      {loading && !stats ? (
        <div className="grid grid-cols-2 lg:grid-cols-3 xl:grid-cols-6 gap-4">
          {Array.from({ length: 6 }).map((_, i) => (
            <div key={i} className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 space-y-2">
              <Skeleton className="h-3 w-2/3" />
              <Skeleton className="h-7 w-1/2" />
            </div>
          ))}
        </div>
      ) : (
        <div className="grid grid-cols-2 lg:grid-cols-3 xl:grid-cols-6 gap-4">
          {cards.map((c) => (
            <div
              key={c.label}
              className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 shadow-soft hover:shadow-md transition-shadow"
            >
              <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
                <span>{c.label}</span>
                <c.icon size={15} className={c.tone} />
              </div>
              <div className={`text-2xl font-extrabold mt-2 tracking-tight ${c.label === "System Status" ? "text-emerald-600 dark:text-emerald-400" : "text-[#0f2140] dark:text-white"}`}>
                {c.value}
              </div>
            </div>
          ))}
        </div>
      )}

      <SlaAnalyticsPanel />

      {/* Telemetry Cards */}
      <div className="grid lg:grid-cols-2 gap-5">
        {/* AI Planner Telemetry */}
        <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
          <div className="flex justify-between items-start flex-wrap gap-2 pb-4 border-b border-slate-100 dark:border-night-border">
            <div className="flex items-center gap-3">
              <div className="w-9 h-9 rounded-xl bg-violet-50 dark:bg-violet-950/50 flex items-center justify-center text-violet-600 dark:text-violet-400">
                <Cpu size={18} />
              </div>
              <div>
                <h2 className="font-bold text-sm text-[#0f2140] dark:text-white">AI Orchestrator Planner</h2>
                <p className="text-xs text-slate-500 dark:text-slate-400">Structured planning with strict validation & rule-based fallback</p>
              </div>
            </div>
            <Badge tone="admin">
              {pStats?.activePlanner || (pCfg?.isConfigured ? "LLM Planner" : "Deterministic Fallback")}
            </Badge>
          </div>

          <div className="grid grid-cols-2 gap-3 mt-4 text-xs">
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Engine / Runtime</div>
              <div className="font-bold font-mono text-sm text-[#0f2140] dark:text-white mt-1">Spring Boot Orchestrator</div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Configured Model</div>
              <div className="font-bold font-mono text-sm text-violet-600 dark:text-violet-400 mt-1 truncate">
                {pCfg?.isConfigured ? pCfg.model : "Fallback Mode"}
              </div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Requests Planned</div>
              <div className="font-bold font-mono text-sm text-[#0f2140] dark:text-white mt-1">
                {pStats?.totalRequestsPlanned ?? stats?.liveRequests ?? 0}
              </div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Avg Latency</div>
              <div className="font-bold font-mono text-sm text-emerald-600 dark:text-emerald-400 mt-1">
                {pStats?.avgPlanningLatencyMs ?? 32} ms
              </div>
            </div>
          </div>
        </div>

        {/* RAG Knowledge Layer Telemetry */}
        <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
          <div className="flex justify-between items-start flex-wrap gap-2 pb-4 border-b border-slate-100 dark:border-night-border">
            <div className="flex items-center gap-3">
              <div className="w-9 h-9 rounded-xl bg-teal-50 dark:bg-teal-950/50 flex items-center justify-center text-teal-600 dark:text-teal-400">
                <ShieldCheck size={18} />
              </div>
              <div>
                <h2 className="font-bold text-sm text-[#0f2140] dark:text-white">Local RAG Knowledge Layer</h2>
                <p className="text-xs text-slate-500 dark:text-slate-400">PDFBox ingestion + ChromaDB vector search + Ollama grounding</p>
              </div>
            </div>
            <Badge tone={ragHealthy ? "success" : "warning"} dot>
              {rHealth.status || (ragHealthy ? "Healthy" : "Degraded")}
            </Badge>
          </div>

          <div className="grid grid-cols-2 gap-3 mt-4 text-xs">
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Vector Engine</div>
              <div className="font-bold font-mono text-sm text-[#0f2140] dark:text-white mt-1 truncate">
                {rTel.provider || rTel.vectorStore || "ChromaDB / Local"}
              </div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Indexed Documents</div>
              <div className="font-bold font-mono text-sm text-teal-600 dark:text-teal-400 mt-1">
                {rTel.documentCount ?? rTel.totalDocuments ?? "Live"}
              </div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Search Queries</div>
              <div className="font-bold font-mono text-sm text-[#0f2140] dark:text-white mt-1">
                {rTel.totalQueries ?? rTel.queriesCount ?? 0}
              </div>
            </div>
            <div className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
              <div className="text-slate-500 dark:text-slate-400">Health Latency</div>
              <div className="font-bold font-mono text-sm text-emerald-600 dark:text-emerald-400 mt-1">
                {rHealth.latencyMs ?? 0} ms
              </div>
            </div>
          </div>
        </div>
      </div>

      {/* Recent Requests */}
      <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
        <div className="flex justify-between items-center pb-4">
          <h2 className="font-bold text-sm text-[#0f2140] dark:text-white">Recent Orchestration Requests</h2>
          <Link to="/admin/requests" className="text-xs font-semibold text-violet-600 dark:text-violet-400 inline-flex items-center gap-1 hover:underline">
            View all <ArrowRight size={13} />
          </Link>
        </div>

        {loading && recent.length === 0 ? (
          <CardSkeleton lines={3} />
        ) : recent.length === 0 ? (
          <EmptyState
            icon={Activity}
            title="No requests recorded yet"
            description="Submit a request in the Citizen Portal to watch live orchestration traces appear here."
            action={
              <Link to="/citizen">
                <Button size="sm">Open Citizen Portal</Button>
              </Link>
            }
          />
        ) : (
          <div className="space-y-2">
            {recent.slice(0, 6).map((r) => (
              <Link
                key={r.requestId}
                to={`/admin/requests/${encodeURIComponent(r.requestId)}`}
                className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 text-sm border border-slate-200/80 dark:border-night-border rounded-xl px-4 py-3 hover:bg-slate-50 dark:hover:bg-night-elevated hover:border-violet-300 dark:hover:border-violet-700 transition-all"
              >
                <div className="min-w-0">
                  <div className="font-mono text-xs font-bold text-[#0f2140] dark:text-white truncate">{r.requestId}</div>
                  <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5 truncate">
                    {r.intent} • {r.city || "Chennai"}
                  </div>
                </div>
                <div className="flex items-center gap-2 shrink-0">
                  <span className="font-mono text-xs text-slate-500 dark:text-slate-400">
                    {((r.durationMs || 0) / 1000).toFixed(1)}s
                  </span>
                  <Badge tone={r.status === "COMPLETED" ? "success" : r.status === "FAILED" ? "error" : "info"}>
                    {r.status}
                  </Badge>
                </div>
              </Link>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
