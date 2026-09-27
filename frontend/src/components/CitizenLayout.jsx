import { Outlet } from "react-router-dom"
import CitizenNavbar from "../components/CitizenNavbar"

export default function CitizenLayout(){
  return (
    <div className="min-h-screen bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
      <CitizenNavbar/>
      <Outlet/>
      <footer className="text-center text-xs text-slate-400 dark:text-slate-500 py-6">Demo environment · Simulated government services · Synthetic data</footer>
    </div>
  )
}
