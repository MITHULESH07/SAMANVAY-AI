import { useEffect, useState } from "react"
import { getServices } from "../../services/api"

export default function AdminServices(){
  const [services,setServices]=useState([]);
  useEffect(()=>{ getServices().then(setServices).catch(()=>{}); },[]);
  return (
    <div className="max-w-6xl mx-auto px-6 py-6">
      <h2 className="text-2xl font-bold dark:text-white">Service Registry</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Every entry below is <b>SIMULATED</b> — no live Government of India integration.</p>
      <div className="grid md:grid-cols-2 gap-4 mt-6">
        {services.map(s=>(
          <div key={s.name} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-5 text-center">
            <div className="font-semibold text-sm dark:text-white">{s.dept}</div>
            <div className="text-slate-400 text-xs">↓</div>
            <div className="inline-block font-mono text-xs bg-blue-50 dark:bg-night-elevated border border-blue-200 dark:border-night-border rounded px-2 py-1 dark:text-slate-100">{s.connector}</div>
            <div className="text-slate-400 text-xs">↓</div>
            <div className="font-mono text-xs dark:text-slate-200">{s.tools.join(" • ")}</div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-1 font-mono">{s.api}</div>
            <div className="mt-2"><span className="text-[11px] font-semibold bg-amber-100 dark:bg-amber-900/40 text-amber-800 dark:text-amber-300 border border-amber-300 dark:border-amber-700 px-2 py-0.5 rounded-full">SIMULATED</span></div>
          </div>
        ))}
      </div>
    </div>
  )
}
