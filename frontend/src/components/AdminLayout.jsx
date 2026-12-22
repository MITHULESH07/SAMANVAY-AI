import { useEffect, useState } from "react"
import { Navigate, Outlet } from "react-router-dom"
import AdminNavbar from "../components/AdminNavbar"
import { adminCheckAuth, getAdminToken } from "../services/adminApi"

export default function AdminLayout() {
  const [status, setStatus] = useState(getAdminToken() ? "checking" : "unauthenticated")

  useEffect(() => {
    let active = true
    if (!getAdminToken()) {
      setStatus("unauthenticated")
      return
    }
    adminCheckAuth().then((res) => {
      if (!active) return
      setStatus(res?.authenticated ? "authenticated" : "unauthenticated")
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

  return (
    <div className="min-h-screen flex flex-col bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
      <AdminNavbar />
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-slate-200/70 dark:border-night-border py-6 px-4 text-center">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-2 text-xs text-slate-500 dark:text-slate-400">
          <span>Samanvay AI • Admin Observability Console (Protected)</span>
          <span>Spring Boot Microservices · PostgreSQL DB · Demo Environment</span>
        </div>
      </footer>
    </div>
  )
}
