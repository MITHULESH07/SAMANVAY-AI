import { useEffect, useState } from "react"
import {
  getAdminOperators,
  createAdminAssignment,
  updateAdminAssignment,
  deactivateAdminAssignment,
} from "../../services/adminApi"
import { UserCheck, Plus, ShieldCheck, XCircle, RefreshCw } from "lucide-react"
import Badge from "../../components/ui/Badge"
import Button from "../../components/ui/Button"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"

const SERVICES = ["AADHAAR", "PAN", "VOTER_ID"]
const ALL_PERMISSIONS = [
  "VIEW_APPLICATIONS",
  "VERIFY_DOCUMENTS",
  "UPDATE_STATUS",
  "REQUEST_INFORMATION",
  "APPROVE_APPLICATION",
  "REJECT_APPLICATION",
]

export default function Assignments() {
  const [operators, setOperators] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [success, setSuccess] = useState(null)
  const [operatorId, setOperatorId] = useState("")
  const [serviceCode, setServiceCode] = useState("AADHAAR")
  const [permissions, setPermissions] = useState([
    "VIEW_APPLICATIONS",
    "VERIFY_DOCUMENTS",
    "UPDATE_STATUS",
    "REQUEST_INFORMATION",
    "APPROVE_APPLICATION",
    "REJECT_APPLICATION",
  ])
  const [saving, setSaving] = useState(false)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const res = await getAdminOperators()
      const list = Array.isArray(res?.operators) ? res.operators : []
      setOperators(list)
      if (!operatorId && list.length > 0) setOperatorId(list[0].id)
    } catch (err) {
      setError(err.message || "Failed to load operators. Administrator privileges required.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [])

  const togglePerm = (perm) => {
    setPermissions((prev) =>
      prev.includes(perm) ? prev.filter((p) => p !== perm) : [...prev, perm]
    )
  }

  const handleAssign = async (e) => {
    e.preventDefault()
    if (!operatorId) return
    setSaving(true)
    setError(null)
    setSuccess(null)
    try {
      await createAdminAssignment({ operatorId, serviceCode, permissions })
      setSuccess(`Assigned ${serviceCode} to operator ${operatorId}.`)
      await load()
    } catch (err) {
      setError(err.message || "Failed to create assignment.")
    } finally {
      setSaving(false)
    }
  }

  const handleDeactivate = async (id) => {
    setError(null)
    setSuccess(null)
    try {
      await deactivateAdminAssignment(id)
      setSuccess("Assignment deactivated.")
      await load()
    } catch (err) {
      setError(err.message || "Failed to deactivate assignment.")
    }
  }

  const handleReactivate = async (id) => {
    setError(null)
    setSuccess(null)
    try {
      await updateAdminAssignment(id, { active: true })
      setSuccess("Assignment reactivated.")
      await load()
    } catch (err) {
      setError(err.message || "Failed to reactivate assignment.")
    }
  }

  return (
    <div className="max-w-7xl mx-auto px-4 md:px-6 py-8 space-y-6">
      <SectionHeader
        title="Operator Service Assignments"
        description="Assign operators to Aadhaar, PAN, or Voter ID with explicit verification permissions."
        actions={
          <Button variant="secondary" size="sm" onClick={load}>
            <RefreshCw size={14} /> Refresh
          </Button>
        }
      />

      {error && <ErrorBanner message={error} />}
      {success && (
        <div className="p-3.5 rounded-2xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-sm text-emerald-700 dark:text-emerald-300 flex items-center gap-2">
          <ShieldCheck size={16} /> {success}
        </div>
      )}

      {/* Assign Form */}
      <form
        onSubmit={handleAssign}
        className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-4"
      >
        <div className="text-sm font-bold text-[#0f2140] dark:text-white flex items-center gap-2">
          <Plus size={16} className="text-violet-600" /> Assign Service to Operator
        </div>
        <div className="grid md:grid-cols-2 gap-4">
          <div>
            <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">Operator</label>
            <select
              value={operatorId}
              onChange={(e) => setOperatorId(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
            >
              {operators.map((op) => (
                <option key={op.id} value={op.id}>
                  {op.fullName || op.email} ({op.email})
                </option>
              ))}
            </select>
          </div>
          <div>
            <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">Government Service</label>
            <select
              value={serviceCode}
              onChange={(e) => setServiceCode(e.target.value)}
              className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
            >
              {SERVICES.map((s) => (
                <option key={s} value={s}>{s}</option>
              ))}
            </select>
          </div>
        </div>
        <div>
          <div className="text-xs font-semibold text-slate-600 dark:text-slate-300 mb-2">Permissions</div>
          <div className="flex flex-wrap gap-2">
            {ALL_PERMISSIONS.map((perm) => {
              const checked = permissions.includes(perm)
              return (
                <button
                  key={perm}
                  type="button"
                  onClick={() => togglePerm(perm)}
                  className={`px-3 py-1.5 rounded-full text-xs font-semibold border transition-colors ${
                    checked
                      ? "bg-violet-600 text-white border-violet-600"
                      : "bg-slate-50 dark:bg-night-elevated text-slate-600 dark:text-slate-300 border-slate-200 dark:border-night-border"
                  }`}
                >
                  {perm}
                </button>
              )
            })}
          </div>
        </div>
        <Button type="submit" disabled={saving || !operatorId || permissions.length === 0}>
          {saving ? "Saving..." : "Create Assignment"}
        </Button>
      </form>

      {/* Operators List */}
      <div className="space-y-4">
        {loading ? (
          <div className="text-sm text-slate-500 py-6">Loading operators...</div>
        ) : operators.length === 0 ? (
          <div className="text-sm text-slate-500 py-6">No OPERATOR accounts found.</div>
        ) : (
          operators.map((op) => (
            <div
              key={op.id}
              className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-3"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-3">
                  <div className="w-10 h-10 rounded-xl bg-violet-100 dark:bg-violet-950/60 text-violet-700 dark:text-violet-300 flex items-center justify-center">
                    <UserCheck size={18} />
                  </div>
                  <div>
                    <div className="font-bold text-sm text-[#0f2140] dark:text-white">{op.fullName || op.email}</div>
                    <div className="text-xs text-slate-500 dark:text-slate-400 font-mono">
                      {op.id} · {op.email}
                    </div>
                  </div>
                </div>
                <Badge tone={op.accountStatus === "ACTIVE" ? "success" : "error"}>{op.accountStatus}</Badge>
              </div>

              {op.assignments?.length > 0 ? (
                <div className="grid md:grid-cols-2 lg:grid-cols-3 gap-3 pt-2">
                  {op.assignments.map((a) => (
                    <div
                      key={a.id}
                      className="p-3.5 rounded-xl border border-slate-200/70 dark:border-night-border bg-slate-50/70 dark:bg-night-elevated/60 space-y-2"
                    >
                      <div className="flex items-center justify-between">
                        <span className="font-bold text-xs text-[#0f2140] dark:text-white">{a.serviceCode}</span>
                        <Badge tone={a.active ? "success" : "neutral"}>{a.active ? "ACTIVE" : "INACTIVE"}</Badge>
                      </div>
                      <div className="flex flex-wrap gap-1">
                        {a.permissions.map((pm) => (
                          <span key={pm} className="text-[10px] font-mono px-1.5 py-0.5 rounded bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border text-slate-600 dark:text-slate-300">
                            {pm}
                          </span>
                        ))}
                      </div>
                      <div className="text-[10px] text-slate-400">Assigned by {a.assignedBy}</div>
                      <div className="pt-1">
                        {a.active ? (
                          <button
                            type="button"
                            onClick={() => handleDeactivate(a.id)}
                            className="inline-flex items-center gap-1 text-xs font-semibold text-rose-600 dark:text-rose-400 hover:underline"
                          >
                            <XCircle size={12} /> Deactivate
                          </button>
                        ) : (
                          <button
                            type="button"
                            onClick={() => handleReactivate(a.id)}
                            className="inline-flex items-center gap-1 text-xs font-semibold text-emerald-600 dark:text-emerald-400 hover:underline"
                          >
                            <ShieldCheck size={12} /> Reactivate
                          </button>
                        )}
                      </div>
                    </div>
                  ))}
                </div>
              ) : (
                <div className="text-xs text-slate-400 italic">No service assignments yet.</div>
              )}
            </div>
          ))
        )}
      </div>
    </div>
  )
}
