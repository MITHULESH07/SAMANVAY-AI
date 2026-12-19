import { useEffect, useState } from "react"
import { getServices } from "../../services/api"
import { ArrowDown, Building2 } from "lucide-react"
import Badge from "../../components/ui/Badge"
import { CardSkeleton } from "../../components/ui/Skeleton"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"

export default function AdminServices() {
  const [services, setServices] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const data = await getServices()
      setServices(Array.isArray(data) ? data : [])
    } catch (err) {
      setError(err.message || "Failed to load service registry.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    load()
  }, [])

  return (
    <div className="max-w-6xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Department Connectors"
        title="Service Registry"
        description="Every department entry below is SIMULATED in the demo backend — no live Government of India integration."
      />

      {error && <ErrorBanner message={error} onRetry={load} />}

      {loading ? (
        <div className="grid md:grid-cols-2 gap-4">
          <CardSkeleton lines={4} />
          <CardSkeleton lines={4} />
        </div>
      ) : (
        <div className="grid md:grid-cols-2 gap-5">
          {services.map((s) => (
            <div
              key={s.name}
              className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-6 shadow-soft flex flex-col items-center text-center gap-2"
            >
              <div className="w-10 h-10 rounded-xl bg-indigo-50 dark:bg-indigo-950/50 text-indigo-600 dark:text-indigo-400 flex items-center justify-center">
                <Building2 size={20} />
              </div>
              <div className="font-bold text-base text-[#0f2140] dark:text-white">{s.dept}</div>
              <ArrowDown size={14} className="text-slate-300 dark:text-slate-600" />
              <div className="font-mono text-xs font-semibold bg-blue-50 dark:bg-night-elevated border border-blue-200 dark:border-night-border text-blue-700 dark:text-blue-300 rounded-lg px-3 py-1">
                {s.connector}
              </div>
              <ArrowDown size={14} className="text-slate-300 dark:text-slate-600" />
              <div className="flex flex-wrap justify-center gap-1.5">
                {(s.tools || []).map((t) => (
                  <span key={t} className="font-mono text-[11px] px-2 py-0.5 rounded bg-slate-100 dark:bg-night-elevated text-slate-700 dark:text-slate-200">
                    {t}
                  </span>
                ))}
              </div>
              <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono mt-1">{s.api}</div>
              <div className="mt-2">
                <Badge tone="warning">SIMULATED</Badge>
              </div>
            </div>
          ))}
        </div>
      )}
    </div>
  )
}
