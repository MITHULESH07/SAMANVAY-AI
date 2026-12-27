import { useEffect, useState } from "react"
import { Navigate, Outlet, Link } from "react-router-dom"
import { ShieldAlert } from "lucide-react"
import AdminNavbar from "../components/AdminNavbar"
import { adminCheckAuth } from "../services/adminApi"

export default function AdminLayout() {
  const [status, setStatus] = useState("checking")

  useEffect(() => {
    let active = true
    adminCheckAuth().then((res) => {
      if (!active) return
      if (res?.authenticated) {
        const roles = Array.isArray(res.roles) ? res.roles : []
        const allowed = roles.includes("ADMIN") || roles.includes("OPERATOR")
        setStatus(allowed ? "authenticated" : "forbidden")
      } else {
        setStatus(res?.status === 403 ? "forbidden" : "unauthenticated")
      }
    })
    return () => { active = false }
  }, [])

  if (status === "checking") {
    return (
      <div className="min-h-screen flex items-center justify-center bg-[#f8fafc] dark:bg-night-bg text-slate-500 text-sm">
        Verifying admin session...
      </div>
    )
  }

  if (status === "unauthenticated") {
    return <Navigate to="/admin/login" replace />
  }

  if (status === "forbidden") {
    return (
      <div className="min-h-screen flex flex-col items-center justify-center bg-[#f8fafc] dark:bg-night-bg px-4 text-center">
        <div className="max-w-md bg-white dark:bg-night-surface border border-red-200 dark:border-red-900/60 rounded-2xl p-8 shadow-sm">
          <ShieldAlert size={36} className="mx-auto text-red-600 dark:text-red-400 mb-3" />
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">Access Denied</h1>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-2">
            Your account does not have ADMIN or OPERATOR privileges to access this console.
          </p>
          <div className="mt-5 flex items-center justify-center gap-3">
            <Link to="/citizen" className="px-4 py-2 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold">
              Go to Citizen Portal
            </Link>
            <Link to="/admin/login" className="px-4 py-2 rounded-xl border border-slate-300 dark:border-night-border text-xs font-semibold text-slate-700 dark:text-slate-200">
              Admin Sign In
            </Link>
          </div>
        </div>
      </div>
    )
  }

  return (
    <div className="min-h-screen flex flex-col bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
      <AdminNavbar />
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-slate-200/70 dark:border-night-border py-6 px-4 text-center">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-2 text-xs text-slate-500 dark:text-slate-400">
          <span>Samanvay AI • Admin Observability Console (Protected)</span>
          <span>Spring Boot Microservices · PostgreSQL DB · RBAC Enforced</span>
        </div>
      </footer>
    </div>
  )
}
