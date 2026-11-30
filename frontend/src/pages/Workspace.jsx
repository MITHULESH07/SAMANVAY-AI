import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { orchestrate, getEventsUrl, approveApplication, synthesizeSpeech } from "../services/api"
import { CheckCircle, Loader2, Clock, FileText, ArrowRight, AlertCircle, BookOpen, ExternalLink, ShieldCheck, UserCheck, ClipboardCheck, Pencil, Volume2, VolumeX, Square } from "lucide-react"
import DocumentUploadSection from "../components/DocumentUploadSection"
import { getCitizenProfile, toCitizenPayload, saveCitizenProfile, formatDobForDisplay } from "../utils/citizenProfile"

const CITIZEN_STEPS = [
  { key: "understand", label: "Understanding your request..." },
  { key: "verify", label: "Verifying your details..." },
  { key: "knowledge", label: "Finding relevant information..." },
  { key: "docs", label: "Checking required documents..." },
  { key: "process", label: "Processing your applications..." },
  { key: "schemes", label: "Checking available schemes..." },
  { key: "ready", label: "Preparing your results..." },
];

export default function Workspace(){
  const query = localStorage.getItem("samanvay_query") || "I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for.";
  const [profile] = useState(() => getCitizenProfile());
  const [addressSyncNote, setAddressSyncNote] = useState(null);

  useEffect(() => {
    if (!getCitizenProfile()) nav("/citizen", { replace: true });
  }, []);
  const [loading, setLoading] = useState(true);
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [stepStates, setStepStates] = useState({
    understand: "running",
    verify: "pending",
    knowledge: "pending",
    docs: "pending",
    process: "pending",
    schemes: "pending",
    ready: "pending",
  });
  const [partialNotice, setPartialNotice] = useState(null);
  // Human-in-the-loop review state (SIH demo): set when orchestration stops
  // at READY_FOR_REVIEW with a prepared (not yet submitted) application.
  const [reviewRequestId, setReviewRequestId] = useState(null);
  const [review, setReview] = useState(null);
  const [approving, setApproving] = useState(false);
  const [approvalResult, setApprovalResult] = useState(null);
  const [approvalError, setApprovalError] = useState(null);
  const [autoSpeak, setAutoSpeak] = useState(true);
  const [speaking, setSpeaking] = useState(false);
  const eventSourceRef = useRef(null);
  const audioRef = useRef(null);
  const audioUrlRef = useRef(null);
  const autoSpeakRef = useRef(true);
  const nav = useNavigate();

  useEffect(() => {
    autoSpeakRef.current = autoSpeak;
  }, [autoSpeak]);

  const stopSpeaking = () => {
    if (audioRef.current) {
      audioRef.current.pause();
      audioRef.current = null;
    }
    if (audioUrlRef.current) {
      URL.revokeObjectURL(audioUrlRef.current);
      audioUrlRef.current = null;
    }
    setSpeaking(false);
  };

  const buildSpokenSummary = ({ finalData, reviewData, approvedData, errText }) => {
    if (errText) return `Something went wrong. ${errText}`;
    if (approvedData) {
      return `Your application for ${approvedData.service || "the requested service"} has been submitted successfully.`;
    }
    if (reviewData) {
      const elig = reviewData.eligibility?.eligible ? " You are eligible for this service." : "";
      return `Your ${reviewData.service || "application"} is ready for review. Identity is verified.${elig} Please review your details and click approve to submit.`;
    }
    if (!finalData) return "";
    if (typeof finalData.summary === "string" && finalData.summary.trim()) {
      return finalData.summary.trim();
    }
    const parts = ["Your request has been processed."];
    const appCount = finalData.applications?.length || 0;
    const schemeCount = finalData.eligibleSchemes?.length || 0;
    if (appCount > 0) parts.push(`${appCount} service ${appCount === 1 ? "application was" : "applications were"} handled.`);
    if (schemeCount > 0) parts.push(`You are eligible for ${schemeCount} government ${schemeCount === 1 ? "scheme" : "schemes"}.`);
    return parts.join(" ");
  };

  const speakText = async (text) => {
    const clean = (text || "").trim();
    if (!clean) return;
    stopSpeaking();
    setSpeaking(true);
    try {
      const wavBlob = await synthesizeSpeech(clean);
      const url = URL.createObjectURL(wavBlob);
      audioUrlRef.current = url;
      const audio = new Audio(url);
      audioRef.current = audio;
      audio.onended = () => stopSpeaking();
      audio.onerror = () => stopSpeaking();
      await audio.play();
    } catch (err) {
      console.warn("Voice playback failed:", err);
      stopSpeaking();
    }
  };

  const setStep = (key, status) => {
    setStepStates((prev) => ({ ...prev, [key]: status }));
  };

  const run = async () => {
    if (eventSourceRef.current) {
      eventSourceRef.current.close();
      eventSourceRef.current = null;
    }

    setLoading(true);
    setData(null);
    setError(null);
    setPartialNotice(null);
    setReview(null);
    setReviewRequestId(null);
    setApprovalResult(null);
    setApprovalError(null);
    setApproving(false);
    setStepStates({
      understand: "running",
      verify: "pending",
      knowledge: "pending",
      docs: "pending",
      process: "pending",
      schemes: "pending",
      ready: "pending",
    });

    try {
      const initRes = await orchestrate(query, toCitizenPayload(profile));
      const requestId = initRes.requestId;
      if (!requestId) throw new Error("No requestId returned from server");
      setReviewRequestId(requestId);

      try {
        localStorage.setItem("samanvay_last_request", requestId);
      } catch { /* noop */ }

      // Connect to real Server-Sent Events stream
      const sseUrl = getEventsUrl(requestId);
      const es = new EventSource(sseUrl);
      eventSourceRef.current = es;

      const handleEvent = (eventObj) => {
        const { type, agent, result } = eventObj;

        if (type === "orchestration_started" || type === "planner_started") {
          setStep("understand", "running");
        } else if (type === "planner_completed") {
          setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }));
        } else if (type === "rag_started" || type === "rag_search_started") {
          setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }));
        } else if (type === "rag_search_completed" || type === "rag_completed") {
          setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }));
        } else if (type === "rag_failed") {
          setStepStates((prev) => ({ ...prev, knowledge: "completed" }));
        } else if (type === "agent_started") {
          if (agent === "Identity Agent") {
            setStepStates((prev) => ({ ...prev, understand: "completed", verify: "running" }));
          } else if (agent === "RAG Agent") {
            setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }));
          } else if (agent === "Document Agent") {
            setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }));
          } else if (agent === "Government Service Agent") {
            setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }));
          } else if (agent === "Eligibility Agent") {
            setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }));
          } else if (agent === "Status Agent") {
            setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }));
          }
        } else if (type === "agent_completed") {
          if (agent === "Identity Agent") {
            setStepStates((prev) => ({ ...prev, verify: "completed", knowledge: "running" }));
          } else if (agent === "RAG Agent") {
            setStepStates((prev) => ({ ...prev, knowledge: "completed", docs: "running" }));
          } else if (agent === "Document Agent") {
            setStepStates((prev) => ({ ...prev, docs: "completed", process: "running" }));
          } else if (agent === "Government Service Agent") {
            setStepStates((prev) => ({ ...prev, process: "completed", schemes: "running" }));
          } else if (agent === "Eligibility Agent") {
            setStepStates((prev) => ({ ...prev, schemes: "completed", ready: "running" }));
          } else if (agent === "Status Agent") {
            setStepStates((prev) => ({ ...prev, ready: "completed" }));
          }
        } else if (type === "application_created") {
          setStepStates((prev) => ({ ...prev, process: "running" }));
        } else if (type === "application_ready_for_review") {
          if (eventObj.pendingApplication) {
            setReview({ ...eventObj.pendingApplication, requestId: eventObj.requestId || requestId });
          }
        } else if (type === "application_approved" || type === "application_submitting") {
          setApproving(true);
        } else if (type === "application_submitted") {
          setApproving(false);
          if (eventObj.application) setApprovalResult(eventObj.application);
        } else if (type === "application_submission_failed") {
          setApproving(false);
          setApprovalError(eventObj.error || "Application submission failed. Please try again.");
        } else if (type === "agent_failed" || type === "tool_failed") {
          setPartialNotice("One service could not be completed right now. Your other requested services have been processed.");
        } else if (type === "orchestration_completed") {
          setStepStates({
            understand: "completed",
            verify: "completed",
            knowledge: "completed",
            docs: "completed",
            process: "completed",
            schemes: "completed",
            ready: "completed",
          });
          const finalData = result || eventObj;
          // Human-in-the-loop: initial orchestration stops here. Show the
          // Review screen — nothing has been submitted yet (no application ID).
          if (finalData?.status === "READY_FOR_REVIEW" && finalData?.pendingApplication) {
            const rev = { ...finalData.pendingApplication, requestId: finalData.requestId || requestId };
            setReview(rev);
            setData(finalData);
            setLoading(false);
            if (autoSpeakRef.current) {
              speakText(buildSpokenSummary({ finalData, reviewData: rev }));
            }
            es.close();
            return;
          }
          setData(finalData);
          setLoading(false);
          if (autoSpeakRef.current) {
            speakText(buildSpokenSummary({ finalData }));
          }
          // §6: only sync the stored profile AFTER the simulated service
          // succeeds, using the completed request's city — never overwrite
          // the profile up-front from the raw query text.
          try {
            const doneCity = finalData?.request?.city;
            const current = getCitizenProfile();
            const hasAddressApp = (finalData?.applications || []).some((a) => /address/i.test(a.service || ""));
            if (current && doneCity && hasAddressApp && doneCity !== current.city) {
              const updated = { ...current, city: doneCity };
              saveCitizenProfile(updated);
              setAddressSyncNote(`Your saved profile address was updated to ${doneCity} after the address service completed.`);
            }
          } catch { /* never break results on profile sync */ }
          es.close();
        } else if (type === "orchestration_failed") {
          setError(eventObj.error || "Orchestration encountered an error");
          setLoading(false);
          es.close();
        }
      };

      // Listen on all custom SSE events
      const eventTypes = [
        "orchestration_started",
        "planner_started",
        "planner_completed",
        "rag_started",
        "rag_search_started",
        "rag_search_completed",
        "rag_completed",
        "rag_failed",
        "agent_started",
        "agent_completed",
        "agent_failed",
        "tool_started",
        "tool_completed",
        "tool_failed",
        "connector_started",
        "connector_completed",
        "application_created",
        "application_ready_for_review",
        "application_approved",
        "application_submitting",
        "application_submitted",
        "application_submission_failed",
        "orchestration_completed",
        "orchestration_failed",
      ];

      eventTypes.forEach((evtType) => {
        es.addEventListener(evtType, (e) => {
          try {
            const parsed = JSON.parse(e.data);
            handleEvent(parsed);
          } catch (parseErr) {
            console.error("Failed to parse SSE event:", parseErr);
          }
        });
      });

      es.onmessage = (e) => {
        try {
          const parsed = JSON.parse(e.data);
          handleEvent(parsed);
        } catch { /* noop */ }
      };

      es.onerror = (err) => {
        console.error("SSE connection error:", err);
      };
    } catch (e) {
      setError(e.message || "Failed to start orchestration");
      setLoading(false);
    }
  };

  useEffect(() => {
    run();
    return () => {
      if (eventSourceRef.current) {
        eventSourceRef.current.close();
      }
      stopSpeaking();
    };
  }, []);

  // Explicit citizen approval — the ONLY path that submits the application.
  // Button is disabled while submission is in progress (idempotent backend).
  const handleApprove = async () => {
    const rid = review?.requestId || reviewRequestId;
    if (!rid || approving) return;
    setApproving(true);
    setApprovalError(null);
    try {
      const res = await approveApplication(rid);
      if (res?.application) {
        setApprovalResult(res.application);
        if (autoSpeakRef.current) {
          speakText(buildSpokenSummary({ approvedData: res.application }));
        }
      }
      else throw new Error("No application returned from server");
    } catch (e) {
      setApprovalError(e.message || "Approval failed. Please try again.");
    } finally {
      setApproving(false);
    }
  };

  const apps = data?.applications || [];
  const schemes = data?.eligibleSchemes || [];
  const incomeDocs = data?.requiredDocuments?.income || [];
  const addressDocs = data?.requiredDocuments?.address || [];
  const allDocs = [...incomeDocs, ...addressDocs];
  const knowledge = data?.knowledge;

  return (
    <div className="max-w-4xl mx-auto px-6 py-8">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">Your Request</h2>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => {
              const next = !autoSpeak;
              setAutoSpeak(next);
              if (!next) stopSpeaking();
            }}
            className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold border transition ${
              autoSpeak
                ? "bg-emerald-50 dark:bg-emerald-900/30 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800"
                : "bg-slate-100 dark:bg-night-elevated text-slate-600 dark:text-slate-300 border-slate-200 dark:border-night-border"
            }`}
            title="Toggle automatic voice read-aloud"
          >
            {autoSpeak ? <Volume2 size={13} /> : <VolumeX size={13} />}
            {autoSpeak ? "Auto-read On" : "Auto-read Off"}
          </button>
          {(data || review || approvalResult || error) && (
            <button
              type="button"
              onClick={() => {
                if (speaking) {
                  stopSpeaking();
                } else {
                  speakText(buildSpokenSummary({ finalData: data, reviewData: review, approvedData: approvalResult, errText: error }));
                }
              }}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold transition ${
                speaking
                  ? "bg-red-600 text-white hover:bg-red-700"
                  : "bg-[#0f2140] dark:bg-night-primary text-white hover:bg-[#1a3a5c]"
              }`}
            >
              {speaking ? <Square size={11} /> : <Volume2 size={13} />}
              {speaking ? "Stop Voice" : "Read Aloud"}
            </button>
          )}
        </div>
      </div>
      <div className="mt-3 bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
        <p className="text-sm bg-blue-50 dark:bg-night-elevated border border-blue-100 dark:border-night-border rounded-xl p-3 dark:text-slate-100">{query}</p>

        <div className="mt-5 space-y-3">
          {CITIZEN_STEPS.map((s) => {
            const st = stepStates[s.key] || "pending";
            const done = st === "completed";
            const running = st === "running";

            return (
              <div key={s.key} className="flex items-center gap-3 transition-colors duration-200">
                <div className={`w-8 h-8 rounded-full flex items-center justify-center transition-all ${done ? "bg-emerald-500 text-white" : running ? "bg-blue-500 text-white shadow-md shadow-blue-500/20" : "bg-slate-100 dark:bg-night-elevated text-slate-400 dark:text-slate-500"}`}>
                  {done ? <CheckCircle size={16} /> : running ? <Loader2 size={16} className="animate-spin" /> : <Clock size={14} />}
                </div>
                <div className={`text-sm ${done ? "text-slate-800 dark:text-slate-100 font-medium" : running ? "text-blue-600 dark:text-blue-400 font-medium" : "text-slate-400 dark:text-slate-500"}`}>
                  {s.label} {done ? "✓" : ""}
                </div>
              </div>
            );
          })}
        </div>

        {partialNotice && (
          <div className="mt-4 flex items-center gap-2 text-sm text-amber-700 dark:text-amber-300 bg-amber-50 dark:bg-amber-900/30 border border-amber-200 dark:border-amber-800 rounded-xl p-3">
            <AlertCircle size={16} className="shrink-0" />
            <span>{partialNotice}</span>
          </div>
        )}

        {error && (
          <div className="mt-4 text-sm text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-900/30 border border-red-200 dark:border-red-800 rounded-xl p-3">
            Something went wrong: {error}
          </div>
        )}
      </div>

      {review && !approvalResult && (
        <div className="mt-6 bg-white dark:bg-night-surface border-2 border-blue-200 dark:border-blue-800 rounded-2xl p-6 shadow-md">
          <div className="flex items-center gap-2">
            <ClipboardCheck size={20} className="text-blue-600 dark:text-blue-400" />
            <h3 className="text-lg font-bold text-[#0f2140] dark:text-white">Review Your Application</h3>
          </div>
          <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">Your application has been prepared using the information you provided.</p>

          <div className="mt-4 bg-slate-50 dark:bg-night-elevated border dark:border-night-border rounded-xl p-4">
            <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Application</div>
            <div className="font-semibold text-[#0f2140] dark:text-white mt-0.5">{review.service || "Income Certificate"}</div>
          </div>

          <div className="mt-4">
            <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Applicant</div>
            <div className="mt-2 grid sm:grid-cols-2 gap-x-6 gap-y-3 text-sm">
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Name</span><div className="font-medium dark:text-slate-100">{review.details?.name || profile?.name}</div></div>
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Date of Birth</span><div className="font-medium dark:text-slate-100">{formatDobForDisplay(review.details?.dateOfBirth || profile?.dob)}</div></div>
              <div className="sm:col-span-2"><span className="text-slate-500 dark:text-slate-400 text-xs">Address</span><div className="font-medium dark:text-slate-100">{[review.details?.address || profile?.address, review.details?.city || profile?.city, review.details?.state || profile?.state, review.details?.pinCode || profile?.pinCode].filter(Boolean).join(", ")}</div></div>
              {(review.details?.mobile || profile?.mobile) && <div><span className="text-slate-500 dark:text-slate-400 text-xs">Mobile Number</span><div className="font-medium dark:text-slate-100">{review.details?.mobile || profile?.mobile}</div></div>}
              {(review.details?.citizenId || profile?.citizenId) && <div><span className="text-slate-500 dark:text-slate-400 text-xs">Citizen ID</span><div className="font-mono font-medium dark:text-slate-100">{review.details?.citizenId || profile?.citizenId}</div></div>}
            </div>
          </div>

          <div className="mt-4">
            <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Documents</div>
            <ul className="mt-2 space-y-1.5 text-sm text-slate-700 dark:text-slate-200">
              <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Identity verified</li>
              <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Required documents available{(review.requiredDocuments?.length || 0) > 0 ? ` (${review.requiredDocuments.length})` : ""}</li>
              <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Eligibility checked{review.eligibility?.eligible ? " — Eligible" : ""}</li>
            </ul>
            {(review.requiredDocuments?.length || 0) > 0 && (
              <ul className="mt-2 ml-7 text-xs text-slate-500 dark:text-slate-400 space-y-0.5">
                {review.requiredDocuments.map((d, i) => <li key={i}>• {d}</li>)}
              </ul>
            )}
          </div>

          <p className="mt-4 text-sm text-slate-600 dark:text-slate-300">Please review the information before submitting your application. Nothing has been submitted yet.</p>

          {approvalError && (
            <div className="mt-3 text-sm text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-900/30 border border-red-200 dark:border-red-800 rounded-xl p-3">
              {approvalError}
            </div>
          )}

          <div className="mt-4 flex flex-col sm:flex-row gap-3">
            <button onClick={handleApprove} disabled={approving} className="inline-flex items-center justify-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-5 py-2.5 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition disabled:opacity-60 disabled:cursor-not-allowed">
              {approving ? <><Loader2 size={15} className="animate-spin" /> Submitting…</> : <>Approve & Apply <ArrowRight size={15} /></>}
            </button>
            <button onClick={() => nav("/citizen/profile")} disabled={approving} className="inline-flex items-center justify-center gap-2 bg-white dark:bg-night-elevated border border-slate-300 dark:border-night-border text-slate-700 dark:text-slate-200 px-5 py-2.5 rounded-xl text-sm font-semibold hover:bg-slate-50 dark:hover:bg-night-surface transition disabled:opacity-60">
              <Pencil size={14} /> Edit Details
            </button>
          </div>
        </div>
      )}

      {approvalResult && (
        <div className="mt-6 bg-white dark:bg-night-surface border-2 border-emerald-200 dark:border-emerald-800 rounded-2xl p-6 shadow-md">
          <div className="flex items-center gap-2">
            <CheckCircle size={20} className="text-emerald-500" />
            <h3 className="text-lg font-bold text-[#0f2140] dark:text-white">Application Submitted</h3>
          </div>
          <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">Approval received. Your application is being submitted — it has been successfully sent to the department.</p>
          <div className="mt-4 bg-emerald-50 dark:bg-emerald-900/20 border border-emerald-200 dark:border-emerald-800 rounded-xl p-4">
            <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Application ID</div>
            <div className="font-mono font-bold text-[#0f2140] dark:text-white mt-0.5">{approvalResult.id}</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">{approvalResult.service} • {approvalResult.statusDetail || approvalResult.status}</div>
          </div>
          <button onClick={() => nav(`/citizen/applications/${encodeURIComponent(approvalResult.id)}`)} className="mt-4 inline-flex items-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-5 py-2.5 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition"><FileText size={15} /> Track Application <ArrowRight size={15} /></button>
        </div>
      )}

      {data && !review && (
        <div className="mt-6 space-y-4">
          <h3 className="text-lg font-bold text-[#0f2140] dark:text-white">Your request has been coordinated</h3>

          {/* Identity verification — citizen-facing, no backend internals */}
          {profile && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
              <div className="flex items-center gap-2 font-semibold text-[#0f2140] dark:text-white">
                <ShieldCheck size={18} className="text-emerald-500" />
                <span>Identity Verification</span>
              </div>
              <ul className="mt-3 space-y-1.5 text-sm text-slate-700 dark:text-slate-200">
                <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Citizen profile found</li>
                <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Citizen ID matched ({profile.citizenId})</li>
                <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Identity verified</li>
              </ul>
              <div className="mt-3 text-xs text-slate-500 dark:text-slate-400 bg-slate-50 dark:bg-night-elevated border dark:border-night-border rounded-xl p-3">
                Using your saved citizen profile — {profile.name} · {profile.city}, {profile.state}. Details were reused across services; nothing was re-entered.
              </div>
            </div>
          )}

          {/* Auto-filled applicant details */}
          {profile && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
              <div className="flex items-center gap-2 font-semibold text-[#0f2140] dark:text-white">
                <UserCheck size={18} className="text-blue-600 dark:text-blue-400" />
                <span>Applicant Details</span>
                <span className="ml-auto text-[11px] font-medium text-blue-700 dark:text-blue-300 bg-blue-50 dark:bg-blue-950/40 border border-blue-200 dark:border-blue-800 px-2 py-0.5 rounded-full">Auto-filled from your citizen profile</span>
              </div>
              <div className="mt-3 grid sm:grid-cols-2 gap-x-6 gap-y-2 text-sm">
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Name</span><div className="font-medium dark:text-slate-100">{profile.name}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Date of Birth</span><div className="font-medium dark:text-slate-100">{formatDobForDisplay(profile.dob)}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Address</span><div className="font-medium dark:text-slate-100">{profile.address}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">City</span><div className="font-medium dark:text-slate-100">{profile.city}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">State</span><div className="font-medium dark:text-slate-100">{profile.state}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">PIN Code</span><div className="font-medium dark:text-slate-100">{profile.pinCode}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Citizen ID</span><div className="font-mono font-medium dark:text-slate-100">{profile.citizenId}</div></div>
              </div>
              {addressSyncNote && <div className="mt-3 text-xs text-emerald-700 dark:text-emerald-300 bg-emerald-50 dark:bg-emerald-900/30 border border-emerald-200 dark:border-emerald-800 rounded-xl p-3">{addressSyncNote}</div>}
            </div>
          )}

          {/* RAG Grounded Knowledge Section */}
          {knowledge && knowledge.answer && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm border-l-4 border-l-blue-600 dark:border-l-blue-500">
              <div className="flex items-center gap-2 font-semibold text-blue-900 dark:text-blue-300">
                <BookOpen size={18} />
                <span>Information & Guidance</span>
              </div>
              <div className="mt-3 text-sm text-slate-700 dark:text-slate-200 whitespace-pre-line leading-relaxed bg-slate-50 dark:bg-night-elevated p-4 rounded-xl border dark:border-night-border">
                {knowledge.answer}
              </div>

              {knowledge.sources && knowledge.sources.length > 0 && (
                <div className="mt-4 pt-3 border-t dark:border-night-border">
                  <div className="text-xs font-semibold text-slate-500 dark:text-slate-400 uppercase tracking-wider mb-2 flex items-center gap-1.5">
                    <ShieldCheck size={14} className="text-emerald-500" />
                    <span>Verified Knowledge Sources</span>
                  </div>
                  <div className="flex flex-wrap gap-2">
                    {knowledge.sources.map((src, idx) => (
                      <div key={idx} className="inline-flex items-center gap-1.5 text-xs bg-blue-50 dark:bg-night-elevated text-blue-700 dark:text-blue-300 border border-blue-200 dark:border-night-border px-3 py-1.5 rounded-lg">
                        <span className="font-medium">{src.title}</span>
                        {src.department && <span className="text-slate-400 dark:text-slate-500">• {src.department}</span>}
                      </div>
                    ))}
                  </div>
                </div>
              )}
            </div>
          )}

          <div className="grid md:grid-cols-2 gap-4">
            {apps.map((a) => (
              <div key={a.id} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
                <div className="font-semibold dark:text-white">{a.service}</div>
                <span className="inline-block mt-1 text-xs bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300 px-2 py-0.5 rounded-full font-medium">{a.status}</span>
                <div className="text-xs text-slate-500 dark:text-slate-400 mt-2">Application ID</div>
                <div className="font-mono text-sm dark:text-slate-100">{a.id}</div>
              </div>
            ))}
            {schemes.length > 0 && (
              <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
                <div className="font-semibold dark:text-white">Government Schemes</div>
                <div className="text-sm text-slate-600 dark:text-slate-300 mt-1">{schemes.length} schemes may be applicable to you</div>
                <ul className="text-sm mt-2 space-y-1 dark:text-slate-200">
                  {schemes.map((s) => <li key={s.id}>• {s.name} — <span className="text-slate-500 dark:text-slate-400">{s.benefit}</span></li>)}
                </ul>
              </div>
            )}
          </div>

          {/* Phase 7: Citizen Document Upload & Verification */}
          <DocumentUploadSection requestId={data?.requestId} />

          {allDocs.length > 0 && (
            <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
              <div className="font-semibold dark:text-white">Required Documents</div>
              <ul className="text-sm mt-2 space-y-1 dark:text-slate-200">
                {allDocs.map((d, i) => <li key={i}>✓ {d}</li>)}
              </ul>
              <p className="text-xs text-slate-500 dark:text-slate-400 mt-2">You may upload these documents above for automated verification.</p>
            </div>
          )}

          <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 shadow-sm">
            <div className="font-semibold dark:text-white">Next Steps</div>
            <ol className="text-sm mt-2 space-y-1 list-decimal ml-5 text-slate-600 dark:text-slate-300">
              <li>Keep your documents ready.</li>
              <li>Track your applications.</li>
              {schemes.length > 0 && <li>Review the schemes available to you.</li>}
            </ol>
            <button onClick={() => nav("/citizen/applications")} className="mt-4 inline-flex items-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-4 py-2 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition"><FileText size={15} /> Track your applications <ArrowRight size={15} /></button>
          </div>
        </div>
      )}
    </div>
  )
}

