import { Outlet } from "react-router-dom"
import AdminNavbar from "../components/AdminNavbar"

export default function AdminLayout() {
  return (
    <div className="min-h-screen flex flex-col bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
      <AdminNavbar />
      <main className="flex-1">
        <Outlet />
      </main>
      <footer className="border-t border-slate-200/70 dark:border-night-border py-6 px-4 text-center">
        <div className="max-w-7xl mx-auto flex flex-col sm:flex-row items-center justify-between gap-2 text-xs text-slate-500 dark:text-slate-400">
          <span>Samanvay AI • Admin Observability Console</span>
          <span>Spring Boot Microservices · Demo Environment — Synthetic data only</span>
        </div>
      </footer>
    </div>
  )
}
