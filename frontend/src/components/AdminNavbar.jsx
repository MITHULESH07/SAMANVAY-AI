import { Link, useLocation, useNavigate } from "react-router-dom"
import { adminLogout } from "../services/adminApi"
import {
  Activity,
  Workflow,
  Bot,
  Wrench,
  Layers,
  HeartPulse,
  Network,
  BookOpen,
  Sun,
  Moon,
  MessagesSquare,
  ShieldCheck,
  LogOut,
  Users,
  UserCheck,
  ClipboardList,
  ScrollText,
} from "lucide-react"
import { useApp } from "../context/AppContext"
import { cn } from "../utils/cn"

const LINKS = [
  { to: "/admin", label: "Dashboard", icon: Activity, exact: true },
  { to: "/admin/queue", label: "Queue", icon: ClipboardList, exact: false },
  { to: "/admin/requests", label: "Requests", icon: Workflow, exact: false },
  { to: "/admin/assignments", label: "Assign", icon: UserCheck, exact: false },
  { to: "/admin/users", label: "Users", icon: Users, exact: false },
  { to: "/admin/audit-logs", label: "Audit", icon: ScrollText, exact: false },
  { to: "/admin/health", label: "Health", icon: HeartPulse, exact: false },
  { to: "/admin/knowledge", label: "RAG", icon: BookOpen, exact: false },
]

export default function AdminNavbar() {
  const loc = useLocation()
  const navigate = useNavigate()
  const { theme, toggleTheme } = useApp()
  const handleLogout = async () => {
    await adminLogout()
    navigate("/admin/login", { replace: true })
  }
  const isActive = (l) =>
    l.exact ? loc.pathname === l.to : loc.pathname === l.to || loc.pathname.startsWith(l.to + "/")

  return (
    <header className="sticky top-0 z-50 bg-white/85 dark:bg-night-surface/90 backdrop-blur-lg border-b border-slate-200/80 dark:border-night-border">
      <div className="max-w-7xl mx-auto flex items-center justify-between px-4 md:px-6 h-16 gap-3">
        <Link
          to="/admin"
          className="flex items-center gap-3 shrink-0 group focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-violet-500 rounded-xl"
        >
          <div className="w-9 h-9 bg-gradient-to-br from-violet-700 to-indigo-600 rounded-xl flex items-center justify-center text-white font-bold text-sm shadow-sm transition-transform group-hover:scale-105">
            <ShieldCheck size={18} />
          </div>
          <div className="leading-tight">
            <div className="font-bold text-[15px] tracking-tight text-[#0f2140] dark:text-white">
              Samanvay AI
            </div>
            <div className="text-[10px] font-semibold text-violet-600 dark:text-violet-400 tracking-[0.14em] uppercase">
              Admin Console
            </div>
          </div>
        </Link>

        <nav aria-label="Admin navigation" className="hidden xl:flex items-center gap-1 bg-slate-100/80 dark:bg-night-elevated/80 p-1 rounded-full border border-slate-200/60 dark:border-night-border">
          {LINKS.map((l) => {
            const active = isActive(l)
            return (
              <Link
                key={l.to}
                to={l.to}
                className={cn(
                  "flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-violet-500",
                  active
                    ? "bg-violet-700 dark:bg-violet-600 text-white shadow-sm"
                    : "text-slate-600 dark:text-slate-300 hover:text-slate-900 dark:hover:text-white hover:bg-white/70 dark:hover:bg-slate-800/70"
                )}
              >
                <l.icon size={13} />
                {l.label}
              </Link>
            )
          })}
        </nav>

        <div className="flex items-center gap-2 shrink-0">
          <Link
            to="/citizen"
            title="Switch to Citizen Portal"
            className="hidden sm:inline-flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1.5 rounded-full border border-slate-200 dark:border-night-border text-slate-600 dark:text-slate-300 hover:bg-blue-50 hover:text-blue-700 hover:border-blue-200 dark:hover:bg-blue-950/40 dark:hover:text-blue-300 dark:hover:border-blue-800 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
          >
            <MessagesSquare size={13} />
            Citizen View
          </Link>

          <button
            type="button"
            onClick={handleLogout}
            title="Sign out of Admin Console"
            className="hidden sm:inline-flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1.5 rounded-full border border-red-200 dark:border-red-900/60 text-red-700 dark:text-red-300 hover:bg-red-50 dark:hover:bg-red-950/40 transition-colors"
          >
            <LogOut size={13} />
            Sign Out
          </button>

          <button
            type="button"
            onClick={toggleTheme}
            aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
            title={theme === "dark" ? "Light mode" : "Dark mode"}
            className="w-9 h-9 rounded-full border border-slate-200 dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-violet-500"
          >
            {theme === "dark" ? <Sun size={15} /> : <Moon size={15} />}
          </button>
        </div>
      </div>

      <nav aria-label="Mobile admin navigation" className="xl:hidden flex gap-1.5 px-4 pb-2.5 overflow-x-auto">
        {LINKS.map((l) => {
          const active = isActive(l)
          return (
            <Link
              key={l.to}
              to={l.to}
              className={cn(
                "flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors",
                active
                  ? "bg-violet-700 dark:bg-violet-600 text-white"
                  : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"
              )}
            >
              <l.icon size={12} />
              {l.label}
            </Link>
          )
        })}
      </nav>
    </header>
  )
}
