import { BrowserRouter, Routes, Route, Navigate, useParams } from "react-router-dom"
import { AppProvider } from "./context/AppContext"
import CitizenLayout from "./components/CitizenLayout"
import AdminLayout from "./components/AdminLayout"
import AdminLogin from "./pages/admin/AdminLogin"
import Landing from "./pages/Landing"
import CitizenLogin from "./pages/CitizenLogin"
import Home from "./pages/Home"
import Workspace from "./pages/Workspace"
import Applications from "./pages/Applications"
import MyProfile from "./pages/MyProfile"
import KnowledgeBase from "./pages/KnowledgeBase"
import AdminDashboard from "./pages/admin/Dashboard"
import AdminRequests from "./pages/admin/Requests"
import RequestDetail from "./pages/admin/RequestDetail"
import AdminAgents from "./pages/admin/Agents"
import AdminTools from "./pages/admin/Tools"
import AdminServices from "./pages/admin/Services"
import AdminHealth from "./pages/admin/Health"
import AdminArchitecture from "./pages/admin/Architecture"
import AdminAssignments from "./pages/admin/Assignments"
import AdminUsers from "./pages/admin/Users"
import AdminAuditLogs from "./pages/admin/AuditLogs"
import OperatorQueue from "./pages/admin/OperatorQueue"

function LegacyApplicationRedirect(){
  const { id } = useParams();
  return <Navigate to={`/citizen/applications/${encodeURIComponent(id ?? "")}`} replace/>;
}

export default function App(){
  return (
    <BrowserRouter>
      <AppProvider>
        <Routes>
          {/* Root landing page —-only place linking to both portals */}
          <Route path="/" element={<CitizenLayout />}>
            <Route index element={<Landing/>}/>
          </Route>

          {/* Public Citizen Login / Registration */}
          <Route path="/login" element={<CitizenLogin/>}/>

          {/* Protected Citizen portal (JWT required) */}
          <Route path="/citizen" element={<CitizenLayout requireAuth />}>
            <Route index element={<Home/>}/>
            <Route path="profile" element={<MyProfile/>}/>
            <Route path="workspace" element={<Workspace/>}/>
            <Route path="applications" element={<Applications/>}/>
            <Route path="applications/:id" element={<Applications/>}/>
            <Route path="knowledge" element={<KnowledgeBase/>}/>
          </Route>

          {/* Admin Login (public entry to protected Admin Console) */}
          <Route path="/admin/login" element={<AdminLogin/>}/>

          {/* Protected Admin Console */}
          <Route path="/admin" element={<AdminLayout />}>
            <Route index element={<AdminDashboard/>}/>
            <Route path="requests" element={<AdminRequests/>}/>
            <Route path="requests/:id" element={<RequestDetail/>}/>
            <Route path="agents" element={<AdminAgents/>}/>
            <Route path="tools" element={<AdminTools/>}/>
            <Route path="services" element={<AdminServices/>}/>
            <Route path="health" element={<AdminHealth/>}/>
            <Route path="architecture" element={<AdminArchitecture/>}/>
            <Route path="knowledge" element={<KnowledgeBase/>}/>
            <Route path="queue" element={<OperatorQueue/>}/>
            <Route path="assignments" element={<AdminAssignments/>}/>
            <Route path="users" element={<AdminUsers/>}/>
            <Route path="audit-logs" element={<AdminAuditLogs/>}/>
          </Route>

          {/* Legacy redirects — preserve old URLs */}
          <Route path="/workspace" element={<Navigate to="/citizen/workspace" replace/>}/>
          <Route path="/applications" element={<Navigate to="/citizen/applications" replace/>}/>
          <Route path="/applications/:id" element={<LegacyApplicationRedirect/>}/>
          <Route path="/services" element={<Navigate to="/admin/services" replace/>}/>
          <Route path="/architecture" element={<Navigate to="/admin/architecture" replace/>}/>
        </Routes>
      </AppProvider>
    </BrowserRouter>
  )
}
