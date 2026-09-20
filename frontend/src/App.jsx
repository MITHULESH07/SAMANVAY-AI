import { BrowserRouter, Routes, Route, Navigate } from "react-router-dom"
import { AppProvider } from "./context/AppContext"
import Navbar from "./components/Navbar"
import Home from "./pages/Home"
import Workspace from "./pages/Workspace"
import Applications from "./pages/Applications"
import AdminDashboard from "./pages/admin/Dashboard"
import AdminRequests from "./pages/admin/Requests"
import RequestDetail from "./pages/admin/RequestDetail"
import AdminAgents from "./pages/admin/Agents"
import AdminTools from "./pages/admin/Tools"
import AdminServices from "./pages/admin/Services"
import AdminHealth from "./pages/admin/Health"
import AdminArchitecture from "./pages/admin/Architecture"

export default function App(){
  return (
    <BrowserRouter>
      <AppProvider>
        <div className="min-h-screen bg-[#f8fafc] dark:bg-night-bg text-slate-900 dark:text-slate-100">
          <Navbar/>
          <Routes>
            {/* Citizen */}
            <Route path="/" element={<Home/>}/>
            <Route path="/workspace" element={<Workspace/>}/>
            <Route path="/applications" element={<Applications/>}/>
            <Route path="/applications/:id" element={<Applications/>}/>
            {/* Admin */}
            <Route path="/admin" element={<AdminDashboard/>}/>
            <Route path="/admin/requests" element={<AdminRequests/>}/>
            <Route path="/admin/requests/:id" element={<RequestDetail/>}/>
            <Route path="/admin/agents" element={<AdminAgents/>}/>
            <Route path="/admin/tools" element={<AdminTools/>}/>
            <Route path="/admin/services" element={<AdminServices/>}/>
            <Route path="/admin/health" element={<AdminHealth/>}/>
            <Route path="/admin/architecture" element={<AdminArchitecture/>}/>
            {/* Legacy redirects */}
            <Route path="/services" element={<Navigate to="/admin/services" replace/>}/>
            <Route path="/architecture" element={<Navigate to="/admin/architecture" replace/>}/>
          </Routes>
          <footer className="text-center text-xs text-slate-400 dark:text-slate-500 py-6">Samanvay AI • Demo Environment — Government services are simulated • Synthetic data only</footer>
        </div>
      </AppProvider>
    </BrowserRouter>
  )
}
