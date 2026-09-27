import { useEffect, useState } from "react"
import { useParams, useNavigate, Link } from "react-router-dom"
import { getApplications, getApplicationDetail, checkApplicationStatus } from "../services/api"
import { ArrowLeft, CheckCircle, Circle, UserCheck, FileText, ArrowRight, ShieldCheck, ClipboardCheck } from "lucide-react"
import { getCitizenProfile, formatDobForDisplay } from "../utils/citizenProfile"

function formatDate(iso) {
  if (!iso) return "—";
  try {
    const d = new Date(iso);
    return d.toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric" });
  } catch { return "—"; }
}

function formatDateTime(iso) {
  if (!iso) return "";
  try {
    const d = new Date(iso);
    return `${d.toLocaleDateString("en-IN", { day: "numeric", month: "short", year: "numeric" })} • ${d.toLocaleTimeString("en-IN", { hour: "numeric", minute: "2-digit" })}`;
  } catch { return ""; }
}

// Progress derived from the detailed timeline; legacy fallback estimates
// from the status string so older seeded applications still show a bar.
function progressOf(app) {
  if (Array.isArray(app?.timeline) && app.timeline.length > 0 && app.timeline[0]?.key) {
    const done = app.timeline.filter((s) => s.status === "COMPLETED").length;
    return Math.round((done / app.timeline.length) * 100);
  }
  if (typeof app?.progress === "number") return app.progress;
  const s = (app?.statusDetail || app?.status || "").toLowerCase();
  if (s.includes("issu") || s.includes("approv") || s.includes("complet") || s.includes("eligib")) return 100;
  if (s.includes("review") || s.includes("process") || s.includes("verific")) return 55;
  return 25;
}

function displayStatusOf(app, liveStatus) {
  return app?.statusDetail || liveStatus?.result?.displayStatus || liveStatus?.displayStatus || app?.status || "Submitted";
}

function currentStageLabel(app) {
  if (Array.isArray(app?.timeline)) {
    const cur = app.timeline.find((s) => s.status === "CURRENT");
    if (cur) return cur.label;
    if (app.timeline.every((s) => s.status === "COMPLETED")) return "Completed";
  }
  return displayStatusOf(app, null);
}

const badge = (s) => {
  const v = (s || "").toLowerCase();
  if (v.includes("fail") || v.includes("reject")) return "bg-red-100 dark:bg-red-900/40 text-red-700 dark:text-red-300";
  if (v.includes("review") || v.includes("process") || v.includes("verific") || s === "SUBMITTED") return "bg-amber-100 dark:bg-amber-900/40 text-amber-700 dark:text-amber-300";
  if (v.includes("approv") || v.includes("eligib") || v.includes("complet") || v.includes("issu")) return "bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300";
  return "bg-blue-100 dark:bg-blue-900/40 text-blue-700 dark:text-blue-300";
};

function ProgressBar({ value }) {
  return (
    <div>
      <div className="h-2.5 bg-slate-100 dark:bg-night-elevated rounded-full overflow-hidden">
        <div className="h-full bg-blue-600 dark:bg-blue-500 rounded-full transition-all" style={{ width: `${value}%` }} />
      </div>
      <div className="text-right text-xs font-semibold text-slate-600 dark:text-slate-300 mt-1">{value}%</div>
    </div>
  );
}

function DetailedTimeline({ stages }) {
  return (
    <div className="mt-2">
      {stages.map((st, i) => {
        const done = st.status === "COMPLETED";
        const current = st.status === "CURRENT";
        const failed = st.status === "FAILED";
        return (
          <div key={st.key || i} className="flex gap-3">
            <div className="flex flex-col items-center">
              <div className={`w-7 h-7 rounded-full flex items-center justify-center shrink-0 ${done ? "bg-emerald-500 text-white" : current ? "bg-blue-600 text-white" : failed ? "bg-red-500 text-white" : "bg-slate-200 dark:bg-night-elevated text-slate-400 dark:text-slate-500"}`}>
                {done ? <CheckCircle size={15} /> : current ? <span className="w-2.5 h-2.5 rounded-full bg-white animate-pulse" /> : <Circle size={15} />}
              </div>
              {i < stages.length - 1 && <div className={`w-0.5 h-8 ${done ? "bg-emerald-300" : "bg-slate-200 dark:bg-night-border"}`} />}
            </div>
            <div className="pb-6 -mt-0.5">
              <div className={`text-sm font-medium ${done || current ? "text-slate-800 dark:text-slate-100" : "text-slate-400 dark:text-slate-500"}`}>{st.label}</div>
              {st.description && <div className="text-xs text-slate-500 dark:text-slate-400 mt-0.5 leading-relaxed">{st.description}</div>}
              {st.timestamp && <div className="text-xs text-slate-400 dark:text-slate-500 mt-1">{formatDateTime(st.timestamp)}</div>}
              {!st.timestamp && !done && (
                <div className="text-xs text-slate-400 dark:text-slate-500 mt-1">{current ? "In progress" : "Expected next step"}</div>
              )}
              {st.reference && <div className="text-xs text-slate-400 dark:text-slate-500 mt-0.5 font-mono">{st.reference}</div>}
            </div>
          </div>
        );
      })}
    </div>
  );
}

export default function Applications(){
  const [apps,setApps]=useState([]);
  const { id } = useParams();
  const nav = useNavigate();
  const [liveStatus, setLiveStatus] = useState(null);
  const [detail, setDetail] = useState(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [profile] = useState(() => { try { return getCitizenProfile(); } catch { return null; } });

  useEffect(()=>{ getApplications().then(setApps).catch(()=>setApps([])); },[]);

  const selected = id ? apps.find(a=>a.id===id) : null;

  useEffect(()=>{
    if (!id) { setDetail(null); setLiveStatus(null); return; }
    setDetailLoading(true);
    // Prefer the detailed record (timeline/progress/applicant); fall back to
    // the legacy live-status lookup for older applications.
    getApplicationDetail(id)
      .then((d) => { setDetail(d); setDetailLoading(false); })
      .catch(() => {
        if (selected) checkApplicationStatus(selected.id).then(setLiveStatus).catch(()=>setLiveStatus(null));
        setDetailLoading(false);
      });
  },[id]);

  if (id) {
    const app = detail || selected;
    if (!app) return <div className="max-w-3xl mx-auto px-6 py-8"><button onClick={()=>nav("/citizen/applications")} className="text-sm text-blue-600 dark:text-blue-400 inline-flex items-center gap-1"><ArrowLeft size={14}/> Back to My Applications</button><p className="text-sm text-slate-500 dark:text-slate-400 mt-4">{detailLoading ? "Loading application…" : "Application not found."}</p></div>;
    const hasDetailedTimeline = Array.isArray(app.timeline) && app.timeline.length > 0 && app.timeline[0]?.key;
    const status = displayStatusOf(app, liveStatus);
    const progress = app.progress ?? progressOf(app);
    const applicant = app.applicant || null;
    const submittedOn = app.submittedAt || app.createdAt;
    const department = app.dept || app.department || "Revenue Department";

    return (
      <div className="max-w-3xl mx-auto px-6 py-8 space-y-4">
        <button onClick={()=>nav("/citizen/applications")} className="text-sm text-blue-600 dark:text-blue-400 inline-flex items-center gap-1"><ArrowLeft size={14}/> Back to My Applications</button>

        {/* Header */}
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-sm">
          <div className="font-bold text-xl dark:text-white">{app.service}</div>
          <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Application ID:</div>
          <div className="font-mono text-sm font-semibold dark:text-slate-100">{app.id}</div>
          <div className="mt-3 text-sm dark:text-slate-200">Status <span className={`ml-1 px-2.5 py-0.5 rounded-full text-xs font-semibold ${badge(status)}`}>● {status}</span></div>
          <div className="mt-4 grid sm:grid-cols-2 gap-x-6 gap-y-3 text-sm">
            <div><span className="text-slate-500 dark:text-slate-400 text-xs">Submitted</span><div className="font-medium dark:text-slate-100">{formatDate(submittedOn)}</div></div>
            <div><span className="text-slate-500 dark:text-slate-400 text-xs">Applicant</span><div className="font-medium dark:text-slate-100">{applicant?.name || profile?.name || "—"}</div></div>
            <div><span className="text-slate-500 dark:text-slate-400 text-xs">Service</span><div className="font-medium dark:text-slate-100">{app.service}</div></div>
            <div><span className="text-slate-500 dark:text-slate-400 text-xs">Department</span><div className="font-medium dark:text-slate-100">{department}</div></div>
          </div>
        </div>

        {/* Progress */}
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-sm">
          <div className="font-semibold dark:text-white">Application Progress</div>
          <div className="mt-3"><ProgressBar value={progress} /></div>
          <div className="text-sm text-slate-600 dark:text-slate-300 mt-2">Current Stage: <span className="font-medium">{currentStageLabel(app)}</span></div>
        </div>

        {/* Timeline */}
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-sm">
          <div className="font-semibold dark:text-white">Application Timeline</div>
          {hasDetailedTimeline ? <div className="mt-4"><DetailedTimeline stages={app.timeline} /></div> : (
            <div className="mt-2 text-sm text-slate-500 dark:text-slate-400">Tracking updates will appear here as your application moves through department review.</div>
          )}
        </div>

        {/* Summary */}
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-sm">
          <div className="font-semibold dark:text-white">Application Summary</div>
          {(applicant || profile) && (
            <div className="mt-4">
              <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Applicant Details</div>
              <div className="mt-2 grid sm:grid-cols-2 gap-x-6 gap-y-2 text-sm">
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Name</span><div className="font-medium dark:text-slate-100">{applicant?.name || profile?.name}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Date of Birth</span><div className="font-medium dark:text-slate-100">{formatDobForDisplay(applicant?.dateOfBirth) || formatDobForDisplay(profile?.dob)}</div></div>
                <div className="sm:col-span-2"><span className="text-slate-500 dark:text-slate-400 text-xs">Address</span><div className="font-medium dark:text-slate-100">{[applicant?.address || profile?.address, applicant?.city || profile?.city, applicant?.state || profile?.state].filter(Boolean).join(", ") || "—"}</div></div>
                <div><span className="text-slate-500 dark:text-slate-400 text-xs">Mobile Number</span><div className="font-medium dark:text-slate-100">{applicant?.mobile || profile?.mobile || "—"}</div></div>
              </div>
            </div>
          )}
          <div className="mt-4">
            <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Application Details</div>
            <div className="mt-2 grid sm:grid-cols-2 gap-x-6 gap-y-2 text-sm">
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Service</span><div className="font-medium dark:text-slate-100">{app.service}</div></div>
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Department</span><div className="font-medium dark:text-slate-100">{department}</div></div>
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Application Date</span><div className="font-medium dark:text-slate-100">{formatDate(submittedOn)}</div></div>
              <div><span className="text-slate-500 dark:text-slate-400 text-xs">Application ID</span><div className="font-mono font-medium dark:text-slate-100">{app.id}</div></div>
            </div>
          </div>
          {(app.documents?.length > 0 || app.eligibility) && (
            <div className="mt-4 grid sm:grid-cols-2 gap-4">
              {app.documents?.length > 0 && (
                <div>
                  <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Documents</div>
                  <ul className="mt-2 space-y-1.5 text-sm dark:text-slate-200">
                    {app.documents.map((d, i) => (
                      <li key={i} className="flex items-start gap-2">
                        <CheckCircle size={15} className="text-emerald-500 mt-0.5 shrink-0" />
                        <span>{d.name}<span className="block text-xs text-slate-500 dark:text-slate-400">{d.status}</span></span>
                      </li>
                    ))}
                  </ul>
                </div>
              )}
              {app.eligibility && (
                <div>
                  <div className="text-xs uppercase tracking-wider text-slate-500 dark:text-slate-400 font-semibold">Eligibility</div>
                  <ul className="mt-2 space-y-1.5 text-sm dark:text-slate-200">
                    <li className="flex items-center gap-2"><CheckCircle size={15} className="text-emerald-500" /> Eligibility checked</li>
                    <li className="text-slate-600 dark:text-slate-300">{app.eligibility.eligible ? "Eligible" : "Checked"}</li>
                  </ul>
                </div>
              )}
            </div>
          )}
        </div>

        {/* Next action */}
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 shadow-sm">
          {app.status === "READY_FOR_REVIEW" ? (
            <div>
              <div className="flex items-center gap-2 font-semibold dark:text-white"><ClipboardCheck size={17} className="text-blue-600 dark:text-blue-400" /> Action Required</div>
              <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">Please review your application details.</p>
              <button onClick={() => nav("/citizen/workspace")} className="mt-3 inline-flex items-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-4 py-2 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition">Review & Approve <ArrowRight size={15} /></button>
            </div>
          ) : (
            <div>
              <div className="flex items-center gap-2 font-semibold dark:text-white"><ShieldCheck size={17} className="text-emerald-500" /> No action required</div>
              <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">We are processing your application. You can return here to track its progress.</p>
            </div>
          )}
        </div>

        <p className="text-[11px] text-slate-400 dark:text-slate-500 text-center">Demo application tracking • Prototype — simulated government service</p>
      </div>
    );
  }

  return (
    <div className="max-w-4xl mx-auto px-6 py-8">
      <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">My Applications</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Everything you applied for, in one place.</p>
      <div className="grid md:grid-cols-2 gap-4 mt-6">
        {apps.map(a=>{
          const progress = a.progress ?? progressOf(a);
          return (
            <div key={a.id} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 hover:shadow-md transition flex flex-col">
              <div className="font-semibold dark:text-white">{a.service}</div>
              <div className="font-mono text-xs text-slate-500 dark:text-slate-400 mt-0.5">{a.id}</div>
              <div className="mt-2"><span className={`inline-block text-xs px-2 py-0.5 rounded-full font-medium ${badge(a.statusDetail || a.status)}`}>● {a.statusDetail || a.status}</span></div>
              <div className="text-xs text-slate-500 dark:text-slate-400 mt-2">Submitted {formatDate(a.submittedAt || a.createdAt)}{a.updated && !a.createdAt ? ` • ${a.updated}` : ""}</div>
              <div className="mt-3">
                <div className="text-xs text-slate-500 dark:text-slate-400 mb-1">Progress</div>
                <ProgressBar value={progress} />
              </div>
              <Link to={`/citizen/applications/${encodeURIComponent(a.id)}`} className="mt-4 inline-flex items-center justify-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-4 py-2 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition"><FileText size={14} /> View Details</Link>
            </div>
          );
        })}
      </div>
      {apps.length===0 && <p className="text-sm text-slate-500 dark:text-slate-400 mt-6">No applications yet. Start from Home.</p>}
      <p className="text-[11px] text-slate-400 dark:text-slate-500 mt-6">Demo application tracking • Prototype — simulated government service</p>
    </div>
  )
}
