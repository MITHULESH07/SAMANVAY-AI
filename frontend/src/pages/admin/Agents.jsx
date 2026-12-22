import { useEffect, useState } from "react"
import { getAdminAgents } from "../../services/adminApi"
import { Bot, Wrench, CheckCircle2, Clock } from "lucide-react"
import Badge from "../../components/ui/Badge"
import { CardSkeleton } from "../../components/ui/Skeleton"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"
import { cn } from "../../utils/cn"

export default function AdminAgents() {
  const [agents, setAgents] = useState([])
  const [sel, setSel] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const a = await getAdminAgents()
      setAgents(Array.isArray(a) ? a : [])
      setSel(a?.[0] || null)
    } catch (err) {
      setError(err.message || "Failed to load agents.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [])

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Multi-Agent Catalog"
        title="Specialist Agents"
        description="Thin specialist agents that delegate all government logic to MCP tools and service connectors."
      />

      {error && <ErrorBanner message={error} onRetry={load} />}

      {loading ? (
        <div className="grid md:grid-cols-3 gap-4">
          <CardSkeleton lines={3} />
          <CardSkeleton lines={3} />
          <CardSkeleton lines={3} />
        </div>
      ) : (
        <div className="grid lg:grid-cols-12 gap-6 items-start">
          <div className="lg:col-span-5 space-y-3">
            {agents.map((a) => {
              const active = sel?.key === a.key
              return (
                <button
                  key={a.key}
                  type="button"
                  onClick={() => setSel(a)}
                  className={cn(
                    "w-full text-left bg-white dark:bg-night-surface border rounded-2xl p-4 transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-violet-500",
                    active
                      ? "border-violet-500 dark:border-violet-500 ring-4 ring-violet-500/10 shadow-sm"
                      : "border-slate-200/80 dark:border-night-border hover:border-violet-300 dark:hover:border-violet-700"
                  )}
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2.5">
                      <div className={cn("w-9 h-9 rounded-xl flex items-center justify-center", active ? "bg-violet-600 text-white" : "bg-violet-50 dark:bg-violet-950/50 text-violet-600 dark:text-violet-400")}>
                        <Bot size={18} />
                      </div>
                      <div>
                        <div className="font-bold text-sm text-[#0f2140] dark:text-white">{a.name}</div>
                        <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400">{a.tools.length} MCP tool{a.tools.length === 1 ? "" : "s"}</div>
                      </div>
                    </div>
                    <Badge tone="success" dot>{a.status}</Badge>
                  </div>
                </button>
              )
            })}
          </div>

          <div className="lg:col-span-7 lg:sticky lg:top-24">
            {sel && (
              <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-3xl p-6 sm:p-7 shadow-soft space-y-6 animate-fade-in">
                <div className="flex items-start justify-between gap-3 flex-wrap">
                  <div>
                    <Badge tone="admin" className="mb-2">{sel.key}</Badge>
                    <h2 className="text-xl font-extrabold text-[#0f2140] dark:text-white">{sel.name}</h2>
                    <p className="text-sm text-slate-600 dark:text-slate-300 mt-1 leading-relaxed">
                      {sel.responsibilities}
                    </p>
                  </div>
                  <Badge tone="success" dot>{sel.status}</Badge>
                </div>

                <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
                  <div className="bg-slate-50 dark:bg-night-elevated rounded-2xl p-4 border border-slate-200/60 dark:border-night-border">
                    <div className="text-[11px] text-slate-500 dark:text-slate-400 flex items-center gap-1"><CheckCircle2 size={12} /> Success Rate</div>
                    <div className="text-2xl font-extrabold text-emerald-600 dark:text-emerald-400 mt-1">{sel.successRate}%</div>
                  </div>
                  <div className="bg-slate-50 dark:bg-night-elevated rounded-2xl p-4 border border-slate-200/60 dark:border-night-border">
                    <div className="text-[11px] text-slate-500 dark:text-slate-400 flex items-center gap-1"><Clock size={12} /> Avg Latency</div>
                    <div className="text-2xl font-extrabold text-[#0f2140] dark:text-white mt-1">{sel.avgDurationMs} ms</div>
                  </div>
                  <div className="col-span-2 sm:col-span-1 bg-slate-50 dark:bg-night-elevated rounded-2xl p-4 border border-slate-200/60 dark:border-night-border">
                    <div className="text-[11px] text-slate-500 dark:text-slate-400">Recent Runs</div>
                    <div className="text-2xl font-extrabold text-[#0f2140] dark:text-white mt-1">{sel.recentExecutions}</div>
                  </div>
                </div>

                <div>
                  <div className="text-xs font-bold uppercase tracking-wider text-slate-500 dark:text-slate-400 mb-2 flex items-center gap-1.5">
                    <Wrench size={13} /> Bound MCP Tools
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {sel.tools.map((t) => (
                      <span
                        key={t}
                        className="font-mono text-xs font-semibold px-3 py-1.5 rounded-xl bg-blue-50 dark:bg-blue-950/50 text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-blue-800"
                      >
                        {t}
                      </span>
                    ))}
                  </div>
                </div>

                <div className="text-xs text-slate-400 dark:text-slate-500 pt-2 border-t border-slate-100 dark:border-night-border">
                  Total executions (including synthetic baseline): <span className="font-mono font-semibold">{sel.totalExecutions}</span>
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
