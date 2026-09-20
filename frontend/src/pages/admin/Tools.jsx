import { useEffect, useState } from "react"
import { getAdminTools } from "../../services/api"

export default function AdminTools(){
  const [tools,setTools]=useState([]);
  useEffect(()=>{ getAdminTools().then(setTools).catch(()=>{}); },[]);
  return (
    <div className="max-w-7xl mx-auto px-6 py-6">
      <h2 className="text-2xl font-bold dark:text-white">MCP Tool Registry</h2>
      <p className="text-sm text-slate-500 dark:text-slate-400">Central tool layer: Tool → Connector → Mock Government API.</p>
      <div className="grid md:grid-cols-2 lg:grid-cols-3 gap-4 mt-6">
        {tools.map(t=>(
          <div key={t.name} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4">
            <div className="text-xs text-slate-500 dark:text-slate-400">Tool</div>
            <div className="font-mono text-sm font-bold dark:text-white">{t.name}</div>
            <div className="text-xs text-slate-500 dark:text-slate-400 mt-1">Description</div>
            <div className="text-xs dark:text-slate-200">{t.description}</div>
            <div className="text-xs mt-2 dark:text-slate-200">Used by <span className="font-semibold">{toolAgent(t.name)}</span></div>
            <div className="text-xs dark:text-slate-200">Connector <span className="font-mono bg-blue-50 dark:bg-night-elevated border border-blue-200 dark:border-night-border px-1 rounded">{t.connector}</span></div>
            <div className="text-xs mt-1"><span className="text-emerald-600 dark:text-emerald-400">● {t.status}</span></div>
            <div className="text-[11px] font-mono text-slate-500 dark:text-slate-400 mt-2">Recent calls {t.recentCalls} • Total {t.totalCalls} • Avg {t.avgLatencyMs} ms • {t.successRate}% ok</div>
          </div>
        ))}
      </div>
    </div>
  )
}

function toolAgent(name){
  if (name==="verify_identity") return "Identity Agent";
  if (name==="get_required_documents") return "Document Agent";
  if (name==="update_address"||name==="apply_income_certificate") return "Government Service Agent";
  if (name==="get_scheme_eligibility") return "Eligibility Agent";
  return "Status Agent";
}
