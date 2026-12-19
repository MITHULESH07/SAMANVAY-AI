import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { orchestrate, getEventsUrl, approveApplication, synthesizeSpeech } from "../services/api"
import {
  CheckCircle,
  Loader2,
  Clock,
  FileText,
  ArrowRight,
  AlertCircle,
  BookOpen,
  ShieldCheck,
  UserCheck,
  ClipboardCheck,
  Pencil,
  Volume2,
  VolumeX,
  Square,
  RotateCcw,
  Sparkles,
  ExternalLink,
} from "lucide-react"
import DocumentUploadSection from "../components/DocumentUploadSection"
import {
  getCitizenProfile,
  toCitizenPayload,
  saveCitizenProfile,
  formatDobForDisplay,
} from "../utils/citizenProfile"
import Button from "../components/ui/Button"
import Badge from "../components/ui/Badge"
import ErrorBanner from "../components/ui/ErrorBanner"
import { cn } from "../utils/cn"

const CITIZEN_STEPS = [
  { key: "understand", label: "Understanding request" },
  { key: "verify", label: "Verifying identity" },
  { key: "knowledge", label: "Searching policy guidance" },
  { key: "docs", label: "Checking required documents" },
  { key: "process", label: "Preparing applications" },
  { key: "schemes", label: "Checking eligible schemes" },
  { key: "ready", label: "Finalizing summary" },
]

export default function Workspace() {
  const query =
    localStorage.getItem("samanvay_query") ||
    "I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for."
  const [profile] = useState(() => getCitizenProfile())
  const [addressSyncNote, setAddressSyncNote] = useState(null)
  const nav = useNavigate()

  useEffect(() => {
    if (!getCitizenProfile()) nav("/citizen", { replace: true })
  }, [nav])

  const [loading, setLoading] = useState(true)
  const [data, setData] = useState(null)
  const [error, setError] = useState(null)
  const [stepStates, setStepStates] = useState({
    understand: "running",
    verify: "pending",
    knowledge: "pending",
    docs: "pending",
    process: "pending",
    schemes: "pending",
    ready: "pending",
  })
  const [partialNotice, setPartialNotice] = useState(null)
  const [reviewRequestId, setReviewRequestId] = useState(null)
  const [review, setReview] = useState(null)
  const [approving, setApproving] = useState(false)
  const [approvalResult, setApprovalResult] = useState(null)
  const [approvalError, setApprovalError] = useState(null)
  const [autoSpeak, setAutoSpeak] = useState(true)
  const [speaking, setSpeaking] = useState(false)
  const eventSourceRef = useRef(null)
  const audioRef = useRef(null)
  const audioUrlRef = useRef(null)
  const autoSpeakRef = useRef(true)

  useEffect(() => {
    autoSpeakRef.current = autoSpeak
  }, [autoSpeak])

  const stopSpeaking = () => {
    if (audioRef.current) {
      audioRef.current.pause()
      audioRef.current = null
    }
    if (audioUrlRef.current) {
      URL.revokeObjectURL(audioUrlRef.current)
      audioUrlRef.current = null
    }
    setSpeaking(false)
  }

  const buildSpokenSummary = ({ finalData, reviewData, approvedData, errText }) => {
    if (errText) return `Something went wrong. ${errText}`
    if (approvedData) {
      return `Your application for ${approvedData.service || "the requested service"} has been submitted successfully.`
    }
    if (reviewData) {
      const elig = reviewData.eligibility?.eligible ? " You are eligible for this service." : ""
      return `Your ${reviewData.service || "application"} is ready for review. Identity is verified.${elig} Please review your details and click approve to submit.`
    }
    if (!finalData) return ""
    if (typeof finalData.summary === "string" && finalData.summary.trim()) {
      return finalData.summary.trim()
    }
    const parts = ["Your request has been processed."]
    const appCount = finalData.applications?.length || 0
    const schemeCount = finalData.eligibleSchemes?.length || 0
    if (appCount > 0) parts.push(`${appCount} service ${appCount === 1 ? "application was" : "applications were"} handled.`)
    if (schemeCount > 0) parts.push(`You are eligible for ${schemeCount} government ${schemeCount === 1 ? "scheme" : "schemes"}.`)
    return parts.join(" ")
  }

  const speakText = async (text) => {
    const clean = (text || "").trim()
    if (!clean) return
    stopSpeaking()
    setSpeaking(true)
    try {
      const wavBlob = await synthesizeSpeech(clean)
      const url = URL.createObjectURL(wavBlob)
      audioUrlRef.current = url
      const audio = new Audio(url)
      audioRef.current = audio
      audio.onended = () => stopSpeaking()
      audio.onerror = () => stopSpeaking()
      await audio.play()
    } catch {
      stopSpeaking()
    }
  }

  const setStep = (key, status) => {
    setStepStates((prev) => ({ ...prev, [key]: status }))
  }

  const run = async () => {
    if (eventSourceRef.current) {
      eventSourceRef.current.close()
      eventSourceRef.current = null
    }

    setLoading(true)
    setData(null)
    setError(null)
    setPartialNotice(null)
    setReview(null)
    setReviewRequestId(null)
    setApprovalResult(null)
    setApprovalError(null)
    setApproving(false)
    setStepStates({
      understand: "running",
      verify: "pending",
      knowledge: "pending",
      docs: "pending",
      process: "pending",
      schemes: "pending",
      ready: "pending",
    })

    try {
      const initRes = await orchestrate(query, toCitizenPayload(profile))
      const requestId = initRes.requestId
      if (!requestId) throw new Error("No requestId returned from server")
      setReviewRequestId(requestId)

      try {
        localStorage.setItem("samanvay_last_request", requestId)
      } catch {
        /* ignore */
      }

      const es = new EventSource(getEventsUrl(requestId))
      eventSourceRef.current = es

      const handleEvent = (eventObj) => {
        const { type, agent, result } = eventObj

        if (type === "orchestration_started" || type === "planner_started") {
          setStep("understand", "running")
        } else if (type === "planner_completed") {
          setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }))
        } else if (type === "rag_started" || type === "rag_search_started") {
          setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }))
        } else if (type === "rag_search_completed" || type === "rag_completed") {
          setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }))
        } else if (type === "rag_failed") {
          setStepStates((prev) => ({ ...prev, knowledge: "completed" }))
        } else if (type === "agent_started") {
          if (agent === "Identity Agent") setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }))
          else if (agent === "RAG Agent") setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }))
          else if (agent === "Document Agent") setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }))
          else if (agent === "Government Service Agent") setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }))
          else if (agent === "Eligibility Agent") setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }))
          else if (agent === "Status Agent") setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }))
        } else if (type === "agent_completed") {
          if (agent === "Identity Agent") setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }))
          else if (agent === "RAG Agent") setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }))
          else if (agent === "Document Agent") setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }))
          else if (agent === "Government Service Agent") setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }))
          else if (agent === "Eligibility Agent") setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }))
          else if (agent === "Status Agent") setStepStates((prev) => ({ ...prev, ready: "completed" }))
        } else if (type === "application_created") {
          setStepStates((prev) => ({ ...prev, process: "running" }))
        } else if (type === "application_ready_for_review") {
          if (eventObj.pendingApplication) {
            setReview({ ...eventObj.pendingApplication, requestId: eventObj.requestId || requestId })
          }
        } else if (type === "application_approved" || type === "application_submitting") {
          setApproving(true)
        } else if (type === "application_submitted") {
          setApproving(false)
          if (eventObj.application) setApprovalResult(eventObj.application)
        } else if (type === "application_submission_failed") {
          setApproving(false)
          setApprovalError(eventObj.error || "Application submission failed. Please try again.")
        } else if (type === "agent_failed" || type === "tool_failed") {
          setPartialNotice("One service could not be completed right now. Your other requested services have been processed.")
        } else if (type === "orchestration_completed") {
          setStepStates({
            understand: "completed",
            verify: "completed",
            knowledge: "completed",
            docs: "completed",
            process: "completed",
            schemes: "completed",
            ready: "completed",
          })
          const finalData = result || eventObj
          if (finalData?.status === "READY_FOR_REVIEW" && finalData?.pendingApplication) {
            const rev = { ...finalData.pendingApplication, requestId: finalData.requestId || requestId }
            setReview(rev)
            setData(finalData)
            setLoading(false)
            if (autoSpeakRef.current) speakText(buildSpokenSummary({ finalData, reviewData: rev }))
            es.close()
            return
          }
          setData(finalData)
          setLoading(false)
          if (autoSpeakRef.current) speakText(buildSpokenSummary({ finalData }))
          try {
            const doneCity = finalData?.request?.city
            const current = getCitizenProfile()
            const hasAddressApp = (finalData?.applications || []).some((a) => /address/i.test(a.service || ""))
            if (current && doneCity && hasAddressApp && doneCity !== current.city) {
              saveCitizenProfile({ ...current, city: doneCity })
              setAddressSyncNote(`Your saved profile city was updated to ${doneCity} after the address service completed.`)
            }
          } catch {
            /* ignore */
          }
          es.close()
        } else if (type === "orchestration_failed") {
          setError(eventObj.error || "Orchestration encountered an error")
          setLoading(false)
          es.close()
        }
      }

      const eventTypes = [
        "orchestration_started", "planner_started", "planner_completed",
        "rag_started", "rag_search_started", "rag_search_completed", "rag_completed", "rag_failed",
        "agent_started", "agent_completed", "agent_failed",
        "tool_started", "tool_completed", "tool_failed",
        "connector_started", "connector_completed",
        "application_created", "application_ready_for_review", "application_approved",
        "application_submitting", "application_submitted", "application_submission_failed",
        "orchestration_completed", "orchestration_failed",
      ]

      eventTypes.forEach((evtType) => {
        es.addEventListener(evtType, (e) => {
          try { handleEvent(JSON.parse(e.data)) } catch { /* ignore */ }
        })
      })
      es.onmessage = (e) => {
        try { handleEvent(JSON.parse(e.data)) } catch { /* ignore */ }
      }
    } catch (e) {
      setError(e.message || "Failed to start orchestration")
      setLoading(false)
    }
  }

  useEffect(() => {
    run()
    return () => {
      if (eventSourceRef.current) eventSourceRef.current.close()
      stopSpeaking()
    }
  }, [])

  const handleApprove = async () => {
    const rid = review?.requestId || reviewRequestId
    if (!rid || approving) return
    setApproving(true)
    setApprovalError(null)
    try {
      const res = await approveApplication(rid)
      if (res?.application) {
        setApprovalResult(res.application)
        if (autoSpeakRef.current) speakText(buildSpokenSummary({ approvedData: res.application }))
      } else {
        throw new Error("No application returned from server")
      }
    } catch (e) {
      setApprovalError(e.message || "Approval failed. Please try again.")
    } finally {
      setApproving(false)
    }
  }

  const apps = data?.applications || []
  const schemes = data?.eligibleSchemes || []
  const allDocs = [...(data?.requiredDocuments?.income || []), ...(data?.requiredDocuments?.address || [])]
  const knowledge = data?.knowledge
  const completedCount = CITIZEN_STEPS.filter((s) => stepStates[s.key] === "completed").length
  const progressPct = Math.round((completedCount / CITIZEN_STEPS.length) * 100)

  return (
    <div className="max-w-7xl mx-auto px-4 sm:px-6 py-8">
      {/* Top Bar */}
      <div className="flex flex-wrap items-center justify-between gap-4 mb-6">
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-2xl md:text-3xl font-extrabold tracking-tight text-[#0f2140] dark:text-white">
              Live Coordination
            </h1>
            {loading ? (
              <Badge tone="info" dot pulse>Running</Badge>
            ) : error ? (
              <Badge tone="error" dot>Error</Badge>
            ) : review && !approvalResult ? (
              <Badge tone="warning" dot pulse>Awaiting Approval</Badge>
            ) : (
              <Badge tone="success" dot>Completed</Badge>
            )}
          </div>
          {reviewRequestId && (
            <div className="text-xs font-mono text-slate-500 dark:text-slate-400 mt-1">
              Request ID: {reviewRequestId}
            </div>
          )}
        </div>

        <div className="flex items-center gap-2 flex-wrap">
          <button
            type="button"
            onClick={() => {
              const next = !autoSpeak
              setAutoSpeak(next)
              if (!next) stopSpeaking()
            }}
            className={cn(
              "inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
              autoSpeak
                ? "bg-emerald-50 dark:bg-emerald-950/40 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800"
                : "bg-white dark:bg-night-surface text-slate-600 dark:text-slate-300 border-slate-200 dark:border-night-border"
            )}
          >
            {autoSpeak ? <Volume2 size={13} /> : <VolumeX size={13} />}
            {autoSpeak ? "Auto-read On" : "Auto-read Off"}
          </button>

          {(data || review || approvalResult || error) && (
            <Button
              size="sm"
              variant={speaking ? "danger" : "primary"}
              onClick={() =>
                speaking
                  ? stopSpeaking()
                  : speakText(buildSpokenSummary({ finalData: data, reviewData: review, approvedData: approvalResult, errText: error }))
              }
            >
              {speaking ? <Square size={12} /> : <Volume2 size={13} />}
              {speaking ? "Stop Voice" : "Read Aloud"}
            </Button>
          )}

          <Button size="sm" variant="secondary" onClick={() => nav("/citizen")}>
            <Sparkles size={13} />
            New Request
          </Button>
        </div>
      </div>

      {/* Main Split Grid */}
      <div className="grid lg:grid-cols-12 gap-6 items-start">
        {/* Left: Sticky Query & Live Stepper */}
        <div className="lg:col-span-4 lg:sticky lg:top-24 space-y-4">
          <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
            <div className="text-[11px] font-bold uppercase tracking-wider text-slate-400 dark:text-slate-500">
              Your Request
            </div>
            <p className="mt-2 text-sm leading-relaxed bg-blue-50/70 dark:bg-night-elevated border border-blue-100 dark:border-night-border rounded-xl p-3.5 text-slate-800 dark:text-slate-100">
              “{query}”
            </p>

            {/* Progress bar */}
            <div className="mt-5">
              <div className="flex items-center justify-between text-xs mb-1.5">
                <span className="font-semibold text-slate-700 dark:text-slate-200">Progress</span>
                <span className="font-mono font-semibold text-blue-600 dark:text-blue-400">{progressPct}%</span>
              </div>
              <div className="h-2 bg-slate-100 dark:bg-night-elevated rounded-full overflow-hidden">
                <div
                  className={cn(
                    "h-full rounded-full transition-all duration-500",
                    progressPct === 100 ? "bg-emerald-500" : "bg-blue-600 dark:bg-blue-500"
                  )}
                  style={{ width: `${progressPct}%` }}
                />
              </div>
            </div>

            {/* Vertical Stepper */}
            <div className="mt-5">
              {CITIZEN_STEPS.map((s, idx) => {
                const st = stepStates[s.key] || "pending"
                const done = st === "completed"
                const running = st === "running"
                return (
                  <div key={s.key} className="flex gap-3">
                    <div className="flex flex-col items-center">
                      <div
                        className={cn(
                          "w-7 h-7 rounded-full flex items-center justify-center shrink-0 transition-all duration-300",
                          done
                            ? "bg-emerald-500 text-white"
                            : running
                            ? "bg-blue-600 text-white ring-4 ring-blue-500/15"
                            : "bg-slate-100 dark:bg-night-elevated text-slate-400 dark:text-slate-500"
                        )}
                      >
                        {done ? <CheckCircle size={14} /> : running ? <Loader2 size={14} className="animate-spin" /> : <Clock size={13} />}
                      </div>
                      {idx < CITIZEN_STEPS.length - 1 && (
                        <div className={cn("w-0.5 h-6 my-0.5 transition-colors", done ? "bg-emerald-300 dark:bg-emerald-800" : "bg-slate-200 dark:bg-night-border")} />
                      )}
                    </div>
                    <div className="pt-1">
                      <div
                        className={cn(
                          "text-xs transition-colors",
                          done
                            ? "text-slate-800 dark:text-slate-100 font-semibold"
                            : running
                            ? "text-blue-600 dark:text-blue-400 font-semibold"
                            : "text-slate-400 dark:text-slate-500"
                        )}
                      >
                        {s.label}
                      </div>
                    </div>
                  </div>
                )
              })}
            </div>

            {reviewRequestId && (
              <button
                type="button"
                onClick={() => nav(`/admin/requests/${encodeURIComponent(reviewRequestId)}`)}
                className="mt-4 w-full inline-flex items-center justify-center gap-1.5 text-xs font-medium text-slate-500 dark:text-slate-400 hover:text-violet-600 dark:hover:text-violet-400 py-2 rounded-xl border border-dashed border-slate-200 dark:border-night-border transition-colors"
              >
                <ExternalLink size={12} />
                Inspect Admin Trace
              </button>
            )}
          </div>
        </div>

        {/* Right: Results, HITL Review, Knowledge & Docs */}
        <div className="lg:col-span-8 space-y-5">
          {partialNotice && (
            <div className="flex items-start gap-2.5 text-sm text-amber-800 dark:text-amber-300 bg-amber-50 dark:bg-amber-950/30 border border-amber-200 dark:border-amber-800 rounded-2xl p-4">
              <AlertCircle size={18} className="shrink-0 mt-0.5" />
              <span>{partialNotice}</span>
            </div>
          )}

          {error && <ErrorBanner message={`Something went wrong: ${error}`} onRetry={run} retryLabel="Run Again" />}

          {loading && !error && (
            <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-8 text-center shadow-soft space-y-3">
              <div className="w-12 h-12 rounded-2xl bg-blue-50 dark:bg-blue-950/50 text-blue-600 dark:text-blue-400 flex items-center justify-center mx-auto">
                <Loader2 size={24} className="animate-spin" />
              </div>
              <h3 className="font-bold text-base text-[#0f2140] dark:text-white">Coordinating specialist agents…</h3>
              <p className="text-xs text-slate-500 dark:text-slate-400 max-w-md mx-auto leading-relaxed">
                We are verifying your identity, searching policy guidelines, and preparing your service details in real time.
              </p>
            </div>
          )}

          {/* Human-in-the-loop Review Card */}
          {review && !approvalResult && (
            <div className="bg-white dark:bg-night-surface border-2 border-blue-400 dark:border-blue-600 rounded-3xl p-6 sm:p-7 shadow-glow animate-fade-in">
              <div className="flex items-start justify-between gap-3 flex-wrap">
                <div className="flex items-center gap-2.5">
                  <div className="w-10 h-10 rounded-xl bg-blue-600 text-white flex items-center justify-center">
                    <ClipboardCheck size={20} />
                  </div>
                  <div>
                    <h2 className="text-lg font-bold text-[#0f2140] dark:text-white">Review Before Submission</h2>
                    <p className="text-xs text-slate-500 dark:text-slate-400">Nothing has been submitted yet — please verify and approve.</p>
                  </div>
                </div>
                <Badge tone="warning" dot>Human-in-the-Loop</Badge>
              </div>

              <div className="mt-5 bg-slate-50 dark:bg-night-elevated border border-slate-200/70 dark:border-night-border rounded-2xl p-4">
                <div className="text-[11px] uppercase tracking-wider text-slate-500 dark:text-slate-400 font-bold">
                  Prepared Service Application
                </div>
                <div className="font-bold text-base text-[#0f2140] dark:text-white mt-0.5">
                  {review.service || "Income Certificate"}
                </div>
              </div>

              <div className="mt-5">
                <div className="text-[11px] uppercase tracking-wider text-slate-500 dark:text-slate-400 font-bold">
                  Applicant Summary
                </div>
                <div className="mt-2.5 grid sm:grid-cols-2 gap-3 text-sm">
                  {[
                    ["Name", review.details?.name || profile?.name],
                    ["Date of Birth", formatDobForDisplay(review.details?.dateOfBirth || profile?.dob)],
                    ["Mobile", review.details?.mobile || profile?.mobile],
                    ["Citizen ID", review.details?.citizenId || profile?.citizenId, true],
                  ]
                    .filter(([, v]) => Boolean(v))
                    .map(([label, val, mono]) => (
                      <div key={label} className="bg-slate-50/60 dark:bg-night-elevated/60 rounded-xl p-3 border border-slate-200/60 dark:border-night-border">
                        <div className="text-[11px] text-slate-500 dark:text-slate-400">{label}</div>
                        <div className={cn("font-semibold text-slate-900 dark:text-slate-100 mt-0.5", mono && "font-mono")}>
                          {val}
                        </div>
                      </div>
                    ))}
                  <div className="sm:col-span-2 bg-slate-50/60 dark:bg-night-elevated/60 rounded-xl p-3 border border-slate-200/60 dark:border-night-border">
                    <div className="text-[11px] text-slate-500 dark:text-slate-400">Address</div>
                    <div className="font-semibold text-slate-900 dark:text-slate-100 mt-0.5">
                      {[review.details?.address || profile?.address, review.details?.city || profile?.city, review.details?.state || profile?.state, review.details?.pinCode || profile?.pinCode]
                        .filter(Boolean)
                        .join(", ")}
                    </div>
                  </div>
                </div>
              </div>

              <div className="mt-5">
                <div className="text-[11px] uppercase tracking-wider text-slate-500 dark:text-slate-400 font-bold">
                  Verification Checks
                </div>
                <div className="mt-2.5 flex flex-wrap gap-2">
                  <Badge tone="success"><CheckCircle size={12} /> Identity Verified</Badge>
                  <Badge tone="success">
                    <CheckCircle size={12} /> Documents Ready ({review.requiredDocuments?.length || 0})
                  </Badge>
                  <Badge tone={review.eligibility?.eligible ? "success" : "info"}>
                    <CheckCircle size={12} /> {review.eligibility?.eligible ? "Eligible" : "Eligibility Checked"}
                  </Badge>
                </div>
                {(review.requiredDocuments?.length || 0) > 0 && (
                  <ul className="mt-3 text-xs text-slate-600 dark:text-slate-300 space-y-1 list-disc ml-5">
                    {review.requiredDocuments.map((d, i) => <li key={i}>{d}</li>)}
                  </ul>
                )}
              </div>

              {approvalError && (
                <div className="mt-4">
                  <ErrorBanner message={approvalError} />
                </div>
              )}

              <div className="mt-6 flex flex-col sm:flex-row gap-3">
                <Button size="lg" onClick={handleApprove} loading={approving} className="flex-1 sm:flex-none">
                  {approving ? "Submitting…" : "Approve & Submit Application"}
                  {!approving && <ArrowRight size={16} />}
                </Button>
                <Button size="lg" variant="secondary" disabled={approving} onClick={() => nav("/citizen/profile")}>
                  <Pencil size={15} />
                  Edit Details
                </Button>
              </div>
            </div>
          )}

          {/* Approval Success */}
          {approvalResult && (
            <div className="bg-white dark:bg-night-surface border-2 border-emerald-400 dark:border-emerald-700 rounded-3xl p-6 sm:p-7 shadow-soft animate-fade-in">
              <div className="flex items-center gap-3">
                <div className="w-11 h-11 rounded-2xl bg-emerald-500 text-white flex items-center justify-center">
                  <CheckCircle size={22} />
                </div>
                <div>
                  <h2 className="text-lg font-bold text-[#0f2140] dark:text-white">Application Submitted</h2>
                  <p className="text-xs text-slate-600 dark:text-slate-300">Your approved application has been forwarded to the department.</p>
                </div>
              </div>
              <div className="mt-4 bg-emerald-50/70 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 rounded-2xl p-4">
                <div className="text-[11px] uppercase tracking-wider text-emerald-700 dark:text-emerald-400 font-bold">
                  Application Reference ID
                </div>
                <div className="font-mono text-lg font-bold text-[#0f2140] dark:text-white mt-0.5">
                  {approvalResult.id}
                </div>
                <div className="text-xs text-slate-600 dark:text-slate-300 mt-1">
                  {approvalResult.service} • {approvalResult.statusDetail || approvalResult.status}
                </div>
              </div>
              <Button className="mt-5" onClick={() => nav(`/citizen/applications/${encodeURIComponent(approvalResult.id)}`)}>
                <FileText size={15} />
                Track Application
                <ArrowRight size={15} />
              </Button>
            </div>
          )}

          {/* Standard Results */}
          {data && !review && (
            <div className="space-y-5 animate-fade-in">
              {/* Identity + Profile Summary */}
              {profile && (
                <div className="grid sm:grid-cols-2 gap-4">
                  <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
                    <div className="flex items-center gap-2 font-bold text-sm text-[#0f2140] dark:text-white">
                      <ShieldCheck size={18} className="text-emerald-500" />
                      Identity Verification
                    </div>
                    <ul className="mt-3 space-y-2 text-xs text-slate-700 dark:text-slate-200">
                      <li className="flex items-center gap-2"><CheckCircle size={14} className="text-emerald-500" /> Citizen profile verified</li>
                      <li className="flex items-center gap-2"><CheckCircle size={14} className="text-emerald-500" /> ID matched ({profile.citizenId})</li>
                      <li className="flex items-center gap-2"><CheckCircle size={14} className="text-emerald-500" /> Reused across all services</li>
                    </ul>
                  </div>
                  <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex items-center gap-2 font-bold text-sm text-[#0f2140] dark:text-white">
                        <UserCheck size={18} className="text-blue-600 dark:text-blue-400" />
                        Applicant Profile
                      </div>
                      <Badge tone="info">Auto-filled</Badge>
                    </div>
                    <div className="mt-3 text-xs space-y-1 text-slate-600 dark:text-slate-300">
                      <div className="font-semibold text-sm text-slate-900 dark:text-white">{profile.name}</div>
                      <div>{profile.address}, {profile.city}, {profile.state} – {profile.pinCode}</div>
                      <div className="font-mono text-slate-500">{formatDobForDisplay(profile.dob)}</div>
                    </div>
                  </div>
                </div>
              )}

              {addressSyncNote && (
                <div className="text-xs font-medium text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-950/30 border border-emerald-200 dark:border-emerald-800 rounded-xl px-4 py-2.5">
                  {addressSyncNote}
                </div>
              )}

              {/* RAG Grounded Guidance */}
              {knowledge && knowledge.answer && (
                <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border border-l-4 border-l-blue-600 dark:border-l-blue-500 rounded-2xl p-5 shadow-soft">
                  <div className="flex items-center justify-between gap-2 flex-wrap">
                    <div className="flex items-center gap-2 font-bold text-sm text-blue-900 dark:text-blue-300">
                      <BookOpen size={17} />
                      Grounded Information & Guidance
                    </div>
                    <Badge tone="success"><ShieldCheck size={12} /> RAG Verified</Badge>
                  </div>
                  <div className="mt-3 text-sm text-slate-700 dark:text-slate-200 whitespace-pre-line leading-relaxed bg-slate-50 dark:bg-night-elevated p-4 rounded-xl border border-slate-200/60 dark:border-night-border">
                    {knowledge.answer}
                  </div>
                  {knowledge.sources?.length > 0 && (
                    <div className="mt-3 flex flex-wrap gap-2">
                      {knowledge.sources.map((src, idx) => (
                        <span
                          key={idx}
                          className="inline-flex items-center gap-1.5 text-xs bg-blue-50 dark:bg-night-elevated text-blue-700 dark:text-blue-300 border border-blue-200/80 dark:border-night-border px-3 py-1 rounded-lg font-medium"
                        >
                          {src.title}
                          {src.department && <span className="text-slate-400">• {src.department}</span>}
                        </span>
                      ))}
                    </div>
                  )}
                </div>
              )}

              {/* Applications & Schemes */}
              {(apps.length > 0 || schemes.length > 0) && (
                <div className="grid md:grid-cols-2 gap-4">
                  {apps.map((a) => (
                    <div key={a.id} className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
                      <div className="flex items-start justify-between gap-2">
                        <div className="font-bold text-sm text-[#0f2140] dark:text-white">{a.service}</div>
                        <Badge tone="success">{a.status}</Badge>
                      </div>
                      <div className="text-[11px] text-slate-400 mt-3">Application ID</div>
                      <div className="font-mono text-sm font-semibold dark:text-slate-100">{a.id}</div>
                    </div>
                  ))}
                  {schemes.length > 0 && (
                    <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
                      <div className="flex items-center justify-between">
                        <div className="font-bold text-sm text-[#0f2140] dark:text-white">Eligible Schemes</div>
                        <Badge tone="info">{schemes.length} matched</Badge>
                      </div>
                      <ul className="text-xs mt-3 space-y-2 text-slate-700 dark:text-slate-200">
                        {schemes.map((s) => (
                          <li key={s.id} className="flex items-start gap-2">
                            <CheckCircle size={14} className="text-emerald-500 shrink-0 mt-0.5" />
                            <span>
                              <strong className="font-semibold">{s.name}</strong> —{" "}
                              <span className="text-slate-500 dark:text-slate-400">{s.benefit}</span>
                            </span>
                          </li>
                        ))}
                      </ul>
                    </div>
                  )}
                </div>
              )}

              {/* Document Upload & Verification */}
              <DocumentUploadSection requestId={data?.requestId} />

              {allDocs.length > 0 && (
                <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft">
                  <div className="font-bold text-sm text-[#0f2140] dark:text-white">Required Document Checklist</div>
                  <div className="grid sm:grid-cols-2 gap-2 mt-3">
                    {allDocs.map((d, i) => (
                      <div key={i} className="flex items-center gap-2 text-xs text-slate-700 dark:text-slate-200 bg-slate-50 dark:bg-night-elevated rounded-xl px-3 py-2 border border-slate-200/60 dark:border-night-border">
                        <CheckCircle size={14} className="text-emerald-500 shrink-0" />
                        <span>{d}</span>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {/* Next Steps */}
              <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-5 shadow-soft flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                <div>
                  <div className="font-bold text-sm text-[#0f2140] dark:text-white">All done! What’s next?</div>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
                    Track submitted applications, upload supporting documents, or start a new request.
                  </p>
                </div>
                <div className="flex gap-2 shrink-0">
                  <Button size="sm" onClick={() => nav("/citizen/applications")}>
                    <FileText size={14} />
                    My Applications
                    <ArrowRight size={14} />
                  </Button>
                  <Button size="sm" variant="ghost" onClick={run}>
                    <RotateCcw size={14} />
                  </Button>
                </div>
              </div>
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
