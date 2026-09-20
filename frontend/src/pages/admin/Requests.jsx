import { useEffect, useState } from "react"
import { Link } from "react-router-dom"
import { getAdminRequests } from "../../services/api"

export default function AdminRequests(){
  const [reqs,setReqs]=useState([]);
  const lastCitizen = (()=>{ try { return localStorage.getItem("samanvay_last_request"); } catch { return null; } })();
  useEffect(()=>{ getAdminRequests().then(setReqs).catch(()=>{}); },[]);
  return (
    <div className="max-w-6xl mx-auto px-6 py-6">
      <h2 className="text-2xl font-bold dark:text-white">Request Monitor</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Every citizen submission appears here — same backend, no separate data.</p>
      <div className="space-y-3 mt-6">
        {reqs.map(r=>(
          <Link key={r.requestId} to={`/admin/requests/${encodeURIComponent(r.requestId)}`} className="block bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4 hover:shadow-md">
            <div className="flex justify-between items-center gap-2 flex-wrap">
              <span className="font-mono text-sm font-semibold dark:text-white">{r.requestId}</span>
              <span className={`text-xs px-2 py-0.5 rounded-full ${r.status==="COMPLETED"?"bg-emerald-100 dark:bg-emerald-900/40 text-emerald-700 dark:text-emerald-300":"bg-amber-100 dark:bg-amber-900/40 text-amber-700 dark:text-amber-300"}`}>{r.status}</span>
            </div>
            <p className="text-sm text-slate-600 dark:text-slate-300 mt-1">Citizen request: “{(r.query||"").slice(0,120)}{(r.query||"").length>120?"…":""}”</p>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1 font-mono">{r.intent} • {r.city||""} • {(r.durationMs/1000).toFixed(1)}s • {r.toolCalls} tools • {r.tasks} tasks {r.requestId===lastCitizen?"• ← your citizen submission":""}</div>
          </Link>
        ))}
        {reqs.length===0 && <p className="text-sm text-slate-500 dark:text-slate-400">No requests yet. Go to Citizen view → Home → Continue.</p>}
      </div>
    </div>
  )
}
