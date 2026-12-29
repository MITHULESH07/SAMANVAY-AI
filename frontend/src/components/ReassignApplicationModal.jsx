import { useEffect, useState } from "react"
import { X, ArrowRightLeft, Loader2, CheckCircle2, History } from "lucide-react"
import {
  getEligibleOperators,
  getReassignmentHistory,
  adminReassignApplication,
} from "../services/adminApi"
import Badge from "./ui/Badge"
import Button from "./ui/Button"

export default function ReassignApplicationModal({ application, open, onClose, onReassigned }) {
  const [operators, setOperators] = useState([])
  const [history, setHistory] = useState([])
  const [targetOperatorId, setTargetOperatorId] = useState("")
  const [reason, setReason] = useState("")
  const [loading, setLoading] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)
  const [success, setSuccess] = useState(null)

  useEffect(() => {
    if (!open || !application?.id) return
    let active = true
    setLoading(true)
    setError(null)
    setSuccess(null)
    setTargetOperatorId("")
    setReason("")

    Promise.all([
      getEligibleOperators(application.id),
      getReassignmentHistory(application.id),
    ])
      .then(([opRes, histRes]) => {
        if (!active) return
        setOperators(Array.isArray(opRes?.operators) ? opRes.operators : [])
        setHistory(Array.isArray(histRes?.history) ? histRes.history : [])
      })
      .catch((err) => {
        if (active) setError(err.message || "Failed to load eligible operators.")
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => { active = false }
  }, [open, application?.id])

  if (!open || !application) return null

  const canSubmit = !submitting && targetOperatorId.trim() !== "" && reason.trim().length >= 5

  const handleConfirm = async (e) => {
    e.preventDefault()
    if (!canSubmit) return
    setSubmitting(true)
    setError(null)
    setSuccess(null)
    try {
      await adminReassignApplication(application.id, {
        newOperatorId: targetOperatorId,
        reason: reason.trim(),
      })
      setSuccess("Application claim reassigned and audited successfully.")
      if (onReassigned) await onReassigned()
      const histRes = await getReassignmentHistory(application.id)
      setHistory(Array.isArray(histRes?.history) ? histRes.history : [])
      setReason("")
    } catch (err) {
      setError(err.message || "Reassignment failed.")
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-950/60 backdrop-blur-sm p-4">
      <div className="w-full max-w-lg bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border rounded-2xl shadow-2xl overflow-hidden">
        <div className="flex items-center justify-between px-5 py-4 border-b border-slate-100 dark:border-night-border">
          <div className="flex items-center gap-2 font-bold text-sm text-[#0f2140] dark:text-white">
            <ArrowRightLeft size={16} className="text-violet-600 dark:text-violet-400" />
            Admin Reassignment Override
          </div>
          <button
            type="button"
            onClick={onClose}
            aria-label="Close reassignment modal"
            className="p-1 rounded-lg hover:bg-slate-100 dark:hover:bg-night-elevated text-slate-500"
          >
            <X size={16} />
          </button>
        </div>

        <form onSubmit={handleConfirm} className="p-5 space-y-4">
          <div className="grid grid-cols-2 gap-2.5 text-xs bg-slate-50 dark:bg-night-elevated border border-slate-200/70 dark:border-night-border rounded-xl p-3">
            <div>
              <div className="text-slate-400">Application</div>
              <div className="font-mono font-bold text-slate-800 dark:text-white">{application.applicationReference}</div>
            </div>
            <div>
              <div className="text-slate-400">Service / Status</div>
              <div className="flex items-center gap-1.5 mt-0.5">
                <Badge tone="info">{application.serviceCode}</Badge>
                <Badge tone="neutral">{application.applicationStatus}</Badge>
              </div>
            </div>
            <div className="col-span-2">
              <div className="text-slate-400">Current Assigned Operator</div>
              <div className="font-semibold text-slate-800 dark:text-white">
                {application.assignedOperatorId || "UNCLAIMED"}
                {application.assignedOperatorName ? ` (${application.assignedOperatorName})` : ""}
              </div>
            </div>
          </div>

          {error && (
            <div className="p-3 rounded-xl bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-800 text-xs text-rose-700 dark:text-rose-300">
              {error}
            </div>
          )}

          {success && (
            <div className="p-3 rounded-xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-xs text-emerald-700 dark:text-emerald-300 flex items-center gap-1.5">
              <CheckCircle2 size={14} /> {success}
            </div>
          )}

          {loading ? (
            <div className="text-xs text-slate-500 flex items-center gap-2 py-3">
              <Loader2 size={14} className="animate-spin" /> Loading eligible operators...
            </div>
          ) : (
            <>
              <div>
                <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                  Target Eligible Operator ({application.serviceCode})
                </label>
                <select
                  value={targetOperatorId}
                  onChange={(e) => setTargetOperatorId(e.target.value)}
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
                  required
                >
                  <option value="">Select eligible operator...</option>
                  {operators.map((op) => (
                    <option key={op.operatorId} value={op.operatorId}>
                      {op.name} ({op.operatorId}) — Active workload: {op.activeWorkloadCount}
                    </option>
                  ))}
                </select>
                {operators.length === 0 && (
                  <p className="text-[11px] text-amber-600 dark:text-amber-400 mt-1">
                    No active operators with VIEW_APPLICATIONS permission are currently assigned to {application.serviceCode}.
                  </p>
                )}
              </div>

              <div>
                <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                  Mandatory Reassignment Reason (min 5 characters)
                </label>
                <textarea
                  rows={3}
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  placeholder="Document why this claim is being explicitly reassigned..."
                  className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
                  required
                />
              </div>
            </>
          )}

          <div className="flex justify-end gap-2 pt-2 border-t border-slate-100 dark:border-night-border">
            <Button type="button" variant="secondary" size="sm" onClick={onClose}>
              Close
            </Button>
            <Button type="submit" size="sm" disabled={!canSubmit}>
              {submitting ? "Reassigning..." : "Confirm Reassignment"}
            </Button>
          </div>
        </form>

        {history.length > 0 && (
          <div className="px-5 pb-5 pt-2 border-t border-slate-100 dark:border-night-border space-y-2 max-h-44 overflow-y-auto">
            <div className="text-[11px] font-bold uppercase tracking-wide text-slate-400 flex items-center gap-1">
              <History size={12} /> Reassignment History
            </div>
            {history.map((h) => (
              <div key={h.id} className="text-[11px] bg-slate-50 dark:bg-night-elevated rounded-lg p-2 border border-slate-200/60 dark:border-night-border">
                <div className="font-semibold text-slate-700 dark:text-slate-200">
                  {h.previousOperatorId} → {h.newOperatorId}
                </div>
                <div className="text-slate-500 dark:text-slate-400 mt-0.5">{h.remarks}</div>
                <div className="text-[10px] text-slate-400 mt-0.5">
                  By {h.changedByAdminId} · {h.changedAt ? new Date(h.changedAt).toLocaleString() : ""}
                </div>
              </div>
            ))}
          </div>
        )}
      </div>
    </div>
  )
}
