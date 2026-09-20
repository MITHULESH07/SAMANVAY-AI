import { useEffect, useState } from "react"
import { useParams, useNavigate, Link } from "react-router-dom"
import { getApplications, checkApplicationStatus } from "../services/api"
import { ArrowLeft, CheckCircle, Circle } from "lucide-react"

const FRIENDLY_STAGES = ["Application submitted", "Documents being reviewed", "Department processing", "Decision"];

function stageIndex(status) {
  const s = (status || "").toLowerCase();
  if (s.includes("approv") || s.includes("eligible") || s.includes("complet")) return 4;
  if (s.includes("review") || s.includes("process")) return 2;
  return 1;
}

export default function Applications(){
  const [apps,setApps]=useState([]);
  const { id } = useParams();
  const nav = useNavigate();
  const [liveStatus, setLiveStatus] = useState(null);

  useEffect(()=>{ getApplications().then(setApps).catch(()=>setApps([])); },[]);

  const selected = id ? apps.find(a=>a.id===id) : null;

  useEffect(()=>{
    if (selected) {
      checkApplicationStatus(selected.id).then(setLiveStatus).catch(()=>setLiveStatus(null));
    } else setLiveStatus(null);
  },[selected?.id]);

  const badge=(s)=>{
    const v=(s||"").toLowerCase();
    if (v.includes("review")||v.includes("process")) return "bg-amber-100 dark:bg-amber-900/40 text-amber-700 dark:text-amber-300";
    if (v.includes("approv")||v.includes("eligib")||v.includes("complet")) return "bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300";
    return "bg-blue-100 dark:bg-blue-900/40 text-blue-700 dark:text-blue-300";
  };

  if (id) {
    if (!selected) return <div className="max-w-3xl mx-auto px-6 py-8"><button onClick={()=>nav("/applications")} className="text-sm text-blue-600 dark:text-blue-400 inline-flex items-center gap-1"><ArrowLeft size={14}/> Back to My Applications</button><p className="text-sm text-slate-500 dark:text-slate-400 mt-4">Loading application…</p></div>;
    const displayStatus = liveStatus?.result?.displayStatus || liveStatus?.displayStatus || selected.status;
    const done = stageIndex(displayStatus);
    return (
      <div className="max-w-3xl mx-auto px-6 py-8">
        <button onClick={()=>nav("/applications")} className="text-sm text-blue-600 dark:text-blue-400 inline-flex items-center gap-1"><ArrowLeft size={14}/> Back to My Applications</button>
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-6 mt-4">
          <div className="font-bold text-lg dark:text-white">{selected.service}</div>
          <div className="font-mono text-sm text-slate-500 dark:text-slate-400">{selected.id}</div>
          <div className="mt-2 text-sm">Status <span className={`ml-1 px-2 py-0.5 rounded-full text-xs ${badge(displayStatus)}`}>● {displayStatus}</span></div>
          <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Last updated {selected.updated}</div>
          <div className="mt-6 space-y-0">
            {FRIENDLY_STAGES.map((st,i)=>(
              <div key={st} className="flex gap-3">
                <div className="flex flex-col items-center">
                  <div className={`w-7 h-7 rounded-full flex items-center justify-center ${i < done ? "bg-emerald-500 text-white" : "bg-slate-200 dark:bg-night-elevated text-slate-400"}`}>
                    {i < done ? <CheckCircle size={15}/> : <Circle size={15}/>}
                  </div>
                  {i < FRIENDLY_STAGES.length-1 && <div className={`w-0.5 h-8 ${i < done-0 ? "bg-emerald-300" : "bg-slate-200 dark:bg-night-border"}`}></div>}
                </div>
                <div className={`text-sm pt-1 ${i < done ? "text-slate-800 dark:text-slate-100 font-medium" : "text-slate-400"}`}>{st}</div>
              </div>
            ))}
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="max-w-4xl mx-auto px-6 py-8">
      <h2 className="text-2xl font-bold text-[#0f2140] dark:text-white">My Applications</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Everything you applied for, in one place.</p>
      <div className="grid md:grid-cols-2 gap-4 mt-6">
        {apps.map(a=>(
          <Link key={a.id} to={`/applications/${encodeURIComponent(a.id)}`} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-5 hover:shadow-md transition">
            <div className="font-semibold dark:text-white">{a.service}</div>
            <div className="font-mono text-xs text-slate-500 dark:text-slate-400 mt-0.5">{a.id}</div>
            <div className="mt-2 text-sm text-slate-600 dark:text-slate-300">Status</div>
            <span className={`inline-block text-xs px-2 py-0.5 rounded-full ${badge(a.status)}`}>● {a.status}</span>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-2">Last updated {a.updated}</div>
          </Link>
        ))}
      </div>
      {apps.length===0 && <p className="text-sm text-slate-500 dark:text-slate-400 mt-6">No applications yet. Start from Home.</p>}
    </div>
  )
}
