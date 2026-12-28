import { useEffect, useState } from "react"
import { getAdminHealth, getAdminDashboard } from "../../services/adminApi"
import { RotateCcw, HeartPulse } from "lucide-react"
import Button from "../../components/ui/Button"
import Badge from "../../components/ui/Badge"
import { CardSkeleton } from "../../components/ui/Skeleton"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"
import { cn } from "../../utils/cn"

export default function AdminHealth() {
  const [health, setHealth] = useState(null)
  const [dash, setDash] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const [h, d] = await Promise.all([getAdminHealth(), getAdminDashboard()])
      setHealth(h)
      setDash(d)
    } catch (err) {
      setError(err.message || "Failed to fetch system health telemetry.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [])

  const components = health?.components || []
  const max = components.length ? Math.max(...components.map((c) => c.latencyMs || 1), 1) : 1
  const toneOf = (s) =>
    (s === "UP" || s === "Healthy") ? "success" : (s === "DOWN" || s === "Offline") ? "error" : "warning"
  const barColorOf = (s) =>
    (s === "UP" || s === "Healthy") ? "bg-emerald-500" : (s === "DOWN" || s === "Offline") ? "bg-rose-500" : "bg-amber-500"

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Live Diagnostics"
        title="System Health"
        description="Real-time actuator health probes and response latency across all Spring Boot microservices and Python sidecars (10s cache)."
        actions={
          <>
            {health && (
              <Badge tone={toneOf(health.status)} dot pulse={health.status === "UP" || health.status === "Healthy"}>
                {health.status}
              </Badge>
            )}
            <Button size="sm" variant="secondary" onClick={load}>
              <RotateCcw size={13} />
              Refresh
            </Button>
          </>
        }
      />

      {error && <ErrorBanner message={error} onRetry={load} />}

      {loading && !health ? (
        <div className="grid lg:grid-cols-2 gap-5">
          <CardSkeleton lines={6} />
          <CardSkeleton lines={6} />
        </div>
      ) : (
        <div className="grid lg:grid-cols-2 gap-5">
          <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
            <div className="flex items-center gap-2 font-bold text-sm text-[#0f2140] dark:text-white pb-3 border-b border-slate-100 dark:border-night-border">
              <HeartPulse size={16} className="text-emerald-500" />
              Component Status ({components.length})
            </div>
            <div className="mt-3 divide-y divide-slate-100 dark:divide-night-border">
              {components.map((c) => (
                <div key={c.name} className="py-2.5 flex items-center justify-between gap-2 text-xs">
                  <div className="min-w-0">
                    <div className="font-medium text-slate-800 dark:text-slate-100 truncate">{c.name}</div>
                    {(c.details || c.error) && (
                      <div className="text-[11px] text-slate-400 truncate">{c.error || c.details}</div>
                    )}
                  </div>
                  <div className="flex items-center gap-2 shrink-0">
                    <Badge tone={toneOf(c.status)} dot>{c.status}</Badge>
                    <span className="font-mono text-slate-500 dark:text-slate-400 w-12 text-right">{c.latencyMs}ms</span>
                  </div>
                </div>
              ))}
            </div>
          </div>

          <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft flex flex-col">
            <div className="font-bold text-sm text-[#0f2140] dark:text-white pb-3 border-b border-slate-100 dark:border-night-border">
              Response Latency (ms)
            </div>
            <div className="mt-4 space-y-3 flex-1">
              {components.map((c) => {
                const pct = Math.max(4, Math.round(((c.latencyMs || 0) / max) * 100))
                return (
                  <div key={c.name} className="flex items-center gap-3 text-[11px]">
                    <span className="w-40 sm:w-44 truncate text-slate-600 dark:text-slate-300 font-medium">{c.name}</span>
                    <div className="flex-1 h-2.5 bg-slate-100 dark:bg-night-elevated rounded-full overflow-hidden">
                      <div className={cn("h-full rounded-full transition-all duration-500", barColorOf(c.status))} style={{ width: `${pct}%` }} />
                    </div>
                    <span className="font-mono font-semibold w-12 text-right text-slate-700 dark:text-slate-200">{c.latencyMs}ms</span>
                  </div>
                )
              })}
            </div>
            {dash && (
              <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400 mt-5 pt-3 border-t border-slate-100 dark:border-night-border">
                active={dash.activeRequests} · completedToday={dash.completedToday} · live={dash.liveRequests}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  )
}
