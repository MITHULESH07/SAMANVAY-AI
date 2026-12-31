import { useState } from "react"
import { useNavigate, Link, useLocation } from "react-router-dom"
import { ShieldCheck, Lock, ArrowLeft, AlertCircle, Mail } from "lucide-react"
import { adminLogin } from "../../services/adminApi"
import { extractRolesFromAuthResponse, resolvePostLoginRoute } from "../../utils/authRouting"

export default function AdminLogin() {
  const navigate = useNavigate()
  const location = useLocation()
  const [identifier, setIdentifier] = useState("")
  const [password, setPassword] = useState("")
  const [error, setError] = useState("")
  const [loading, setLoading] = useState(false)

  const handleSubmit = async (e) => {
    e.preventDefault()
    setError("")
    setLoading(true)
    try {
      const res = await adminLogin(password, identifier.trim())
      const roles = extractRolesFromAuthResponse(res)
      const requestedFrom = location.state?.from || null
      navigate(resolvePostLoginRoute(roles, requestedFrom), { replace: true })
    } catch (err) {
      setError(err.message || "Invalid admin credentials")
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="min-h-screen flex items-center justify-center bg-[#f8fafc] dark:bg-night-bg px-4">
      <div className="w-full max-w-md bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border rounded-2xl shadow-lg p-8">
        <div className="flex flex-col items-center text-center mb-6">
          <div className="w-12 h-12 rounded-2xl bg-gradient-to-br from-violet-700 to-indigo-600 flex items-center justify-center text-white shadow-md mb-3">
            <ShieldCheck size={24} />
          </div>
          <h1 className="text-xl font-bold text-slate-900 dark:text-white">Samanvay AI Admin Console</h1>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
            Protected panel — sign in with an ADMIN or OPERATOR account.
          </p>
        </div>

        <form onSubmit={handleSubmit} className="space-y-4">
          <div>
            <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">
              Email
            </label>
            <div className="relative">
              <Mail size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
              <input
                type="email"
                value={identifier}
                onChange={(e) => setIdentifier(e.target.value)}
                autoComplete="username"
                placeholder="admin@samanvay.ai"
                className="w-full pl-10 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
                required
              />
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">
              Password
            </label>
            <div className="relative">
              <Lock size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                autoComplete="current-password"
                placeholder="Enter admin password"
                className="w-full pl-10 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-violet-500"
                required
              />
            </div>
          </div>

          {error && (
            <div className="flex items-center gap-2 text-xs text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-900/60 rounded-xl px-3 py-2">
              <AlertCircle size={14} className="shrink-0" />
              <span>{error}</span>
            </div>
          )}

          <button
            type="submit"
            disabled={loading}
            className="w-full py-2.5 rounded-xl bg-violet-700 hover:bg-violet-800 disabled:opacity-60 text-white text-sm font-semibold transition-colors"
          >
            {loading ? "Signing in..." : "Sign In to Admin Panel"}
          </button>
        </form>

        <div className="mt-6 pt-4 border-t border-slate-200 dark:border-night-border flex items-center justify-between text-xs">
          <Link to="/citizen" className="inline-flex items-center gap-1 text-slate-500 hover:text-blue-600 dark:text-slate-400 dark:hover:text-blue-400">
            <ArrowLeft size={13} />
            Back to Citizen Portal
          </Link>
          <span className="text-slate-400 font-mono">RBAC · JWT HS256</span>
        </div>
      </div>
    </div>
  )
}
