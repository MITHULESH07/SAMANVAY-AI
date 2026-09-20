import { useEffect, useState } from "react"
import { getAdminAgents } from "../../services/api"

export default function AdminAgents(){
  const [agents,setAgents]=useState([]);
  const [sel,setSel]=useState(null);
  useEffect(()=>{ getAdminAgents().then(a=>{ setAgents(a); setSel(a[0]||null); }).catch(()=>{}); },[]);
  return (
    <div className="max-w-7xl mx-auto px-6 py-6">
      <h2 className="text-2xl font-bold dark:text-white">Agents</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Thin specialists — all service logic lives in MCP tools + connectors.</p>
      <div className="grid md:grid-cols-5 gap-4 mt-6">
        {agents.map(a=>(
          <button key={a.key} onClick={()=>setSel(a)} className={`text-left bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4 hover:shadow-md ${sel?.key===a.key?"ring-2 ring-blue-500":""}`}>
            <div className="font-semibold text-sm dark:text-white">{a.name}</div>
            <div className="text-xs mt-1"><span className="text-emerald-600 dark:text-emerald-400">● {a.status}</span></div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Tools: {a.tools.length}</div>
            <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400 mt-1">{a.tools.join(", ")}</div>
          </button>
        ))}
      </div>
      {sel && (
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-5 mt-4">
          <div className="font-bold dark:text-white">{sel.name}</div>
          <div className="text-sm text-slate-600 dark:text-slate-300 mt-1">Responsibilities: {sel.responsibilities}</div>
          <div className="grid sm:grid-cols-4 gap-3 mt-4 text-sm">
            <div className="border dark:border-night-border rounded-lg p-3"><div className="text-xs text-slate-500 dark:text-slate-400">Tools used</div><div className="font-mono text-xs mt-1 dark:text-white">{sel.tools.join(", ")}</div></div>
            <div className="border dark:border-night-border rounded-lg p-3"><div className="text-xs text-slate-500 dark:text-slate-400">Recent executions</div><div className="text-xl font-bold dark:text-white">{sel.recentExecutions}</div></div>
            <div className="border dark:border-night-border rounded-lg p-3"><div className="text-xs text-slate-500 dark:text-slate-400">Success rate</div><div className="text-xl font-bold text-emerald-600 dark:text-emerald-400">{sel.successRate}%</div></div>
            <div className="border dark:border-night-border rounded-lg p-3"><div className="text-xs text-slate-500 dark:text-slate-400">Avg execution time</div><div className="text-xl font-bold dark:text-white">{sel.avgDurationMs} ms</div></div>
          </div>
          <div className="text-[11px] text-slate-400 mt-2">Total executions (incl. synthetic baseline): {sel.totalExecutions}</div>
        </div>
      )}
    </div>
  )
}
