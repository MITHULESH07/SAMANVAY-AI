import { useEffect, useState } from "react"
import { getAdminHealth, getAdminDashboard } from "../../services/api"

export default function AdminHealth(){
  const [health,setHealth]=useState(null);
  const [dash,setDash]=useState(null);
  useEffect(()=>{
    getAdminHealth().then(setHealth).catch(()=>{});
    getAdminDashboard().then(setDash).catch(()=>{});
  },[]);
  const max = health ? Math.max(...health.components.map(c=>c.latencyMs)) : 1;
  return (
    <div className="max-w-6xl mx-auto px-6 py-6">
      <h2 className="text-2xl font-bold dark:text-white">System Health</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Demo environment — synthetic values, CSS-only visualization.</p>
      <div className="grid lg:grid-cols-2 gap-4 mt-6">
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4">
          <div className="font-semibold text-sm dark:text-white">Components</div>
          <div className="mt-3 space-y-2 text-sm">
            {(health?.components||[]).map(c=>(
              <div key={c.name} className="flex items-center justify-between gap-2">
                <span className="dark:text-slate-200">{c.name}</span>
                <span className="text-xs"><span className="text-emerald-600 dark:text-emerald-400">● {c.status}</span> <span className="font-mono text-slate-500 dark:text-slate-400">{c.latencyMs}ms</span></span>
              </div>
            ))}
          </div>
        </div>
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4">
          <div className="font-semibold text-sm dark:text-white">Latency (ms, CSS bars)</div>
          <div className="mt-3 space-y-2">
            {(health?.components||[]).map(c=>(
              <div key={c.name} className="flex items-center gap-2 text-[11px]">
                <span className="w-44 truncate text-slate-500 dark:text-slate-400">{c.name}</span>
                <div className="flex-1 h-2 bg-slate-100 dark:bg-night-elevated rounded"><div className="h-2 bg-blue-500 rounded" style={{width:`${Math.round((c.latencyMs/max)*100)}%`}}></div></div>
                <span className="font-mono w-14 text-right dark:text-slate-200">{c.latencyMs}</span>
              </div>
            ))}
          </div>
          {dash && <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400 mt-4">active={dash.activeRequests} completedToday={dash.completedToday} live={dash.liveRequests} • {dash.environment}</div>}
        </div>
      </div>
    </div>
  )
}
