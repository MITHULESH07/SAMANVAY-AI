import { useEffect, useMemo, useState } from "react"
import { Link } from "react-router-dom"
import { getAdminRequests } from "../../services/adminApi"
import { Search, RotateCcw, Workflow, ArrowRight } from "lucide-react"
import Button from "../../components/ui/Button"
import Badge from "../../components/ui/Badge"
import { CardSkeleton } from "../../components/ui/Skeleton"
import EmptyState from "../../components/ui/EmptyState"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"
import { cn } from "../../utils/cn"

const FILTERS = ["ALL", "COMPLETED", "RUNNING", "READY_FOR_REVIEW", "FAILED"]

export default function AdminRequests() {
  const [reqs, setReqs] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [search, setSearch] = useState("")
  const [statusFilter, setStatusFilter] = useState("ALL")

  const lastCitizen = (() => {
    try { return localStorage.getItem("samanvay_last_request") } catch { return null }
  })()

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const data = await getAdminRequests()
      setReqs(Array.isArray(data) ? data : [])
    } catch (err) {
      setError(err.message || "Failed to load orchestration requests.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [])

  const filtered = useMemo(() => {
    return reqs.filter((r) => {
      if (statusFilter !== "ALL" && r.status !== statusFilter) return false
      if (search.trim()) {
        const hay = `${r.requestId || ""} ${r.query || ""} ${r.intent || ""} ${r.city || ""}`.toLowerCase()
        if (!hay.includes(search.trim().toLowerCase())) return false
      }
      return true
    })
  }, [reqs, search, statusFilter])

  const toneOf = (s) =>
    s === "COMPLETED" ? "success" : s === "FAILED" ? "error" : s === "RUNNING" ? "info" : "warning"

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Request Monitor"
        title="Orchestration Requests"
        description="Inspect every citizen request, live SSE event log, agent execution trace, and tool latency."
        actions={
          <Button size="sm" variant="secondary" onClick={load}>
            <RotateCcw size={13} />
            Refresh
          </Button>
        }
      />

      <div className="flex flex-col sm:flex-row gap-3 items-stretch sm:items-center justify-between">
        <div className="relative flex-1 max-w-md">
          <Search size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search request ID, query, intent, or city..."
            className="w-full pl-9 pr-4 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-white dark:bg-night-surface dark:text-white focus:border-violet-500 outline-none"
          />
        </div>
        <div className="flex gap-1.5 overflow-x-auto pb-1 sm:pb-0">
          {FILTERS.map((f) => (
            <button
              key={f}
              type="button"
              onClick={() => setStatusFilter(f)}
              className={cn(
                "px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors",
                statusFilter === f
                  ? "bg-violet-700 dark:bg-violet-600 text-white"
                  : "bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border text-slate-600 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-night-elevated"
              )}
            >
              {f === "ALL" ? "All" : f.replace(/_/g, " ")}
            </button>
          ))}
        </div>
      </div>

      {error && <ErrorBanner message={error} onRetry={load} />}

      {loading ? (
        <div className="space-y-3">
          <CardSkeleton lines={2} />
          <CardSkeleton lines={2} />
        </div>
      ) : filtered.length === 0 ? (
        <EmptyState
          icon={Workflow}
          title={reqs.length === 0 ? "No requests yet" : "No matching requests"}
          description="Submit a request in Citizen Portal to generate a live orchestration trace."
          action={
            reqs.length === 0 ? (
              <Link to="/citizen"><Button size="sm">Go to Citizen Portal</Button></Link>
            ) : (
              <Button size="sm" variant="secondary" onClick={() => { setSearch(""); setStatusFilter("ALL") }}>
                Clear Filters
              </Button>
            )
          }
        />
      ) : (
        <div className="space-y-3">
          {filtered.map((r) => (
            <Link
              key={r.requestId}
              to={`/admin/requests/${encodeURIComponent(r.requestId)}`}
              className="block bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 sm:p-5 shadow-soft hover:shadow-md hover:border-violet-300 dark:hover:border-violet-700 transition-all"
            >
              <div className="flex justify-between items-center gap-2 flex-wrap">
                <div className="flex items-center gap-2">
                  <span className="font-mono text-sm font-bold text-[#0f2140] dark:text-white">{r.requestId}</span>
                  {r.requestId === lastCitizen && <Badge tone="admin">Latest Citizen Run</Badge>}
                </div>
                <Badge tone={toneOf(r.status)} dot pulse={r.status === "RUNNING"}>
                  {r.status}
                </Badge>
              </div>
              <p className="text-sm text-slate-600 dark:text-slate-300 mt-1.5 line-clamp-2">
                “{r.query || "—"}”
              </p>
              <div className="flex items-center justify-between gap-3 mt-3 text-xs text-slate-500 dark:text-slate-400 font-mono flex-wrap">
                <span>
                  {r.intent} • {r.city || "Chennai"} • {((r.durationMs || 0) / 1000).toFixed(1)}s • {r.toolCalls} tools • {r.tasks} tasks
                </span>
                <span className="inline-flex items-center gap-1 font-sans font-semibold text-violet-600 dark:text-violet-400">
                  Inspect trace <ArrowRight size={13} />
                </span>
              </div>
            </Link>
          ))}
        </div>
      )}
    </div>
  )
}
