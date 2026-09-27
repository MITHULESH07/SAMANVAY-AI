import { Outlet } from "react-router-dom"
import AdminNavbar from "../components/AdminNavbar"

export default function AdminLayout(){
  return (
    <div className="min-h-screen bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
      <AdminNavbar/>
      <Outlet/>
      <footer className="text-center text-xs text-slate-400 dark:text-slate-500 py-6">Samanvay AI • Admin Console • Demo Environment — Synthetic data only</footer>
    </div>
  )
}
