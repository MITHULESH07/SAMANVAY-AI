import { useEffect, useState } from "react"
import {
  getOperatorServices,
  getOperatorApplications,
  getOperatorApplicationDetail,
  operatorPrepareApplication,
  operatorRecordSubmission,
  operatorStartVerification,
  operatorRequestInfo,
  operatorApproveApplication,
  operatorRejectApplication,
  getOperatorApplicationDocuments,
  operatorVerifyDocument,
  operatorRejectDocument,
  fetchOperatorDocumentBlob,
} from "../../services/adminApi"
import {
  ClipboardList,
  Search,
  RefreshCw,
  CheckCircle2,
  XCircle,
  MessageSquareWarning,
  PlayCircle,
  Clock,
} from "lucide-react"
import Badge from "../../components/ui/Badge"
import Button from "../../components/ui/Button"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"
import ReassignApplicationModal from "../../components/ReassignApplicationModal"
import { hasRole } from "../../services/api"
import { connectScopedSse } from "../../services/sseClient"

function toneOf(status) {
  const s = String(status || "").toUpperCase()
  if (s === "APPROVED") return "success"
  if (s === "REJECTED" || s === "FAILED") return "error"
  if (s === "UNDER_VERIFICATION" || s === "ADDITIONAL_INFO_REQUIRED") return "warning"
  return "info"
}

export default function OperatorQueue() {
  const [services, setServices] = useState([])
  const [apps, setApps] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [statusMsg, setStatusMsg] = useState(null)

  const [filterService, setFilterService] = useState("")
  const [filterStatus, setFilterStatus] = useState("")
  const [search, setSearch] = useState("")

  const [selected, setSelected] = useState(null)
  const [history, setHistory] = useState([])
  const [appDocs, setAppDocs] = useState([])
  const [docBusyId, setDocBusyId] = useState(null)
  const [docRejectReason, setDocRejectReason] = useState("")
  const [docInternalNote, setDocInternalNote] = useState("")
  const [reassignOpen, setReassignOpen] = useState(false)
  const isAdmin = hasRole("ADMIN")
  const [actionText, setActionText] = useState("")
  const [extRef, setExtRef] = useState("")
  const [internalNote, setInternalNote] = useState("")
  const [confirmedSubmission, setConfirmedSubmission] = useState(false)
  const [acting, setActing] = useState(false)

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const [svcRes, appRes] = await Promise.all([
        getOperatorServices(),
        getOperatorApplications({
          serviceCode: filterService || undefined,
          status: filterStatus || undefined,
          search: search || undefined,
        }),
      ])
      setServices(Array.isArray(svcRes?.services) ? svcRes.services : [])
      setApps(Array.isArray(appRes?.applications) ? appRes.applications : [])
    } catch (err) {
      setError(err.message || "Unable to load operator queue.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [filterService, filterStatus])

  useEffect(() => {
    const path = isAdmin ? "/events/admin" : "/events/operator"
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
    const disconnect = connectScopedSse(path, {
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
  }, [isAdmin])

  const openDetail = async (appId) => {
    setError(null)
    setStatusMsg(null)
    try {
      const [res, docRes] = await Promise.all([
        getOperatorApplicationDetail(appId),
        getOperatorApplicationDocuments(appId).catch(() => ({ documents: [] })),
      ])
      setSelected(res.application)
      setHistory(Array.isArray(res.history) ? res.history : [])
      setAppDocs(Array.isArray(docRes?.documents) ? docRes.documents : [])
      setExtRef(res.application?.externalPortalReference || "")
      setActionText("")
      setInternalNote("")
      setDocRejectReason("")
      setDocInternalNote("")
    } catch (err) {
      setError(err.message || "Unable to load application details.")
    }
  }

  const runAction = async (fn, label) => {
    if (!selected) return
    setActing(true)
    setError(null)
    setStatusMsg(null)
    try {
      await fn(selected.id, {
        remarks: actionText,
        reason: actionText,
        externalPortalReference: extRef,
        internalRemarks: internalNote,
        confirmedExternalSubmission: confirmedSubmission,
      })
      setStatusMsg(`${label} recorded for ${selected.applicationReference}.`)
      setActionText("")
      setInternalNote("")
      setConfirmedSubmission(false)
      await openDetail(selected.id)
      await load()
    } catch (err) {
      setError(err.message || `${label} failed.`)
    } finally {
      setActing(false)
    }
  }

  const isTerminal = selected && ["APPROVED", "REJECTED", "CANCELLED", "FAILED"].includes(selected.applicationStatus)

  return (
    <div className="max-w-7xl mx-auto px-4 md:px-6 py-8 space-y-6">
      <SectionHeader
        title="Operator Verification Queue"
        description="Manually verify applications on official portals and record the actual external outcome."
        actions={
          <Button variant="secondary" size="sm" onClick={load}>
            <RefreshCw size={14} /> Refresh
          </Button>
        }
      />

      {/* Assigned services banner */}
      <div className="flex flex-wrap items-center gap-2 text-xs">
        <span className="font-semibold text-slate-500 dark:text-slate-400">Assigned Services:</span>
        {services.length === 0 ? (
          <Badge tone="warning">None assigned — contact an Administrator</Badge>
        ) : (
          services.map((sc) => <Badge key={sc} tone="info">{sc}</Badge>)
        )}
      </div>

      {error && <ErrorBanner message={error} />}
      {statusMsg && (
        <div className="p-3.5 rounded-2xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-sm text-emerald-700 dark:text-emerald-300">
          {statusMsg}
        </div>
      )}

      {/* Filters */}
      <div className="flex flex-wrap gap-3 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 shadow-soft">
        <div className="flex-1 min-w-[200px] relative">
          <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            onKeyDown={(e) => e.key === "Enter" && load()}
            placeholder="Search application reference, request ref, or citizen name"
            className="w-full pl-9 pr-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
          />
        </div>
        <select
          value={filterService}
          onChange={(e) => setFilterService(e.target.value)}
          className="px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
        >
          <option value="">All Assigned Services</option>
          {services.map((sc) => (
            <option key={sc} value={sc}>{sc}</option>
          ))}
        </select>
        <select
          value={filterStatus}
          onChange={(e) => setFilterStatus(e.target.value)}
          className="px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
        >
          <option value="">All Statuses</option>
          <option value="DRAFT">DRAFT</option>
          <option value="SUBMITTED">SUBMITTED</option>
          <option value="UNDER_VERIFICATION">UNDER_VERIFICATION</option>
          <option value="ADDITIONAL_INFO_REQUIRED">ADDITIONAL_INFO_REQUIRED</option>
          <option value="APPROVED">APPROVED</option>
          <option value="REJECTED">REJECTED</option>
        </select>
        <Button size="sm" onClick={load}>Filter</Button>
      </div>

      <div className="grid lg:grid-cols-12 gap-5">
        {/* Queue table */}
        <div className="lg:col-span-7 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl overflow-hidden shadow-soft">
          {loading ? (
            <div className="p-6 text-sm text-slate-500">Loading applications...</div>
          ) : apps.length === 0 ? (
            <div className="p-8 text-center text-sm text-slate-500">
              <ClipboardList size={28} className="mx-auto text-slate-300 mb-2" />
              No applications match your assigned services and filters.
            </div>
          ) : (
            <div className="divide-y divide-slate-100 dark:divide-night-border">
              {apps.map((app) => (
                <button
                  key={app.id}
                  type="button"
                  onClick={() => openDetail(app.id)}
                  className={`w-full text-left p-4 hover:bg-slate-50 dark:hover:bg-night-elevated transition-colors ${
                    selected?.id === app.id ? "bg-violet-50/70 dark:bg-violet-950/30" : ""
                  }`}
                >
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <div className="font-bold text-sm text-[#0f2140] dark:text-white flex items-center gap-2">
                        <span>{app.serviceCode}</span>
                        <span className="font-mono text-xs text-slate-500">{app.applicationReference}</span>
                      </div>
                      <div className="text-xs text-slate-600 dark:text-slate-300 mt-0.5">
                        {app.citizenName} · {app.operationType}
                      </div>
                      <div className="text-[11px] text-slate-400 mt-1 flex items-center gap-2">
                        <Clock size={11} />
                        {app.lastUpdatedAt ? new Date(app.lastUpdatedAt).toLocaleString() : "—"}
                        {app.assignedOperatorName && <span>· Operator: {app.assignedOperatorName}</span>}
                      </div>
                    </div>
                    <Badge tone={toneOf(app.applicationStatus)}>{app.applicationStatus}</Badge>
                  </div>
                </button>
              ))}
            </div>
          )}
        </div>

        {/* Manual Verification Panel */}
        <div className="lg:col-span-5 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-4">
          {!selected ? (
            <div className="text-sm text-slate-500 py-10 text-center">
              Select an application from the queue to review and record manual verification outcomes.
            </div>
          ) : (
            <>
              <div className="flex items-start justify-between gap-2 border-b border-slate-100 dark:border-night-border pb-3">
                <div>
                  <div className="font-bold text-base text-[#0f2140] dark:text-white">
                    {selected.serviceCode} · {selected.applicationReference}
                  </div>
                  <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                    {selected.citizenName} ({selected.citizenEmail})
                  </div>
                </div>
                <div className="flex items-center gap-2">
                  <Badge tone={toneOf(selected.applicationStatus)}>{selected.applicationStatus}</Badge>
                  {isAdmin && (
                    <Button size="sm" variant="secondary" onClick={() => setReassignOpen(true)}>
                      Reassign
                    </Button>
                  )}
                </div>
              </div>

              {selected.externalPortalReference && (
                <div className="p-2.5 rounded-xl bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 text-xs text-emerald-800 dark:text-emerald-300 font-mono">
                  <strong>External Portal Ref:</strong> {selected.externalPortalReference}
                </div>
              )}

              {selected.additionalInfoRequest && (
                <div className="p-3 rounded-xl bg-amber-50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 text-xs text-amber-800 dark:text-amber-300">
                  <strong>Pending Info Request:</strong> {selected.additionalInfoRequest}
                </div>
              )}

              {!isTerminal && (
                <div className="space-y-3">
                  <div>
                    <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                      External Government Portal Reference (for approval/submission)
                    </label>
                    <input
                      value={extRef}
                      onChange={(e) => setExtRef(e.target.value)}
                      placeholder="e.g. UIDAI-ACK-2026-9981"
                      className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm font-mono dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                      Remarks / Requested Info / Rejection Reason
                    </label>
                    <textarea
                      rows={3}
                      value={actionText}
                      onChange={(e) => setActionText(e.target.value)}
                      placeholder="Enter verification outcome, missing document details, or rejection reason..."
                      className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
                    />
                  </div>
                  <div>
                    <label className="block text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1">
                      Internal Note (hidden from citizen)
                    </label>
                    <input
                      value={internalNote}
                      onChange={(e) => setInternalNote(e.target.value)}
                      placeholder="Internal verification reference..."
                      className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
                    />
                  </div>

                  <label className="flex items-start gap-2 text-xs text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-night-elevated border border-slate-200 dark:border-night-border rounded-xl p-2.5 cursor-pointer">
                    <input
                      type="checkbox"
                      checked={confirmedSubmission}
                      onChange={(e) => setConfirmedSubmission(e.target.checked)}
                      className="mt-0.5 rounded border-slate-300"
                    />
                    <span>I confirm I have manually submitted this application on the official government portal.</span>
                  </label>

                  <div className="grid grid-cols-2 gap-2">
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={acting}
                      onClick={() => runAction(operatorPrepareApplication, "Prepare Application")}
                    >
                      Prepare
                    </Button>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={acting || !confirmedSubmission || (!extRef.trim() && !actionText.trim())}
                      onClick={() => runAction(operatorRecordSubmission, "Record Submission")}
                    >
                      Record Submission
                    </Button>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={acting}
                      onClick={() => runAction(operatorStartVerification, "Start Verification")}
                    >
                      <PlayCircle size={14} /> Start Verification
                    </Button>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={acting || !actionText.trim()}
                      onClick={() => runAction(operatorRequestInfo, "Request Info")}
                    >
                      <MessageSquareWarning size={14} /> Request Info
                    </Button>
                    <Button
                      size="sm"
                      disabled={acting || (!extRef.trim() && !actionText.trim())}
                      onClick={() => runAction(operatorApproveApplication, "Record Approval")}
                    >
                      <CheckCircle2 size={14} /> Record Approval
                    </Button>
                    <Button
                      size="sm"
                      variant="secondary"
                      disabled={acting || !actionText.trim()}
                      onClick={() => runAction(operatorRejectApplication, "Record Rejection")}
                      className="text-rose-600 dark:text-rose-400"
                    >
                      <XCircle size={14} /> Record Rejection
                    </Button>
                  </div>
                </div>
              )}

              {/* Phase 7.2: Operator Document Verification */}
              <div className="pt-3 border-t border-slate-100 dark:border-night-border space-y-2.5">
                <div className="text-xs font-bold uppercase tracking-wide text-slate-500">Attached Documents (Manual Verification)</div>
                {appDocs.length === 0 ? (
                  <div className="text-xs text-slate-400">No documents uploaded for this application yet.</div>
                ) : (
                  <div className="space-y-2">
                    <div className="grid grid-cols-1 sm:grid-cols-2 gap-2">
                      <input
                        value={docRejectReason}
                        onChange={(e) => setDocRejectReason(e.target.value)}
                        placeholder="Citizen-visible rejection reason"
                        className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
                      />
                      <input
                        value={docInternalNote}
                        onChange={(e) => setDocInternalNote(e.target.value)}
                        placeholder="Internal note (hidden from citizen)"
                        className="px-2.5 py-1.5 rounded-lg border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
                      />
                    </div>
                    {appDocs.filter((d) => d.associationStatus === "ACTIVE").map((doc) => {
                      const canVerify = doc.scanStatus === "CLEAN" && !isTerminal
                      return (
                        <div key={doc.id} className="p-2.5 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/70 dark:border-night-border space-y-2 text-xs">
                          <div className="flex items-start justify-between gap-2">
                            <div className="min-w-0">
                              <div className="font-semibold text-slate-800 dark:text-slate-100 truncate">
                                {doc.requirementCode} · {doc.originalFilename}
                              </div>
                              <div className="text-[10px] font-mono text-slate-500">
                                {doc.documentReference} · Scan: {doc.scanStatus}
                              </div>
                            </div>
                            <Badge tone={doc.verificationStatus === "VERIFIED" ? "success" : doc.verificationStatus === "REJECTED" ? "error" : "warning"}>
                              {doc.verificationStatus}
                            </Badge>
                          </div>
                          {doc.internalRemarks && (
                            <div className="text-[10px] text-violet-600 dark:text-violet-400 italic">Internal: {doc.internalRemarks}</div>
                          )}
                          <div className="flex flex-wrap gap-1.5">
                            <Button
                              size="sm"
                              variant="secondary"
                              onClick={async () => {
                                try {
                                  const blob = await fetchOperatorDocumentBlob(doc.id, selected.id, false)
                                  const url = URL.createObjectURL(blob)
                                  window.open(url, "_blank", "noopener,noreferrer")
                                  setTimeout(() => URL.revokeObjectURL(url), 60000)
                                } catch (err) {
                                  setError(err.message || "Unable to preview document.")
                                }
                              }}
                            >
                              Preview
                            </Button>
                            <Button
                              size="sm"
                              disabled={!canVerify || docBusyId === doc.id}
                              onClick={async () => {
                                setDocBusyId(doc.id)
                                setError(null)
                                try {
                                  await operatorVerifyDocument(doc.id, {
                                    applicationId: selected.id,
                                    internalRemarks: docInternalNote,
                                  })
                                  setStatusMsg(`Document ${doc.documentReference} marked VERIFIED.`)
                                  await openDetail(selected.id)
                                } catch (err) {
                                  setError(err.message || "Document verification failed.")
                                } finally {
                                  setDocBusyId(null)
                                }
                              }}
                            >
                              Verify Doc
                            </Button>
                            <Button
                              size="sm"
                              variant="secondary"
                              className="text-rose-600 dark:text-rose-400"
                              disabled={isTerminal || !docRejectReason.trim() || docBusyId === doc.id}
                              onClick={async () => {
                                setDocBusyId(doc.id)
                                setError(null)
                                try {
                                  await operatorRejectDocument(doc.id, {
                                    applicationId: selected.id,
                                    reason: docRejectReason,
                                    internalRemarks: docInternalNote,
                                  })
                                  setStatusMsg(`Document ${doc.documentReference} marked REJECTED.`)
                                  await openDetail(selected.id)
                                } catch (err) {
                                  setError(err.message || "Document rejection failed.")
                                } finally {
                                  setDocBusyId(null)
                                }
                              }}
                            >
                              Reject Doc
                            </Button>
                          </div>
                        </div>
                      )
                    })}
                  </div>
                )}
              </div>

              {/* Immutable history */}
              <div className="pt-3 border-t border-slate-100 dark:border-night-border space-y-2">
                <div className="text-xs font-bold uppercase tracking-wide text-slate-500">Status History</div>
                <div className="space-y-2 max-h-60 overflow-y-auto pr-1">
                  {history.map((h) => (
                    <div key={h.id} className="p-2.5 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border text-xs">
                      <div className="flex justify-between font-semibold text-slate-800 dark:text-slate-100">
                        <span>{h.previousStatus ? `${h.previousStatus} → ${h.newStatus}` : h.newStatus}</span>
                        <span className="font-mono text-[10px] text-slate-400">{h.changeSource}</span>
                      </div>
                      {h.remarks && <div className="text-slate-600 dark:text-slate-300 mt-1">{h.remarks}</div>}
                      {h.internalRemarks && <div className="text-violet-600 dark:text-violet-400 mt-0.5 italic">Internal: {h.internalRemarks}</div>}
                      <div className="text-[10px] text-slate-400 mt-1">
                        {h.changedByUserId || "SYSTEM"} · {h.changedAt ? new Date(h.changedAt).toLocaleString() : ""}
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </>
          )}
        </div>
      </div>

      <ReassignApplicationModal
        application={selected}
        open={reassignOpen}
        onClose={() => setReassignOpen(false)}
        onReassigned={async () => {
          if (selected?.id) await openDetail(selected.id)
          await load()
        }}
      />
    </div>
  )
}
