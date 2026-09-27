import { Link, useLocation } from "react-router-dom"
import { Activity, Workflow, Bot, Wrench, Layers, HeartPulse, Network, Sun, Moon } from "lucide-react"
import { useApp } from "../context/AppContext"

const LINKS = [
  { to: "/admin", label: "Dashboard", icon: Activity, exact: true },
  { to: "/admin/requests", label: "Requests", icon: Workflow, exact: false },
  { to: "/admin/agents", label: "Agents", icon: Bot, exact: false },
  { to: "/admin/tools", label: "MCP Tools", icon: Wrench, exact: false },
  { to: "/admin/services", label: "Services", icon: Layers, exact: false },
  { to: "/admin/health", label: "Health", icon: HeartPulse, exact: false },
  { to: "/admin/architecture", label: "Architecture", icon: Network, exact: false },
];

export default function AdminNavbar(){
  const loc = useLocation();
  const { theme, toggleTheme } = useApp();
  const isActive = (l) => l.exact ? loc.pathname === l.to : loc.pathname === l.to || loc.pathname.startsWith(l.to + "/");

  return (
    <nav className="sticky top-0 z-50 bg-white dark:bg-night-surface border-b dark:border-night-border">
      <div className="flex items-center justify-between px-4 md:px-6 py-3 gap-3 flex-wrap">
        <Link to="/admin" className="flex items-center gap-3">
          <div className="w-9 h-9 bg-violet-700 rounded-lg flex items-center justify-center text-white font-bold text-sm">S</div>
          <div>
            <div className="font-bold leading-none text-[#0f2140] dark:text-slate-100">Samanvay AI</div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 tracking-widest">ADMIN CONSOLE • DEMO</div>
          </div>
        </Link>
        <div className="hidden lg:flex gap-1 flex-wrap">
          {LINKS.map(l => (
            <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-sm ${isActive(l) ? "bg-violet-700 text-white" : "text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-night-elevated"}`}><l.icon size={14} />{l.label}</Link>
          ))}
        </div>
        <div className="flex items-center gap-2">
          <span className="text-[11px] font-semibold px-2.5 py-1 rounded-full border bg-violet-100 dark:bg-violet-900/40 text-violet-800 dark:text-violet-200 border-violet-300 dark:border-violet-700">ADMIN CONSOLE</span>
          <button onClick={toggleTheme} title="Toggle theme" className="w-8 h-8 rounded-full border dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated">
            {theme === "dark" ? <Sun size={15} /> : <Moon size={15} />}
          </button>
        </div>
      </div>
      <div className="lg:hidden flex gap-1 px-4 pb-2 overflow-x-auto">
        {LINKS.map(l => (
          <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs whitespace-nowrap ${isActive(l) ? "bg-violet-700 text-white" : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"}`}><l.icon size={12} />{l.label}</Link>
        ))}
      </div>
    </nav>
  )
}
