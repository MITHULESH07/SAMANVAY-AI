import { useEffect, useMemo, useState } from "react"
import { getAdminTools } from "../../services/adminApi"
import { Search, Wrench } from "lucide-react"
import Badge from "../../components/ui/Badge"
import { CardSkeleton } from "../../components/ui/Skeleton"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"

function toolAgent(name) {
  if (name === "verify_identity") return "Identity Agent"
  if (name === "get_required_documents") return "Document Agent"
  if (name === "update_address" || name === "apply_income_certificate") return "Government Service Agent"
  if (name === "get_scheme_eligibility") return "Eligibility Agent"
  if (name === "search_knowledge") return "RAG Agent"
  return "Status Agent"
}

export default function AdminTools() {
  const [tools, setTools] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [search, setSearch] = useState("")

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const data = await getAdminTools()
      setTools(Array.isArray(data) ? data : [])
    } catch (err) {
      setError(err.message || "Failed to load MCP tool registry.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [])

  const filtered = useMemo(() => {
    if (!search.trim()) return tools
    const q = search.trim().toLowerCase()
    return tools.filter(
      (t) =>
        (t.name || "").toLowerCase().includes(q) ||
        (t.description || "").toLowerCase().includes(q) ||
        (t.connector || "").toLowerCase().includes(q)
    )
  }, [tools, search])

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Central Tool Layer"
        title="MCP Tool Registry"
        description="Standardized execution boundary: Specialist Agent → MCP Tool → Connector → Mock Government API."
      />

      <div className="relative max-w-md">
        <Search size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
        <input
          type="text"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Filter tools by name or connector..."
          className="w-full pl-9 pr-4 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-white dark:bg-night-surface dark:text-white focus:border-violet-500 outline-none"
        />
      </div>

      {error && <ErrorBanner message={error} onRetry={load} />}

      {loading ? (
        <div className="grid md:grid-cols-2 lg:grid-cols-3 gap-4">
          <CardSkeleton lines={4} />
          <CardSkeleton lines={4} />
          <CardSkeleton lines={4} />
        </div>
      ) : (
        <div className="grid md:grid-cols-2 lg:grid-cols-3 gap-4">
          {filtered.map((t) => (
            <div
              key={t.name}
              className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft hover:shadow-md transition-all flex flex-col gap-3"
            >
              <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2 min-w-0">
                  <div className="w-8 h-8 rounded-lg bg-amber-50 dark:bg-amber-950/50 text-amber-600 dark:text-amber-400 flex items-center justify-center shrink-0">
                    <Wrench size={15} />
                  </div>
                  <div className="font-mono text-sm font-bold text-[#0f2140] dark:text-white truncate">{t.name}</div>
                </div>
                <Badge tone="success" dot>{t.status}</Badge>
              </div>
              <p className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed flex-1">
                {t.description}
              </p>
              <div className="text-xs space-y-1.5 pt-2 border-t border-slate-100 dark:border-night-border">
                <div className="flex justify-between gap-2">
                  <span className="text-slate-400">Agent</span>
                  <span className="font-semibold text-slate-800 dark:text-slate-100">{toolAgent(t.name)}</span>
                </div>
                <div className="flex justify-between gap-2">
                  <span className="text-slate-400">Connector</span>
                  <span className="font-mono text-[11px] px-2 py-0.5 rounded bg-blue-50 dark:bg-night-elevated text-blue-700 dark:text-blue-300 border border-blue-200/70 dark:border-night-border">
                    {t.connector}
                  </span>
                </div>
                <div className="flex justify-between gap-2 font-mono text-[11px] text-slate-500 dark:text-slate-400 pt-1">
                  <span>{t.totalCalls} calls</span>
                  <span>{t.avgLatencyMs} ms</span>
                  <span className="text-emerald-600 dark:text-emerald-400">{t.successRate}% ok</span>
                </div>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  )
}
