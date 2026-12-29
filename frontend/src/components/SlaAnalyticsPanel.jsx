import { useEffect, useState } from "react"
import { Link } from "react-router-dom"
import { Clock, AlertTriangle, CheckCircle2, XCircle, RefreshCw, ArrowRight, Users } from "lucide-react"
import { getAdminSlaAnalytics } from "../services/adminApi"
import { connectScopedSse } from "../services/sseClient"
import Badge from "./ui/Badge"
import Button from "./ui/Button"

export default function SlaAnalyticsPanel() {
  const [data, setData] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [serviceCode, setServiceCode] = useState("")
  const [fromDate, setFromDate] = useState("")
  const [toDate, setToDate] = useState("")

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const res = await getAdminSlaAnalytics({
        serviceCode: serviceCode || undefined,
        fromDate: fromDate || undefined,
        toDate: toDate || undefined,
        page: 0,
        size: 10,
      })
      setData(res)
    } catch (err) {
      setError(err.message || "Unable to load SLA analytics.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [serviceCode])

  useEffect(() => {
    let fallbackTimer = null
    const stopFallback = () => {
      if (fallbackTimer) { clearInterval(fallbackTimer); fallbackTimer = null }
    }
    const startFallback = () => {
      if (fallbackTimer) return
      fallbackTimer = setInterval(() => {
        if (document.visibilityState === "visible") load()
      }, 30_000)
    }
    const disconnect = connectScopedSse("/events/admin", {
      onEvent: () => load(),
      onStatusChange: (status) => {
        if (status === "connected") stopFallback()
        else if (status === "fallback" || status === "disconnected") startFallback()
      },
      onRevoked: () => stopFallback(),
    })
    return () => {
      disconnect()
      stopFallback()
    }
  }, [serviceCode, fromDate, toDate])

  const kpis = data
    ? [
        { label: "Total Applications", value: data.totalApplications, icon: Clock, tone: "text-blue-500" },
        { label: "Within SLA", value: data.withinSlaCount, icon: CheckCircle2, tone: "text-emerald-500" },
        { label: "At Risk", value: data.atRiskCount, icon: AlertTriangle, tone: "text-amber-500" },
        { label: "Overdue", value: data.overdueCount, icon: XCircle, tone: "text-rose-500" },
        { label: "Completed Within SLA", value: `${data.completedWithinSlaPct}%`, icon: CheckCircle2, tone: "text-indigo-500" },
      ]
    : []

  return (
    <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-5">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 className="font-bold text-base text-[#0f2140] dark:text-white flex items-center gap-2">
            <Clock size={17} className="text-blue-600 dark:text-blue-400" />
            Operational SLA Analytics
          </h2>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Internal SAMANVAY operational targets (not official government timelines). DRAFT applications are excluded.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <select
            value={serviceCode}
            onChange={(e) => setServiceCode(e.target.value)}
            className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
          >
            <option value="">All Services</option>
            <option value="AADHAAR">AADHAAR</option>
            <option value="PAN">PAN</option>
            <option value="VOTER_ID">VOTER_ID</option>
          </select>
          <input
            type="date"
            value={fromDate}
            onChange={(e) => setFromDate(e.target.value)}
            aria-label="From date"
            className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
          />
          <input
            type="date"
            value={toDate}
            onChange={(e) => setToDate(e.target.value)}
            aria-label="To date"
            className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
          />
          <Button size="sm" variant="secondary" onClick={load} disabled={loading}>
            <RefreshCw size={13} /> Apply
          </Button>
        </div>
      </div>

      {error && (
        <div className="p-3 rounded-xl bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-800 text-xs text-rose-700 dark:text-rose-300">
          {error}
        </div>
      )}

      {data?.datasetTruncated && (
        <div className="p-3 rounded-xl bg-amber-50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 text-xs text-amber-800 dark:text-amber-300 flex items-start gap-2">
          <AlertTriangle size={14} className="shrink-0 mt-0.5" />
          <span>
            <strong>Partial analytics:</strong> processed {data.processedApplicationCount} of {data.totalMatchingApplicationCount} matching applications. Narrow the date range or service filter for complete SLA statistics.
          </span>
        </div>
      )}

      {loading && !data ? (
        <div className="text-xs text-slate-500 py-4">Computing SLA metrics from PostgreSQL...</div>
      ) : data ? (
        <>
          <div className="grid grid-cols-2 lg:grid-cols-5 gap-3">
            {kpis.map((k) => (
              <div key={k.label} className="rounded-xl border border-slate-200/70 dark:border-night-border bg-slate-50/70 dark:bg-night-elevated p-3.5">
                <div className="flex items-center justify-between text-[11px] text-slate-500 dark:text-slate-400">
                  <span>{k.label}</span>
                  <k.icon size={14} className={k.tone} />
                </div>
                <div className="text-xl font-extrabold text-[#0f2140] dark:text-white mt-1">{k.value}</div>
              </div>
            ))}
          </div>

          <div className="grid md:grid-cols-3 gap-3 text-xs">
            <div className="rounded-xl border border-slate-200/60 dark:border-night-border p-3 bg-slate-50/50 dark:bg-night-elevated/50">
              <div className="text-slate-400">Avg Time to First Action</div>
              <div className="font-bold text-sm text-slate-800 dark:text-white mt-0.5">
                {data.avgTimeToFirstActionHours != null ? `${data.avgTimeToFirstActionHours} h` : "—"}
              </div>
            </div>
            <div className="rounded-xl border border-slate-200/60 dark:border-night-border p-3 bg-slate-50/50 dark:bg-night-elevated/50">
              <div className="text-slate-400">Avg Verification Duration</div>
              <div className="font-bold text-sm text-slate-800 dark:text-white mt-0.5">
                {data.avgVerificationDurationHours != null ? `${data.avgVerificationDurationHours} h` : "—"}
              </div>
            </div>
            <div className="rounded-xl border border-slate-200/60 dark:border-night-border p-3 bg-slate-50/50 dark:bg-night-elevated/50">
              <div className="text-slate-400">Avg Platform Processing</div>
              <div className="font-bold text-sm text-slate-800 dark:text-white mt-0.5">
                {data.avgPlatformProcessingHours != null ? `${data.avgPlatformProcessingHours} h` : "—"}
              </div>
            </div>
          </div>

          <div className="grid lg:grid-cols-2 gap-4">
            {/* Service Breakdown */}
            <div className="space-y-2">
              <div className="text-xs font-bold uppercase tracking-wide text-slate-400">Service Breakdown</div>
              <div className="overflow-x-auto rounded-xl border border-slate-200/70 dark:border-night-border">
                <table className="w-full text-xs">
                  <thead className="bg-slate-50 dark:bg-night-elevated text-slate-500">
                    <tr>
                      <th className="text-left px-3 py-2">Service</th>
                      <th className="text-right px-2 py-2">Total</th>
                      <th className="text-right px-2 py-2">Draft</th>
                      <th className="text-right px-2 py-2">At Risk</th>
                      <th className="text-right px-2 py-2">Overdue</th>
                      <th className="text-right px-3 py-2">Done %</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-night-border">
                    {(data.serviceBreakdown || []).map((b) => (
                      <tr key={b.serviceCode}>
                        <td className="px-3 py-2 font-semibold dark:text-white">{b.serviceCode}</td>
                        <td className="px-2 py-2 text-right">{b.totalApplications}</td>
                        <td className="px-2 py-2 text-right text-slate-400">{b.excludedDraftCount}</td>
                        <td className="px-2 py-2 text-right text-amber-600 dark:text-amber-400">{b.atRiskCount}</td>
                        <td className="px-2 py-2 text-right text-rose-600 dark:text-rose-400">{b.overdueCount}</td>
                        <td className="px-3 py-2 text-right font-semibold">{b.completedWithinSlaPct}%</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>

            {/* Operator Workload */}
            <div className="space-y-2">
              <div className="text-xs font-bold uppercase tracking-wide text-slate-400 flex items-center gap-1">
                <Users size={12} /> Operator Workload
              </div>
              {(data.operatorWorkload || []).length === 0 ? (
                <div className="text-xs text-slate-400 p-4 rounded-xl border border-dashed border-slate-200 dark:border-night-border text-center">
                  No assigned operator workload yet.
                </div>
              ) : (
                <div className="overflow-x-auto rounded-xl border border-slate-200/70 dark:border-night-border">
                  <table className="w-full text-xs">
                    <thead className="bg-slate-50 dark:bg-night-elevated text-slate-500">
                      <tr>
                        <th className="text-left px-3 py-2">Operator</th>
                        <th className="text-right px-2 py-2">Active</th>
                        <th className="text-right px-2 py-2">Overdue</th>
                        <th className="text-right px-3 py-2">Completed</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100 dark:divide-night-border">
                      {data.operatorWorkload.map((w) => (
                        <tr key={w.operatorId}>
                          <td className="px-3 py-2 font-semibold dark:text-white">{w.operatorName}</td>
                          <td className="px-2 py-2 text-right">{w.activeAssignedCount}</td>
                          <td className="px-2 py-2 text-right text-rose-600 dark:text-rose-400">{w.overdueAssignedCount}</td>
                          <td className="px-3 py-2 text-right">{w.completedCount}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>

          {Array.isArray(data.stageBreakdown) && data.stageBreakdown.length > 0 && (
            <div className="space-y-2">
              <div className="text-xs font-bold uppercase tracking-wide text-slate-400">Stage-Wise SLA Breakdown</div>
              <div className="overflow-x-auto rounded-xl border border-slate-200/70 dark:border-night-border">
                <table className="w-full text-xs">
                  <thead className="bg-slate-50 dark:bg-night-elevated text-slate-500">
                    <tr>
                      <th className="text-left px-3 py-2">Stage</th>
                      <th className="text-right px-2 py-2">Entered</th>
                      <th className="text-right px-2 py-2">Not Entered</th>
                      <th className="text-right px-2 py-2">Missing Data</th>
                      <th className="text-right px-2 py-2">Within</th>
                      <th className="text-right px-2 py-2">At Risk</th>
                      <th className="text-right px-2 py-2">Overdue</th>
                      <th className="text-right px-3 py-2">Policy Off</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100 dark:divide-night-border">
                    {data.stageBreakdown.map((s) => (
                      <tr key={s.stage}>
                        <td className="px-3 py-2 font-semibold dark:text-white">{s.stage}</td>
                        <td className="px-2 py-2 text-right">{s.enteredCount}</td>
                        <td className="px-2 py-2 text-right text-slate-400">{s.notEnteredCount}</td>
                        <td className="px-2 py-2 text-right text-amber-600 dark:text-amber-400">{s.missingTimestampCount || 0}</td>
                        <td className="px-2 py-2 text-right text-emerald-600 dark:text-emerald-400">{s.withinSlaCount}</td>
                        <td className="px-2 py-2 text-right text-amber-600 dark:text-amber-400">{s.atRiskCount}</td>
                        <td className="px-2 py-2 text-right text-rose-600 dark:text-rose-400">{s.overdueCount}</td>
                        <td className="px-3 py-2 text-right text-slate-400">{s.inactivePolicyCount}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          )}

          {(data.atRiskApplications?.length > 0 || data.overdueApplications?.length > 0) && (
            <div className="grid lg:grid-cols-2 gap-4 pt-2 border-t border-slate-100 dark:border-night-border">
              {[
                { title: "At-Risk Applications", items: data.atRiskApplications || [], tone: "warning" },
                { title: "Overdue Applications", items: data.overdueApplications || [], tone: "error" },
              ].map((group) => (
                <div key={group.title} className="space-y-2">
                  <div className="text-xs font-bold uppercase tracking-wide text-slate-400">{group.title}</div>
                  {group.items.length === 0 ? (
                    <div className="text-xs text-slate-400">None.</div>
                  ) : (
                    group.items.map((item) => (
                      <Link
                        key={item.applicationId}
                        to="/admin/queue"
                        className="flex items-center justify-between gap-2 p-2.5 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/70 dark:border-night-border hover:border-blue-400 text-xs transition-colors"
                      >
                        <div className="min-w-0">
                          <div className="font-mono font-semibold text-slate-800 dark:text-white truncate">
                            {item.serviceCode} · {item.applicationReference}
                          </div>
                          <div className="text-[11px] text-slate-500">
                            {item.effectiveElapsedHours}h / {item.targetHours}h target
                            {item.pausedHours > 0 ? ` (paused ${item.pausedHours}h)` : ""}
                          </div>
                        </div>
                        <div className="flex items-center gap-1.5 shrink-0">
                          <Badge tone={group.tone}>{item.slaState}</Badge>
                          <ArrowRight size={12} className="text-slate-400" />
                        </div>
                      </Link>
                    ))
                  )}
                </div>
              ))}
            </div>
          )}
        </>
      ) : null}
    </div>
  )
}
