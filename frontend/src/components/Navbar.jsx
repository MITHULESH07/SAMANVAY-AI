import { Link, useLocation, useNavigate } from "react-router-dom"
import { LayoutDashboard, Workflow, FileText, Sun, Moon, User, ShieldCheck, Activity, Bot, Wrench, Layers, HeartPulse, Network } from "lucide-react"
import { useApp } from "../context/AppContext"

export default function Navbar(){
  const loc = useLocation();
  const nav = useNavigate();
  const { setRole, theme, toggleTheme, isAdmin } = useApp();

  const citizenLinks = [
    { to: "/", label: "Home", icon: LayoutDashboard },
    { to: "/workspace", label: "My Request", icon: Workflow },
    { to: "/applications", label: "My Applications", icon: FileText },
  ];
  const adminLinks = [
    { to: "/admin", label: "Dashboard", icon: Activity },
    { to: "/admin/requests", label: "Requests", icon: Workflow },
    { to: "/admin/agents", label: "Agents", icon: Bot },
    { to: "/admin/tools", label: "MCP Tools", icon: Wrench },
    { to: "/admin/services", label: "Services", icon: Layers },
    { to: "/admin/health", label: "Health", icon: HeartPulse },
    { to: "/admin/architecture", label: "Architecture", icon: Network },
  ];
  const links = isAdmin ? adminLinks : citizenLinks;

  const switchRole = (r) => {
    setRole(r);
    nav(r === "admin" ? "/admin" : "/");
  };

  return (
    <nav className="sticky top-0 z-50 bg-white dark:bg-night-surface border-b dark:border-night-border">
      <div className="flex items-center justify-between px-4 md:px-6 py-3 gap-3 flex-wrap">
        <Link to={isAdmin ? "/admin" : "/"} className="flex items-center gap-3">
          <div className="w-9 h-9 bg-[#0f2140] dark:bg-night-primary rounded-lg flex items-center justify-center text-white font-bold text-sm">S</div>
          <div>
            <div className="font-bold leading-none text-[#0f2140] dark:text-slate-100">Samanvay AI</div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 tracking-widest">{isAdmin ? "ADMIN CONSOLE • DEMO" : "GOVERNMENT SERVICES • DEMO"}</div>
          </div>
        </Link>

        <div className="hidden lg:flex gap-1 flex-wrap">
          {links.map(l => {
            const active = loc.pathname === l.to;
            return <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-sm ${active ? "bg-[#0f2140] dark:bg-night-primary text-white" : "text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-night-elevated"}`}><l.icon size={14} />{l.label}</Link>
          })}
        </div>

        <div className="flex items-center gap-2">
          <span className={`text-[11px] font-semibold px-2.5 py-1 rounded-full border ${isAdmin ? "bg-violet-100 dark:bg-violet-900/40 text-violet-800 dark:text-violet-200 border-violet-300 dark:border-violet-700" : "bg-emerald-100 dark:bg-emerald-900/40 text-emerald-800 dark:text-emerald-200 border-emerald-300 dark:border-emerald-700"}`}>
            {isAdmin ? "ADMIN CONSOLE" : "CITIZEN VIEW"}
          </span>
          <div className="flex bg-slate-100 dark:bg-night-elevated rounded-full p-0.5 border dark:border-night-border text-xs">
            <button onClick={() => switchRole("citizen")} className={`flex items-center gap-1 px-2.5 py-1 rounded-full ${!isAdmin ? "bg-white dark:bg-night-surface shadow text-slate-900 dark:text-white" : "text-slate-500 dark:text-slate-400"}`}><User size={12} />Citizen</button>
            <button onClick={() => switchRole("admin")} className={`flex items-center gap-1 px-2.5 py-1 rounded-full ${isAdmin ? "bg-[#0f2140] dark:bg-night-primary text-white shadow" : "text-slate-500 dark:text-slate-400"}`}><ShieldCheck size={12} />Admin</button>
          </div>
          <button onClick={toggleTheme} title="Toggle theme" className="w-8 h-8 rounded-full border dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated">
            {theme === "dark" ? <Sun size={15} /> : <Moon size={15} />}
          </button>
        </div>
      </div>
      <div className="lg:hidden flex gap-1 px-4 pb-2 overflow-x-auto">
        {links.map(l => {
          const active = loc.pathname === l.to;
          return <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs whitespace-nowrap ${active ? "bg-[#0f2140] dark:bg-night-primary text-white" : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"}`}><l.icon size={12} />{l.label}</Link>
        })}
      </div>
    </nav>
  )
}
