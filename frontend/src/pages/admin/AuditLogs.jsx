import { useEffect, useState } from "react"
import { getAdminAuditLogs } from "../../services/adminApi"
import { RefreshCw, Search, ShieldAlert } from "lucide-react"
import Badge from "../../components/ui/Badge"
import Button from "../../components/ui/Button"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"

export default function AuditLogs() {
  const [logs, setLogs] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [search, setSearch] = useState("")
  const [outcomeFilter, setOutcomeFilter] = useState("")

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const res = await getAdminAuditLogs(200)
      setLogs(Array.isArray(res?.auditLogs) ? res.auditLogs : Array.isArray(res?.logs) ? res.logs : [])
    } catch (err) {
      setError(err.message || "Unable to load security audit logs. Administrator privileges required.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [])

  const filtered = logs.filter((l) => {
    const q = search.trim().toLowerCase()
    const matchSearch = !q
      || String(l.actorId || "").toLowerCase().includes(q)
      || String(l.action || "").toLowerCase().includes(q)
      || String(l.resourceId || "").toLowerCase().includes(q)
    const matchOutcome = !outcomeFilter || String(l.outcome || "").toUpperCase() === outcomeFilter
    return matchSearch && matchOutcome
  })

  return (
    <div className="max-w-7xl mx-auto px-4 md:px-6 py-8 space-y-6">
      <SectionHeader
        title="Security Audit Logs"
        description="Read-only trail of authentication events, role changes, assignment updates, and unauthorized access attempts."
        actions={
          <Button variant="secondary" size="sm" onClick={load}>
            <RefreshCw size={14} /> Refresh
          </Button>
        }
      />
      {error && <ErrorBanner message={error} />}

      <div className="flex flex-wrap gap-3 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 shadow-soft">
        <div className="flex-1 min-w-[220px] relative">
          <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Filter by actor ID, event action, or resource ID..."
            className="w-full pl-9 pr-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
          />
        </div>
        <select
          value={outcomeFilter}
          onChange={(e) => setOutcomeFilter(e.target.value)}
          className="px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
        >
          <option value="">All Outcomes</option>
          <option value="SUCCESS">SUCCESS</option>
          <option value="FORBIDDEN">FORBIDDEN</option>
          <option value="INVALID_CREDENTIALS">INVALID_CREDENTIALS</option>
          <option value="CONFLICT_EMAIL">CONFLICT_EMAIL</option>
          <option value="CONFLICT_PHONE">CONFLICT_PHONE</option>
        </select>
      </div>

      <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl overflow-x-auto shadow-soft">
        <table className="min-w-full text-xs">
          <thead className="bg-slate-50 dark:bg-night-elevated uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3 text-left">Timestamp</th>
              <th className="px-4 py-3 text-left">Actor</th>
              <th className="px-4 py-3 text-left">Action</th>
              <th className="px-4 py-3 text-left">Resource</th>
              <th className="px-4 py-3 text-left">Outcome</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 dark:divide-night-border">
            {loading ? (
              <tr><td colSpan={5} className="px-4 py-6 text-center text-slate-500">Loading audit logs...</td></tr>
            ) : filtered.length === 0 ? (
              <tr><td colSpan={5} className="px-4 py-6 text-center text-slate-500"><ShieldAlert size={20} className="mx-auto mb-1 text-slate-300" />No audit entries match filters.</td></tr>
            ) : (
              filtered.map((l) => (
                <tr key={l.id} className="hover:bg-slate-50/70 dark:hover:bg-night-elevated/40">
                  <td className="px-4 py-2.5 font-mono text-slate-500 whitespace-nowrap">
                    {l.timestamp ? new Date(l.timestamp).toLocaleString() : "—"}
                  </td>
                  <td className="px-4 py-2.5 font-mono text-slate-700 dark:text-slate-200">{l.actorId || "anonymous"}</td>
                  <td className="px-4 py-2.5 font-semibold text-[#0f2140] dark:text-white">{l.action}</td>
                  <td className="px-4 py-2.5 font-mono text-slate-500">
                    {l.resourceType ? `${l.resourceType}:${l.resourceId || ""}` : "—"}
                  </td>
                  <td className="px-4 py-2.5">
                    <Badge tone={l.outcome === "SUCCESS" ? "success" : l.outcome === "FORBIDDEN" ? "error" : "warning"}>
                      {l.outcome}
                    </Badge>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </div>
  )
}
