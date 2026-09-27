import { Link, useLocation } from "react-router-dom"
import { LayoutDashboard, FileText, Workflow, Sun, Moon, User } from "lucide-react"
import { useApp } from "../context/AppContext"
import { getCitizenProfile, firstNameOf } from "../utils/citizenProfile"

const LINKS = [
  { to: "/citizen", label: "Home", icon: LayoutDashboard, exact: true },
  { to: "/citizen/workspace", label: "My Requests", icon: Workflow, exact: false },
  { to: "/citizen/applications", label: "My Applications", icon: FileText, exact: false },
];

export default function CitizenNavbar(){
  const loc = useLocation();
  const { theme, toggleTheme } = useApp();
  const isActive = (l) => l.exact ? loc.pathname === l.to : loc.pathname === l.to || loc.pathname.startsWith(l.to + "/");
  const profileActive = loc.pathname === "/citizen/profile";
  let profile = null;
  try { profile = getCitizenProfile(); } catch { profile = null; }

  return (
    <nav className="sticky top-0 z-50 bg-white dark:bg-night-surface border-b dark:border-night-border">
      <div className="flex items-center justify-between px-4 md:px-6 py-3 gap-3 flex-wrap">
        <Link to="/citizen" className="flex items-center gap-3">
          <div className="w-9 h-9 bg-[#0f2140] dark:bg-night-primary rounded-lg flex items-center justify-center text-white font-bold text-sm">S</div>
          <div>
            <div className="font-bold leading-none text-[#0f2140] dark:text-slate-100">Samanvay AI</div>
            <div className="text-[11px] text-slate-500 dark:text-slate-400 tracking-widest">GOVERNMENT SERVICES • DEMO</div>
          </div>
        </Link>
        <div className="hidden lg:flex gap-1 flex-wrap">
          {LINKS.map(l => (
            <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-sm ${isActive(l) ? "bg-[#0f2140] dark:bg-night-primary text-white" : "text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-night-elevated"}`}><l.icon size={14} />{l.label}</Link>
          ))}
        </div>
        <div className="flex items-center gap-2">
          {profile && (
            <Link to="/citizen/profile" title="My Profile" className={`hidden sm:flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-full border transition ${profileActive ? "bg-[#0f2140] dark:bg-night-primary text-white border-[#0f2140]" : "bg-blue-50 dark:bg-blue-950/40 text-blue-800 dark:text-blue-200 border-blue-200 dark:border-blue-800 hover:bg-blue-100"}`}>
              <User size={13} /> Welcome, {firstNameOf(profile)}
            </Link>
          )}
          <span className="text-[11px] font-semibold px-2.5 py-1 rounded-full border bg-emerald-100 dark:bg-emerald-900/40 text-emerald-800 dark:text-emerald-200 border-emerald-300 dark:border-emerald-700">CITIZEN VIEW</span>
          <button onClick={toggleTheme} title="Toggle theme" className="w-8 h-8 rounded-full border dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated">
            {theme === "dark" ? <Sun size={15} /> : <Moon size={15} />}
          </button>
        </div>
      </div>
      <div className="lg:hidden flex gap-1 px-4 pb-2 overflow-x-auto">
        {LINKS.map(l => (
          <Link key={l.to} to={l.to} className={`flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs whitespace-nowrap ${isActive(l) ? "bg-[#0f2140] dark:bg-night-primary text-white" : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"}`}><l.icon size={12} />{l.label}</Link>
        ))}
      </div>
    </nav>
  )
}
