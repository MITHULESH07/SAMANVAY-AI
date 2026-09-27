import { Link } from "react-router-dom"
import { MessagesSquare, ShieldCheck, ArrowRight } from "lucide-react"

export default function Landing(){
  return (
    <div className="max-w-6xl mx-auto px-6 py-14">
      <div className="text-center max-w-3xl mx-auto">
        <div className="inline-flex items-center gap-2 text-[11px] font-semibold tracking-[0.2em] text-blue-700 dark:text-blue-300 bg-blue-50 dark:bg-blue-950/40 border border-blue-200 dark:border-blue-800 px-3 py-1 rounded-full">SAMANVAY AI • DEMO ENVIRONMENT</div>
        <h1 className="mt-5 text-5xl font-extrabold tracking-tight text-[#0f2140] dark:text-white">Samanvay AI</h1>
        <p className="mt-3 text-xl text-slate-600 dark:text-slate-300">One intelligent interface for government services.</p>
        <p className="mt-2 text-sm text-slate-500 dark:text-slate-400 max-w-2xl mx-auto">Access and coordinate multiple government services through a single conversational interface.</p>
      </div>

      <div className="grid md:grid-cols-2 gap-5 mt-10 max-w-4xl mx-auto">
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-7 shadow-sm hover:shadow-md transition flex flex-col">
          <div className="w-11 h-11 rounded-xl bg-blue-600 text-white flex items-center justify-center"><MessagesSquare size={20}/></div>
          <h2 className="mt-4 text-xl font-bold text-[#0f2140] dark:text-white">Citizen Portal</h2>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300 flex-1">Access government services through a simple conversational experience.</p>
          <Link to="/citizen" className="mt-6 inline-flex items-center justify-center gap-2 bg-[#0f2140] dark:bg-night-primary text-white px-5 py-3 rounded-xl text-sm font-semibold hover:bg-[#1a3a5c] transition">Enter Citizen Portal <ArrowRight size={15}/></Link>
        </div>
        <div className="bg-white dark:bg-night-surface border dark:border-night-border rounded-2xl p-7 shadow-sm hover:shadow-md transition flex flex-col">
          <div className="w-11 h-11 rounded-xl bg-violet-600 text-white flex items-center justify-center"><ShieldCheck size={20}/></div>
          <h2 className="mt-4 text-xl font-bold text-[#0f2140] dark:text-white">Admin Console</h2>
          <p className="mt-2 text-sm text-slate-600 dark:text-slate-300 flex-1">Monitor requests, agents, tools and service execution.</p>
          <Link to="/admin" className="mt-6 inline-flex items-center justify-center gap-2 bg-white dark:bg-night-elevated text-[#0f2140] dark:text-white border-2 border-[#0f2140] dark:border-night-border px-5 py-[10px] rounded-xl text-sm font-semibold hover:bg-slate-50 dark:hover:bg-night-border transition">Open Admin Console <ArrowRight size={15}/></Link>
        </div>
      </div>

      <p className="text-center text-xs text-slate-400 dark:text-slate-500 mt-10">Demo environment · Simulated government services · Synthetic data</p>
    </div>
  )
}
