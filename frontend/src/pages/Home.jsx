import { useState } from "react"
import { useNavigate } from "react-router-dom"
import { Search, FileCheck, MapPin, BadgeCheck, ClipboardList } from "lucide-react"
export default function Home(){
  const [query,setQuery]=useState("I moved to Chennai and want to update my address, apply for an income certificate and check what schemes I am eligible for.");
  const nav=useNavigate();
  const run=()=>{
    localStorage.setItem("samanvay_query", query);
    nav("/workspace");
  };
  const examples=[
    "I want to apply for an income certificate",
    "I moved to Chennai and want to update my address",
    "Which government schemes am I eligible for?",
    "What documents do I need?",
  ];
  return (
    <div className="max-w-6xl mx-auto px-6 py-10">
      <div className="text-center mb-8">
        <h1 className="text-4xl font-extrabold text-[#0f2140] dark:text-white">Samanvay AI</h1>
        <p className="text-xl text-slate-600 dark:text-slate-300 mt-2">One place to access and coordinate government services.</p>
        <p className="text-sm text-slate-500 dark:text-slate-400 mt-1 max-w-2xl mx-auto">Tell us what you need in your own words — we will handle the different departments and paperwork for you.</p>
      </div>

      <div className="bg-white dark:bg-night-surface rounded-2xl border dark:border-night-border shadow-sm p-6 max-w-3xl mx-auto">
        <label className="font-semibold text-[#0f2140] dark:text-white">What government service do you need help with?</label>
        <div className="mt-3 flex gap-3">
          <textarea value={query} onChange={e=>setQuery(e.target.value)} rows={3} className="flex-1 border dark:border-night-border dark:bg-night-elevated dark:text-white rounded-xl p-3 text-sm focus:ring-2 focus:ring-blue-500 outline-none" placeholder="Describe your request in simple words..." />
        </div>
        <div className="flex flex-wrap gap-2 mt-3">
          {examples.map(e=> <button key={e} onClick={()=>setQuery(e)} className="text-xs bg-slate-100 dark:bg-night-elevated hover:bg-slate-200 dark:hover:bg-night-border px-3 py-1.5 rounded-full text-slate-700 dark:text-slate-200">{e}</button>)}
        </div>
        <button onClick={run} className="mt-4 w-full bg-[#0f2140] dark:bg-night-primary text-white py-3 rounded-xl font-semibold flex items-center justify-center gap-2 hover:bg-[#1a3a5c]"><Search size={16}/> Continue</button>
        <p className="text-[11px] text-center text-slate-500 dark:text-slate-400 mt-2">Demo — services shown here are simulated and do not submit real applications.</p>
      </div>

      <div className="grid md:grid-cols-4 gap-4 mt-8">
        {[
          {title:"Certificates", icon:FileCheck, desc:"Income and other certificates"},
          {title:"Address & Identity", icon:MapPin, desc:"Update your address and details"},
          {title:"Government Schemes", icon:BadgeCheck, desc:"Find schemes for you"},
          {title:"Applications", icon:ClipboardList, desc:"Track everything in one place"},
        ].map(c=>(
          <div key={c.title} className="bg-white dark:bg-night-surface border dark:border-night-border rounded-xl p-4 text-center hover:shadow-md transition">
            <c.icon className="mx-auto text-[#0f2140] dark:text-blue-400" size={22}/>
            <div className="font-semibold text-sm mt-2 dark:text-white">{c.title}</div>
            <div className="text-xs text-slate-500 dark:text-slate-400">{c.desc}</div>
          </div>
        ))}
      </div>
    </div>
  )
}
