import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { CheckCircle2, ShieldCheck, AlertTriangle, ArrowRight, FileCheck2, Loader2 } from "lucide-react"
import { getWorkflowReview, confirmWorkflowPlan } from "../services/api"
import Badge from "./ui/Badge"
import Button from "./ui/Button"

function makeIdempotencyKey(workflowId) {
  if (typeof crypto !== "undefined" && crypto.randomUUID) {
    return `wf-${workflowId}-${crypto.randomUUID()}`
  }
  return `wf-${workflowId}-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`
}

export default function WorkflowConfirmCard({ workflowId }) {
  const nav = useNavigate()
  const [loading, setLoading] = useState(true)
  const [review, setReview] = useState(null)
  const [selected, setSelected] = useState({})
  const [consents, setConsents] = useState({})
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)
  const [result, setResult] = useState(null)
  const idemKeyRef = useRef(null)

  useEffect(() => {
    if (!workflowId) return
    let active = true
    setLoading(true)
    setError(null)
    idemKeyRef.current = makeIdempotencyKey(workflowId)

    getWorkflowReview(workflowId)
      .then((res) => {
        if (!active) return
        setReview(res)
        if (res?.alreadyConfirmed && res?.confirmation) {
          setResult(res.confirmation)
        }
        const initSel = {}
        const initConsents = {}
        for (const p of res?.proposedServices || []) {
          initSel[p.serviceCode] = true
          // Consent is NEVER preselected!
          initConsents[p.serviceCode] = false
        }
        setSelected(initSel)
        setConsents(initConsents)
      })
      .catch((err) => {
        if (active) setError(err.message || "Unable to load validated plan review.")
      })
      .finally(() => {
        if (active) setLoading(false)
      })
    return () => { active = false }
  }, [workflowId])

  if (!workflowId) return null

  if (loading) {
    return (
      <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft flex items-center gap-2 text-xs text-slate-500">
        <Loader2 size={14} className="animate-spin" /> Loading backend-validated service plan...
      </div>
    )
  }

  const proposals = review?.proposedServices || []
  if (!result && proposals.length === 0) {
    return null
  }

  const selectedList = proposals.filter((p) => selected[p.serviceCode])
  const allConsented = selectedList.length > 0 && selectedList.every((p) => consents[p.serviceCode])

  const handleConfirm = async () => {
    if (!allConsented || submitting) return
    setSubmitting(true)
    setError(null)
    try {
      const payload = {
        idempotencyKey: idemKeyRef.current || makeIdempotencyKey(workflowId),
        selectedServices: selectedList.map((p) => ({
          serviceCode: p.serviceCode,
          operationType: p.operationType,
          consentGranted: true,
          consentVersion: "v1.0",
          requestedData: { workflowId },
        })),
      }
      const res = await confirmWorkflowPlan(workflowId, payload)
      setResult(res)
    } catch (err) {
      setError(err.message || "Failed to create draft applications.")
    } finally {
      setSubmitting(false)
    }
  }

  if (result) {
    return (
      <div className="bg-white dark:bg-night-surface border border-emerald-200 dark:border-emerald-800 rounded-2xl p-5 shadow-soft space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2 text-sm font-bold text-emerald-700 dark:text-emerald-300">
            <CheckCircle2 size={18} />
            Draft Applications Created
          </div>
          <Badge tone="info">Ref: {result.requestReference}</Badge>
        </div>

        <div className="p-3 rounded-xl bg-amber-50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 text-xs text-amber-800 dark:text-amber-300 flex items-start gap-2">
          <AlertTriangle size={14} className="shrink-0 mt-0.5" />
          <span>
            These applications have been created as <strong>DRAFT</strong> inside SAMANVAY AI. They have <strong>not</strong> been submitted to any government portal. Open any application below to upload its required documents in the Secure Document Vault.
          </span>
        </div>

        <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-3">
          {(result.applications || []).map((app) => (
            <button
              key={app.id}
              type="button"
              onClick={() => nav(`/citizen/applications/${encodeURIComponent(app.id)}`)}
              className="text-left p-3.5 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50/70 dark:bg-night-elevated/60 hover:border-blue-400 transition-colors space-y-1.5"
            >
              <div className="flex items-center justify-between gap-2">
                <span className="font-bold text-xs text-[#0f2140] dark:text-white">{app.serviceCode}</span>
                <Badge tone="info">{app.applicationStatus}</Badge>
              </div>
              <div className="font-mono text-[11px] text-slate-600 dark:text-slate-300">{app.applicationReference}</div>
              <div className="text-[11px] text-blue-600 dark:text-blue-400 inline-flex items-center gap-1 font-semibold">
                Track application <ArrowRight size={11} />
              </div>
            </button>
          ))}
        </div>
      </div>
    )
  }

  return (
    <div className="bg-white dark:bg-night-surface border border-blue-200 dark:border-blue-900 rounded-2xl p-5 shadow-soft space-y-4">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div>
          <div className="flex items-center gap-2 font-bold text-sm text-[#0f2140] dark:text-white">
            <FileCheck2 size={17} className="text-blue-600 dark:text-blue-400" />
            Review & Confirm Draft Applications
          </div>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
            Backend-validated services, requirements, and explicit consent. AI explanations are not used as verification.
          </p>
        </div>
        <Badge tone="info">Step: Awaiting Confirmation</Badge>
      </div>

      {error && (
        <div className="p-3 rounded-xl bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-800 text-xs text-rose-700 dark:text-rose-300">
          {error}
        </div>
      )}

      <div className="space-y-3">
        {proposals.map((p) => {
          const isSel = Boolean(selected[p.serviceCode])
          const isConsented = Boolean(consents[p.serviceCode])
          return (
            <div
              key={p.serviceCode}
              className={`rounded-xl border p-4 space-y-3 transition-colors ${
                isSel
                  ? "border-blue-300 dark:border-blue-800 bg-blue-50/30 dark:bg-blue-950/20"
                  : "border-slate-200 dark:border-night-border bg-slate-50/50 dark:bg-night-elevated/40 opacity-75"
              }`}
            >
              <div className="flex items-start justify-between gap-3">
                <label className="flex items-start gap-2.5 cursor-pointer flex-1">
                  <input
                    type="checkbox"
                    checked={isSel}
                    onChange={(e) => {
                      const next = e.target.checked
                      setSelected((s) => ({ ...s, [p.serviceCode]: next }))
                      if (!next) setConsents((c) => ({ ...c, [p.serviceCode]: false }))
                    }}
                    className="mt-1 rounded border-slate-300"
                  />
                  <div>
                    <div className="font-bold text-xs sm:text-sm text-[#0f2140] dark:text-white flex items-center gap-2 flex-wrap">
                      <span>{p.displayName}</span>
                      <Badge tone="neutral">{p.operationType}</Badge>
                      <Badge tone="success">Backend Validated</Badge>
                    </div>
                    <p className="text-[11px] text-slate-600 dark:text-slate-300 mt-1">{p.eligibilitySummary}</p>
                  </div>
                </label>
              </div>

              {p.requiredDocuments?.length > 0 && (
                <div className="text-[11px] text-slate-600 dark:text-slate-300 pl-6 space-y-1">
                  <div className="font-semibold text-slate-700 dark:text-slate-200">Required Documents (not yet uploaded):</div>
                  <ul className="list-disc pl-4 space-y-0.5">
                    {p.requiredDocuments.map((d, i) => <li key={i}>{d}</li>)}
                  </ul>
                </div>
              )}

              {isSel && (
                <label className="flex items-start gap-2 text-[11px] text-slate-700 dark:text-slate-200 bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border rounded-lg p-2.5 ml-6 cursor-pointer">
                  <input
                    type="checkbox"
                    checked={isConsented}
                    onChange={(e) => setConsents((c) => ({ ...c, [p.serviceCode]: e.target.checked }))}
                    className="mt-0.5 rounded border-slate-300"
                  />
                  <span>
                    <ShieldCheck size={12} className="inline mr-1 text-blue-600 dark:text-blue-400" />
                    {p.consentPurpose}
                  </span>
                </label>
              )}
            </div>
          )
        })}
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-slate-100 dark:border-night-border">
        <span className="text-[11px] text-slate-500 dark:text-slate-400">
          {selectedList.length} service{selectedList.length === 1 ? "" : "s"} selected · All created applications start in <strong>DRAFT</strong>.
        </span>
        <Button size="sm" disabled={!allConsented || submitting} onClick={handleConfirm}>
          {submitting ? "Creating Drafts..." : `Create ${selectedList.length} Draft Application${selectedList.length === 1 ? "" : "s"}`}
          {!submitting && <ArrowRight size={14} />}
        </Button>
      </div>
    </div>
  )
}
