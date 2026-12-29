import { useEffect, useMemo, useState } from "react"
import { useParams, useNavigate, Link } from "react-router-dom"
import {
  getApplications,
  getApplicationDetail,
  getApplicationHistory,
  getServiceRequests,
  checkApplicationStatus,
  respondToApplicationInfo,
} from "../services/api"
import {
  ArrowLeft,
  CheckCircle,
  Circle,
  FileText,
  ArrowRight,
  ShieldCheck,
  ClipboardCheck,
  Search,
  Copy,
  Check,
  RotateCcw,
} from "lucide-react"
import { getCitizenProfile, formatDobForDisplay } from "../utils/citizenProfile"
import Button from "../components/ui/Button"
import Badge from "../components/ui/Badge"
import ApplicationDocumentsCard from "../components/ApplicationDocumentsCard"
import { CardSkeleton } from "../components/ui/Skeleton"
import EmptyState from "../components/ui/EmptyState"
import ErrorBanner from "../components/ui/ErrorBanner"
import SectionHeader from "../components/ui/SectionHeader"
import { cn } from "../utils/cn"

function formatDate(iso) {
  if (!iso) return "—"
  try {
    return new Date(iso).toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric" })
  } catch {
    return "—"
  }
}

function formatDateTime(iso) {
  if (!iso) return ""
  try {
    const d = new Date(iso)
    return `${d.toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric" })} • ${d.toLocaleTimeString("en-IN", { hour: "numeric", minute: "2-digit" })}`
  } catch {
    return ""
  }
}

function progressOf(app) {
  if (Array.isArray(app?.timeline) && app.timeline.length > 0 && app.timeline[0]?.key) {
    const done = app.timeline.filter((s) => s.status === "COMPLETED").length
    return Math.round((done / app.timeline.length) * 100)
  }
  if (typeof app?.progress === "number") return app.progress
  const s = (app?.statusDetail || app?.status || "").toLowerCase()
  if (s.includes("issu") || s.includes("approv") || s.includes("complet") || s.includes("eligib")) return 100
  if (s.includes("review") || s.includes("process") || s.includes("verific")) return 55
  return 25
}

function toneOfStatus(s) {
  const v = (s || "").toLowerCase()
  if (v.includes("fail") || v.includes("reject")) return "error"
  if (v.includes("approv") || v.includes("eligib") || v.includes("complet") || v.includes("issu")) return "success"
  if (v.includes("review") || v.includes("process") || v.includes("verific") || s === "SUBMITTED") return "warning"
  return "info"
}

function isNotYetSubmitted(app) {
  const s = String(app?.applicationStatus || app?.status || "").toUpperCase()
  return s === "DRAFT" || s === "READY_FOR_SUBMISSION"
}

function currentStageLabel(app) {
  if (Array.isArray(app?.timeline) && app.timeline.length > 0) {
    const cur = app.timeline.find((s) => s.status === "CURRENT")
    if (cur) return cur.label
    if (app.timeline.every((s) => s.status === "COMPLETED")) return "Completed"
  }
  const raw = String(app?.applicationStatus || app?.status || "").toUpperCase()
  if (raw === "DRAFT") return "Draft (Not Submitted)"
  if (raw === "READY_FOR_SUBMISSION") return "Ready for Submission"
  return app?.statusDetail || app?.applicationStatus || app?.status || "Draft"
}

function ProgressBar({ value }) {
  return (
    <div className="flex items-center gap-3">
      <div className="flex-1 h-2 bg-slate-100 dark:bg-night-elevated rounded-full overflow-hidden">
        <div
          className={cn(
            "h-full rounded-full transition-all duration-500",
            value >= 100 ? "bg-emerald-500" : "bg-blue-600 dark:bg-blue-500"
          )}
          style={{ width: `${Math.min(100, Math.max(0, value))}%` }}
        />
      </div>
      <span className="font-mono text-xs font-semibold text-slate-600 dark:text-slate-300 w-9 text-right">
        {value}%
      </span>
    </div>
  )
}

function DetailedTimeline({ stages }) {
  return (
    <div className="mt-2">
      {stages.map((st, i) => {
        const done = st.status === "COMPLETED"
        const current = st.status === "CURRENT"
        const failed = st.status === "FAILED"
        return (
          <div key={st.key || i} className="flex gap-3.5">
            <div className="flex flex-col items-center">
              <div
                className={cn(
                  "w-7 h-7 rounded-full flex items-center justify-center shrink-0",
                  done
                    ? "bg-emerald-500 text-white"
                    : current
                    ? "bg-blue-600 text-white ring-4 ring-blue-500/15"
                    : failed
                    ? "bg-rose-500 text-white"
                    : "bg-slate-200 dark:bg-night-elevated text-slate-400"
                )}
              >
                {done ? (
                  <CheckCircle size={14} />
                ) : current ? (
                  <span className="w-2.5 h-2.5 rounded-full bg-white animate-pulse" />
                ) : (
                  <Circle size={14} />
                )}
              </div>
              {i < stages.length - 1 && (
                <div className={cn("w-0.5 flex-1 min-h-[28px] my-1", done ? "bg-emerald-300 dark:bg-emerald-800" : "bg-slate-200 dark:bg-night-border")} />
              )}
            </div>
            <div className="pb-5 -mt-0.5 min-w-0">
              <div className={cn("text-sm font-semibold", done || current ? "text-slate-900 dark:text-slate-100" : "text-slate-400 dark:text-slate-500")}>
                {st.label}
              </div>
              {st.description && (
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5 leading-relaxed">{st.description}</p>
              )}
              <div className="flex flex-wrap items-center gap-2 mt-1 text-[11px] text-slate-400 dark:text-slate-500">
                <span>{st.timestamp ? formatDateTime(st.timestamp) : current ? "In progress" : "Expected next step"}</span>
                {st.reference && <span className="font-mono">• {st.reference}</span>}
              </div>
            </div>
          </div>
        )
      })}
    </div>
  )
}

const FILTER_TABS = [
  { key: "ALL", label: "All" },
  { key: "ACTIVE", label: "In Progress" },
  { key: "COMPLETED", label: "Completed" },
  { key: "REVIEW", label: "Needs Review" },
]

export default function Applications() {
  const [apps, setApps] = useState([])
  const [serviceRequests, setServiceRequests] = useState([])
  const [loadingList, setLoadingList] = useState(true)
  const [listError, setListError] = useState(null)
  const [search, setSearch] = useState("")
  const [filter, setFilter] = useState("ALL")
  const [copiedId, setCopiedId] = useState(null)

  const { id } = useParams()
  const nav = useNavigate()
  const [liveStatus, setLiveStatus] = useState(null)
  const [detail, setDetail] = useState(null)
  const [history, setHistory] = useState([])
  const [detailLoading, setDetailLoading] = useState(false)
  const [infoResponse, setInfoResponse] = useState("")
  const [submittingInfo, setSubmittingInfo] = useState(false)
  const [infoError, setInfoError] = useState(null)
  const [infoSuccess, setInfoSuccess] = useState(null)
  const [profile] = useState(() => {
    try { return getCitizenProfile() } catch { return null }
  })

  const loadApps = async () => {
    setLoadingList(true)
    setListError(null)
    try {
      const [appsData, reqsData] = await Promise.all([
        getApplications().catch(() => []),
        getServiceRequests().catch(() => ({ requests: [] })),
      ])
      setApps(Array.isArray(appsData) ? appsData : [])
      setServiceRequests(Array.isArray(reqsData?.requests) ? reqsData.requests : [])
    } catch (err) {
      setListError(err.message || "Failed to load applications.")
      setApps([])
      setServiceRequests([])
    } finally {
      setLoadingList(false)
    }
  }

  useEffect(() => {
    loadApps()
  }, [])

  const selected = id ? apps.find((a) => a.id === id) : null

  useEffect(() => {
    if (!id) {
      setDetail(null)
      setLiveStatus(null)
      setHistory([])
      return
    }
    setDetailLoading(true)
    Promise.all([
      getApplicationDetail(id),
      getApplicationHistory(id).catch(() => ({ history: [] })),
    ])
      .then(([d, h]) => {
        setDetail(d)
        setHistory(Array.isArray(h?.history) ? h.history : [])
        setDetailLoading(false)
      })
      .catch(() => {
        if (selected) checkApplicationStatus(selected.id).then(setLiveStatus).catch(() => setLiveStatus(null))
        setDetailLoading(false)
      })
  }, [id])

  const copyId = async (value) => {
    try {
      await navigator.clipboard.writeText(value)
      setCopiedId(value)
      setTimeout(() => setCopiedId(null), 1600)
    } catch {
      /* ignore */
    }
  }

  const filteredApps = useMemo(() => {
    return apps.filter((a) => {
      const label = `${a.service || ""} ${a.id || ""} ${a.dept || a.department || ""}`.toLowerCase()
      if (search.trim() && !label.includes(search.trim().toLowerCase())) return false
      const st = `${a.statusDetail || a.status || ""}`.toLowerCase()
      if (filter === "COMPLETED") return st.includes("approv") || st.includes("complet") || st.includes("issu")
      if (filter === "REVIEW") return st.includes("review")
      if (filter === "ACTIVE") return !st.includes("approv") && !st.includes("complet") && !st.includes("issu")
      return true
    })
  }, [apps, search, filter])

  const stats = useMemo(() => {
    const completed = apps.filter((a) => {
      const st = `${a.statusDetail || a.status || ""}`.toLowerCase()
      return st.includes("approv") || st.includes("complet") || st.includes("issu")
    }).length
    return { total: apps.length, completed, active: apps.length - completed }
  }, [apps])

  if (id) {
    const app = detail || selected
    if (!app) {
      return (
        <div className="max-w-3xl mx-auto px-4 sm:px-6 py-8 space-y-4">
          <button
            type="button"
            onClick={() => nav("/citizen/applications")}
            className="text-sm font-medium text-blue-600 dark:text-blue-400 inline-flex items-center gap-1.5 hover:underline"
          >
            <ArrowLeft size={15} /> Back to My Applications
          </button>
          {detailLoading ? (
            <CardSkeleton lines={5} />
          ) : (
            <EmptyState
              icon={FileText}
              title="Application not found"
              description="This application ID may not exist in the current demo session."
              action={<Button size="sm" onClick={() => nav("/citizen/applications")}>View All Applications</Button>}
            />
          )}
        </div>
      )
    }

    const hasDetailedTimeline = Array.isArray(app.timeline) && app.timeline.length > 0 && app.timeline[0]?.key
    const serviceLabel = app.service || (app.serviceCode ? `${app.serviceCode} Application` : "Service Application")
    const status = app?.statusDetail || liveStatus?.result?.displayStatus || liveStatus?.displayStatus || app?.status || app?.applicationStatus || "DRAFT"
    const progress = app.progress ?? progressOf({ ...app, status })
    const applicant = app.applicant || null
    const submittedOn = app.submittedAt || app.createdAt
    const deptByService = {
      AADHAAR: "UIDAI (Simulated)",
      PAN: "Income Tax / NSDL (Simulated)",
      VOTER_ID: "Election Commission / EPIC (Simulated)",
    }
    const department = app.dept || app.department || deptByService[String(app.serviceCode || "").toUpperCase()] || "Government Services"

    return (
      <div className="max-w-4xl mx-auto px-4 sm:px-6 py-8 space-y-5 animate-fade-in">
        <button
          type="button"
          onClick={() => nav("/citizen/applications")}
          className="text-sm font-semibold text-blue-600 dark:text-blue-400 inline-flex items-center gap-1.5 hover:underline"
        >
          <ArrowLeft size={15} /> Back to My Applications
        </button>

        {/* Header */}
        <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-3xl p-6 shadow-soft">
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <h1 className="font-extrabold text-2xl text-[#0f2140] dark:text-white tracking-tight">
                {serviceLabel}
              </h1>
              <div className="flex items-center gap-2 mt-1.5">
                <span className="font-mono text-xs font-semibold text-slate-500 dark:text-slate-400">{app.id}</span>
                <button
                  type="button"
                  onClick={() => copyId(app.id)}
                  aria-label="Copy Application ID"
                  className="inline-flex items-center gap-1 text-[11px] text-blue-600 dark:text-blue-400 hover:underline"
                >
                  {copiedId === app.id ? <Check size={12} /> : <Copy size={12} />}
                  {copiedId === app.id ? "Copied" : "Copy"}
                </button>
              </div>
            </div>
            <Badge tone={toneOfStatus(status)} dot>{status}</Badge>
          </div>

          <div className="mt-5 grid grid-cols-2 sm:grid-cols-4 gap-3 text-sm">
            {[
              [isNotYetSubmitted(app) ? "Created" : "Submitted", formatDate(submittedOn)],
              ["Applicant", applicant?.name || profile?.name || "—"],
              ["Department", department],
              ["Current Stage", currentStageLabel(app)],
            ].map(([lbl, val]) => (
              <div key={lbl} className="bg-slate-50 dark:bg-night-elevated rounded-xl p-3 border border-slate-200/60 dark:border-night-border">
                <div className="text-[11px] text-slate-500 dark:text-slate-400">{lbl}</div>
                <div className="font-semibold text-xs sm:text-sm text-slate-900 dark:text-white mt-0.5 truncate">{val}</div>
              </div>
            ))}
          </div>

          <div className="mt-5">
            <div className="text-xs font-semibold text-slate-600 dark:text-slate-300 mb-1.5">Overall Progress</div>
            <ProgressBar value={progress} />
          </div>
        </div>

        <ApplicationDocumentsCard applicationId={app.id} applicationStatus={status} />

        {/* Timeline & Summary */}
        <div className="grid md:grid-cols-12 gap-5">
          <div className="md:col-span-7 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-6 shadow-soft space-y-4">
            <h2 className="font-bold text-sm text-[#0f2140] dark:text-white">Application Timeline</h2>
            {hasDetailedTimeline ? (
              <DetailedTimeline stages={app.timeline} />
            ) : history.length > 0 ? (
              <div className="space-y-3">
                {history.map((h) => (
                  <div key={h.id} className="p-3 rounded-xl bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs font-bold text-[#0f2140] dark:text-white">
                        {h.previousStatus ? `${h.previousStatus} → ${h.newStatus}` : h.newStatus}
                      </span>
                      <span className="text-[11px] font-mono text-slate-500 dark:text-slate-400">
                        {formatDateTime(h.changedAt)}
                      </span>
                    </div>
                    {h.remarks && (
                      <p className="text-xs text-slate-600 dark:text-slate-300 mt-1">{h.remarks}</p>
                    )}
                    <div className="text-[10px] text-slate-400 mt-1">Source: {h.changeSource}</div>
                  </div>
                ))}
              </div>
            ) : (
              <p className="text-xs text-slate-500 dark:text-slate-400">
                Tracking updates will appear here as your application moves through department review.
              </p>
            )}
          </div>

          <div className="md:col-span-5 space-y-4">
            <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-3">
              <h2 className="font-bold text-sm text-[#0f2140] dark:text-white">Applicant Details</h2>
              <div className="text-xs space-y-2 text-slate-600 dark:text-slate-300">
                <div><span className="text-slate-400">Name:</span> <span className="font-semibold text-slate-900 dark:text-white">{applicant?.name || profile?.name || "—"}</span></div>
                <div><span className="text-slate-400">DOB:</span> <span className="font-medium">{formatDobForDisplay(applicant?.dateOfBirth) || formatDobForDisplay(profile?.dob) || "—"}</span></div>
                <div><span className="text-slate-400">Mobile:</span> <span className="font-medium">{applicant?.mobile || profile?.mobile || "—"}</span></div>
                <div><span className="text-slate-400">Address:</span> <span className="font-medium">{[applicant?.address || profile?.address, applicant?.city || profile?.city, applicant?.state || profile?.state].filter(Boolean).join(", ") || "—"}</span></div>
              </div>
            </div>

            <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
              {status === "ADDITIONAL_INFO_REQUIRED" ? (
                <form
                  onSubmit={async (e) => {
                    e.preventDefault()
                    if (!infoResponse.trim()) return
                    setSubmittingInfo(true)
                    setInfoError(null)
                    setInfoSuccess(null)
                    try {
                      await respondToApplicationInfo(app.id, infoResponse.trim())
                      setInfoResponse("")
                      setInfoSuccess("Your response has been submitted. Your application is back under verification.")
                      const [d, h] = await Promise.all([
                        getApplicationDetail(app.id),
                        getApplicationHistory(app.id).catch(() => ({ history: [] })),
                      ])
                      setDetail(d)
                      setHistory(Array.isArray(h?.history) ? h.history : [])
                      await loadApps()
                    } catch (err) {
                      setInfoError(err.message || "Failed to submit response.")
                    } finally {
                      setSubmittingInfo(false)
                    }
                  }}
                  className="space-y-3"
                >
                  <div className="flex items-center gap-2 font-bold text-sm text-amber-700 dark:text-amber-300">
                    <ClipboardCheck size={17} /> Additional Information Required
                  </div>
                  <div className="text-xs font-medium text-slate-600 dark:text-slate-300 bg-amber-50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 rounded-xl p-3">
                    {app.additionalInfoRequest || "Please provide the requested supporting details for verification."}
                  </div>
                  <textarea
                    rows={3}
                    value={infoResponse}
                    onChange={(e) => setInfoResponse(e.target.value)}
                    placeholder="Enter the requested information..."
                    className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-xs dark:text-white"
                    required
                  />
                  {infoError && (
                    <div className="text-xs text-rose-600 dark:text-rose-400">{infoError}</div>
                  )}
                  <Button type="submit" size="sm" disabled={submittingInfo || !infoResponse.trim()}>
                    {submittingInfo ? "Submitting..." : "Submit Response"}
                  </Button>
                </form>
              ) : infoSuccess ? (
                <div className="space-y-1.5">
                  <div className="flex items-center gap-2 font-bold text-sm text-emerald-700 dark:text-emerald-300">
                    <ShieldCheck size={17} /> Response Submitted
                  </div>
                  <p className="text-xs text-slate-600 dark:text-slate-300 leading-relaxed">{infoSuccess}</p>
                </div>
              ) : app.status === "READY_FOR_REVIEW" ? (
                <div className="space-y-2">
                  <div className="flex items-center gap-2 font-bold text-sm text-amber-700 dark:text-amber-300">
                    <ClipboardCheck size={17} /> Action Required
                  </div>
                  <p className="text-xs text-slate-600 dark:text-slate-300">Please review and approve your prepared details.</p>
                  <Button size="sm" className="mt-1" onClick={() => nav("/citizen/workspace")}>
                    Review & Approve <ArrowRight size={14} />
                  </Button>
                </div>
              ) : (
                <div className="space-y-1.5">
                  <div className="flex items-center gap-2 font-bold text-sm text-emerald-700 dark:text-emerald-300">
                    <ShieldCheck size={17} /> No Action Required
                  </div>
                  <p className="text-xs text-slate-500 dark:text-slate-400 leading-relaxed">
                    Your application is progressing normally through simulated department workflows.
                  </p>
                </div>
              )}
            </div>
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="max-w-5xl mx-auto px-4 sm:px-6 py-8 space-y-6">
      <SectionHeader
        eyebrow="Citizen Tracking"
        title="My Applications"
        description="Search, filter, and inspect timelines for every government service request."
        actions={
          <Button size="sm" variant="secondary" onClick={loadApps}>
            <RotateCcw size={13} />
            Refresh
          </Button>
        }
      />

      {/* Stat strip */}
      <div className="grid grid-cols-3 gap-3 sm:gap-4">
        {[
          ["Total", stats.total, "text-[#0f2140] dark:text-white"],
          ["In Progress", stats.active, "text-amber-600 dark:text-amber-400"],
          ["Completed", stats.completed, "text-emerald-600 dark:text-emerald-400"],
        ].map(([label, value, color]) => (
          <div key={label} className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 shadow-soft">
            <div className="text-[11px] font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">{label}</div>
            <div className={cn("text-2xl font-extrabold mt-1", color)}>{value}</div>
          </div>
        ))}
      </div>

      {/* Search & Filter */}
      <div className="flex flex-col sm:flex-row gap-3 items-stretch sm:items-center justify-between">
        <div className="relative flex-1 max-w-md">
          <Search size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
          <input
            type="text"
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search by service, ID, or department..."
            className="w-full pl-9 pr-4 py-2 rounded-xl text-sm border border-slate-200 dark:border-night-border bg-white dark:bg-night-surface dark:text-white focus:border-blue-500 focus:ring-4 focus:ring-blue-500/10 outline-none transition"
          />
        </div>
        <div className="flex gap-1.5 overflow-x-auto pb-1 sm:pb-0">
          {FILTER_TABS.map((tab) => (
            <button
              key={tab.key}
              type="button"
              onClick={() => setFilter(tab.key)}
              className={cn(
                "px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors",
                filter === tab.key
                  ? "bg-[#0f2140] dark:bg-blue-600 text-white"
                  : "bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border text-slate-600 dark:text-slate-300 hover:bg-slate-50 dark:hover:bg-night-elevated"
              )}
            >
              {tab.label}
            </button>
          ))}
        </div>
      </div>

      {listError && <ErrorBanner message={listError} onRetry={loadApps} />}

      {/* Parent Service Requests grouping independent child applications */}
      {serviceRequests.length > 0 && (
        <div className="space-y-3">
          <div className="text-xs font-semibold uppercase tracking-wider text-slate-500 dark:text-slate-400">
            Parent Service Requests ({serviceRequests.length})
          </div>
          {serviceRequests.map((req) => (
            <div
              key={req.id}
              className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft space-y-3"
            >
              <div className="flex flex-wrap items-start justify-between gap-2">
                <div>
                  <div className="font-bold text-sm text-[#0f2140] dark:text-white">{req.description}</div>
                  <div className="font-mono text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                    {req.requestReference} • {req.requestType} • Source: {req.source}
                  </div>
                </div>
                <Badge tone={toneOfStatus(req.overallStatus)} dot>
                  {req.overallStatus}
                </Badge>
              </div>
              {Array.isArray(req.operations) && req.operations.length > 0 && (
                <div className="grid sm:grid-cols-2 lg:grid-cols-3 gap-2.5 pt-2 border-t border-slate-100 dark:border-night-border">
                  {req.operations.map((op) => {
                    const app = op.application
                    return (
                      <div
                        key={op.id}
                        className="rounded-xl p-3 bg-slate-50 dark:bg-night-elevated border border-slate-200/60 dark:border-night-border space-y-1.5"
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="text-xs font-bold text-[#0f2140] dark:text-white">{op.serviceCode}</span>
                          <Badge tone={toneOfStatus(app?.applicationStatus || op.operationStatus)} dot>
                            {app?.applicationStatus || op.operationStatus}
                          </Badge>
                        </div>
                        <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono">
                          {app?.applicationReference || op.operationReference}
                        </div>
                        {app?.externalPortalReference && (
                          <div className="text-[10px] text-slate-500 dark:text-slate-400">
                            External Ref: <span className="font-mono">{app.externalPortalReference}</span>
                          </div>
                        )}
                      </div>
                    )
                  })}
                </div>
              )}
            </div>
          ))}
        </div>
      )}

      {loadingList ? (
        <div className="grid md:grid-cols-2 gap-4">
          <CardSkeleton lines={4} />
          <CardSkeleton lines={4} />
        </div>
      ) : filteredApps.length === 0 ? (
        <EmptyState
          icon={FileText}
          title={apps.length === 0 ? "No applications yet" : "No matching applications"}
          description={
            apps.length === 0
              ? "Start a request from Citizen Home and Samanvay will prepare and track your applications here."
              : "Try clearing your search term or switching status filters."
          }
          action={
            apps.length === 0 ? (
              <Link to="/citizen">
                <Button size="sm">Start a Request</Button>
              </Link>
            ) : (
              <Button size="sm" variant="secondary" onClick={() => { setSearch(""); setFilter("ALL") }}>
                Clear Filters
              </Button>
            )
          }
        />
      ) : (
        <div className="grid md:grid-cols-2 gap-4">
          {filteredApps.map((a) => {
            const title = a.service || `${a.serviceCode || "SERVICE"} Application`
            const ref = a.applicationReference || a.id
            const progress = a.progress ?? progressOf(a)
            const status = a.statusDetail || a.applicationStatus || a.status
            return (
              <div
                key={a.id}
                className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft hover:shadow-md hover:border-blue-300 dark:hover:border-blue-700 transition-all flex flex-col"
              >
                <div className="flex items-start justify-between gap-2">
                  <div className="min-w-0">
                    <div className="font-bold text-base text-[#0f2140] dark:text-white truncate">{title}</div>
                    <div className="font-mono text-xs text-slate-500 dark:text-slate-400 mt-0.5">{ref}</div>
                  </div>
                  <Badge tone={toneOfStatus(status)} dot>{status}</Badge>
                </div>
                <div className="text-xs text-slate-500 dark:text-slate-400 mt-3">
                  {isNotYetSubmitted(a) ? "Created" : "Submitted"} {formatDate(a.submittedAt || a.createdAt)} • {a.dept || a.department || a.serviceCode || "Government Dept"}
                </div>
                <div className="mt-4">
                  <ProgressBar value={progress} />
                </div>
                <Link
                  to={`/citizen/applications/${encodeURIComponent(a.id)}`}
                  className="mt-4 inline-flex items-center justify-center gap-2 bg-[#0f2140] dark:bg-blue-600 text-white px-4 py-2.5 rounded-xl text-xs font-semibold hover:bg-[#1a3a5c] dark:hover:bg-blue-500 transition-colors"
                >
                  <FileText size={14} />
                  View Timeline & Details
                  <ArrowRight size={13} />
                </Link>
              </div>
            )
          })}
        </div>
      )}
    </div>
  )
}
