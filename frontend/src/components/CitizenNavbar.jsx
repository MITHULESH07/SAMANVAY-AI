import { Link, useLocation, useNavigate } from "react-router-dom"
import {
  LayoutDashboard,
  FileText,
  Workflow,
  BookOpen,
  Sun,
  Moon,
  Sparkles,
  LogOut,
  LogIn,
} from "lucide-react"
import { useApp } from "../context/AppContext"
import { citizenLogout, getCitizenToken, hasRole } from "../services/api"
import { getCitizenProfile, firstNameOf } from "../utils/citizenProfile"
import NotificationBell from "./NotificationBell"
import { cn } from "../utils/cn"

const LINKS = [
  { to: "/citizen", label: "Home", icon: LayoutDashboard, exact: true },
  { to: "/citizen/workspace", label: "Live Request", icon: Workflow, exact: false },
  { to: "/citizen/applications", label: "Applications", icon: FileText, exact: false },
  { to: "/citizen/knowledge", label: "Knowledge Base", icon: BookOpen, exact: false },
]

function initialsOf(profile) {
  const parts = (profile?.name || "C").trim().split(/\s+/)
  return parts.slice(0, 2).map((p) => p[0]?.toUpperCase() || "").join("") || "C"
}

export default function CitizenNavbar() {
  const loc = useLocation()
  const navigate = useNavigate()
  const { theme, toggleTheme } = useApp()
  const loggedIn = Boolean(getCitizenToken())
  const isPrivileged = loggedIn && (hasRole("ADMIN") || hasRole("OPERATOR"))
  const handleLogout = async () => {
    await citizenLogout()
    navigate("/login", { replace: true })
  }
  const isActive = (l) =>
    l.exact ? loc.pathname === l.to : loc.pathname === l.to || loc.pathname.startsWith(l.to + "/")
  const profileActive = loc.pathname === "/citizen/profile"
  const isLanding = loc.pathname === "/"
  let profile = null
  try {
    profile = getCitizenProfile()
  } catch {
    profile = null
  }

  return (
    <header className="sticky top-0 z-50 bg-white/95 dark:bg-night-surface/90 backdrop-blur-lg border-b border-slate-200/80 dark:border-night-border">
      <div className="india-accent-bar w-full" aria-hidden="true" />
      <div className="max-w-7xl mx-auto flex items-center justify-between px-4 md:px-6 h-16 gap-3">
        <Link
          to={isLanding ? "/" : "/citizen"}
          className="flex items-center gap-3 shrink-0 group focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#1A56DB] rounded-xl"
        >
          <div className="w-9 h-9 bg-gradient-to-br from-[#1A56DB] to-[#1E40AF] dark:from-blue-500 dark:to-blue-700 rounded-xl flex items-center justify-center text-white font-bold text-sm shadow-sm transition-transform group-hover:scale-105">
            <Sparkles size={17} />
          </div>
          <div className="leading-tight">
            <div className="font-bold text-[15px] tracking-tight text-[#0F172A] dark:text-white">
              Samanvay AI
            </div>
            <div className="text-[10px] font-semibold text-[#EA580C] dark:text-orange-400 tracking-[0.14em] uppercase">
              Citizen Services
            </div>
          </div>
        </Link>

        {!isLanding && (
          <nav aria-label="Citizen navigation" className="hidden lg:flex items-center gap-1 bg-slate-100/80 dark:bg-night-elevated/80 p-1 rounded-full border border-slate-200/60 dark:border-night-border">
            {LINKS.map((l) => {
              const active = isActive(l)
              return (
                <Link
                  key={l.to}
                  to={l.to}
                  className={cn(
                    "flex items-center gap-1.5 px-3.5 py-1.5 rounded-full text-xs font-semibold transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
                    active
                      ? "bg-[#1A56DB] dark:bg-blue-600 text-white shadow-sm"
                      : "text-slate-600 dark:text-slate-300 hover:text-[#0F172A] dark:hover:text-white hover:bg-white/80 dark:hover:bg-slate-800/70"
                  )}
                >
                  <l.icon size={13} />
                  {l.label}
                </Link>
              )
            })}
          </nav>
        )}

        <div className="flex items-center gap-2 shrink-0">
          {!isLanding && loggedIn && <NotificationBell />}
          {!isLanding && profile && (
            <Link
              to="/citizen/profile"
              title="My Profile"
              className={cn(
                "hidden sm:inline-flex items-center gap-2 text-xs font-semibold pl-1 pr-3 py-1 rounded-full border transition-all focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500",
                profileActive
                  ? "bg-[#0f2140] dark:bg-blue-600 text-white border-[#0f2140] dark:border-blue-500"
                  : "bg-white dark:bg-night-elevated text-slate-700 dark:text-slate-200 border-slate-200 dark:border-night-border hover:border-blue-300 dark:hover:border-blue-700"
              )}
            >
              <span
                className={cn(
                  "w-6 h-6 rounded-full flex items-center justify-center text-[10px] font-bold",
                  profileActive
                    ? "bg-white/20 text-white"
                    : "bg-blue-100 dark:bg-blue-950 text-blue-700 dark:text-blue-300"
                )}
              >
                {initialsOf(profile)}
              </span>
              <span className="truncate max-w-[110px]">{firstNameOf(profile)}</span>
            </Link>
          )}

          {isPrivileged && (
            <Link
              to="/admin"
              title="Open Admin Console"
              className="hidden sm:inline-flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1.5 rounded-full border border-violet-200 dark:border-violet-800 text-violet-700 dark:text-violet-300 hover:bg-violet-50 dark:hover:bg-violet-950/40 transition-colors"
            >
              Admin
            </Link>
          )}

          {loggedIn ? (
            <button
              type="button"
              onClick={handleLogout}
              title="Sign out"
              className="hidden sm:inline-flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-1.5 rounded-full border border-red-200 dark:border-red-900/60 text-red-700 dark:text-red-300 hover:bg-red-50 dark:hover:bg-red-950/40 transition-colors"
            >
              <LogOut size={13} />
              Sign Out
            </button>
          ) : (
            <Link
              to="/login"
              className="hidden sm:inline-flex items-center gap-1.5 text-[11px] font-semibold px-3 py-1.5 rounded-full border border-blue-200 dark:border-blue-800 text-blue-700 dark:text-blue-300 hover:bg-blue-50 dark:hover:bg-blue-950/40 transition-colors"
            >
              <LogIn size={13} />
              Sign In
            </Link>
          )}

          <button
            type="button"
            onClick={toggleTheme}
            aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
            title={theme === "dark" ? "Light mode" : "Dark mode"}
            className="w-9 h-9 rounded-full border border-slate-200 dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
          >
            {theme === "dark" ? <Sun size={15} /> : <Moon size={15} />}
          </button>
        </div>
      </div>

      {!isLanding && (
        <nav aria-label="Mobile citizen navigation" className="lg:hidden flex gap-1.5 px-4 pb-2.5 overflow-x-auto">
          {LINKS.map((l) => {
            const active = isActive(l)
            return (
              <Link
                key={l.to}
                to={l.to}
                className={cn(
                  "flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors",
                  active
                    ? "bg-[#0f2140] dark:bg-blue-600 text-white"
                    : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"
                )}
              >
                <l.icon size={12} />
                {l.label}
              </Link>
            )
          })}
          {profile && (
            <Link
              to="/citizen/profile"
              className={cn(
                "flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold whitespace-nowrap transition-colors sm:hidden",
                profileActive
                  ? "bg-[#0f2140] dark:bg-blue-600 text-white"
                  : "text-slate-600 dark:text-slate-300 bg-slate-100 dark:bg-night-elevated"
              )}
            >
              Profile
            </Link>
          )}
        </nav>
      )}
    </header>
  )
}
