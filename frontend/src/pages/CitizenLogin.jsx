import { useState } from "react"
import { useNavigate, Link } from "react-router-dom"
import { Lock, Mail, User, ArrowLeft, AlertCircle, Sparkles, MapPin, Phone } from "lucide-react"
import { citizenLogin, citizenRegister } from "../services/api"

export default function CitizenLogin() {
  const navigate = useNavigate()
  const [mode, setMode] = useState("login")
  const [name, setName] = useState("")
  const [email, setEmail] = useState("")
  const [password, setPassword] = useState("")
  const [city, setCity] = useState("Chennai")
  const [stateName, setStateName] = useState("Tamil Nadu")
  const [mobile, setMobile] = useState("")
  const [error, setError] = useState("")
  const [loading, setLoading] = useState(false)

  const handleSubmit = async (e) => {
    e.preventDefault()
    setError("")
    setLoading(true)
    try {
      if (mode === "login") {
        await citizenLogin(email, password)
      } else {
        await citizenRegister({ name, email, password, city, state: stateName, mobile })
      }
      navigate("/citizen", { replace: true })
    } catch (err) {
      setError(err.message || "Authentication failed.")
    } finally {
      setLoading(false)
    }
  }

  return (
    <div className="min-h-screen flex items-center justify-center bg-[#f8fafc] dark:bg-night-bg px-4 py-10">
      <div className="w-full max-w-md bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border rounded-3xl shadow-soft p-8">
        <div className="flex flex-col items-center text-center mb-6">
          <div className="w-12 h-12 rounded-2xl bg-gradient-to-br from-[#1A56DB] to-[#1E40AF] flex items-center justify-center text-white shadow-sm mb-3">
            <Sparkles size={22} />
          </div>
          <h1 className="text-xl font-bold text-[#0F172A] dark:text-white">
            {mode === "login" ? "Citizen Sign In" : "Create Citizen Account"}
          </h1>
          <p className="text-xs text-slate-500 dark:text-slate-400 mt-1">
            Secured with JWT session authentication.
          </p>
        </div>

        <div className="grid grid-cols-2 gap-1 p-1 bg-slate-100 dark:bg-night-elevated rounded-xl mb-5">
          <button
            type="button"
            onClick={() => { setMode("login"); setError("") }}
            className={`py-2 rounded-lg text-xs font-semibold transition-all ${mode === "login" ? "bg-white dark:bg-night-surface text-[#0f2140] dark:text-white shadow-sm" : "text-slate-500"}`}
          >
            Sign In
          </button>
          <button
            type="button"
            onClick={() => { setMode("register"); setError("") }}
            className={`py-2 rounded-lg text-xs font-semibold transition-all ${mode === "register" ? "bg-white dark:bg-night-surface text-[#0f2140] dark:text-white shadow-sm" : "text-slate-500"}`}
          >
            Register
          </button>
        </div>

        <form onSubmit={handleSubmit} className="space-y-3.5">
          {mode === "register" && (
            <div>
              <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">Full Name</label>
              <div className="relative">
                <User size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
                <input
                  type="text"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="Enter your full name"
                  className="w-full pl-10 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                  required
                />
              </div>
            </div>
          )}

          <div>
            <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">Email</label>
            <div className="relative">
              <Mail size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
              <input
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                autoComplete="email"
                placeholder="you@example.com"
                className="w-full pl-10 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                required
              />
            </div>
          </div>

          <div>
            <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">Password</label>
            <div className="relative">
              <Lock size={15} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
              <input
                type="password"
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                autoComplete={mode === "login" ? "current-password" : "new-password"}
                placeholder={mode === "login" ? "Enter your password" : "Min. 6 characters"}
                className="w-full pl-10 pr-3.5 py-2.5 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-sm text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                required
              />
            </div>
          </div>

          {mode === "register" && (
            <>
              <div className="grid grid-cols-2 gap-3">
                <div>
                  <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">City</label>
                  <div className="relative">
                    <MapPin size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
                    <input
                      type="text"
                      value={city}
                      onChange={(e) => setCity(e.target.value)}
                      className="w-full pl-8 pr-3 py-2 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-xs text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                    />
                  </div>
                </div>
                <div>
                  <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">State</label>
                  <input
                    type="text"
                    value={stateName}
                    onChange={(e) => setStateName(e.target.value)}
                    className="w-full px-3 py-2 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-xs text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                  />
                </div>
              </div>
              <div>
                <label className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1">Mobile (optional)</label>
                <div className="relative">
                  <Phone size={14} className="absolute left-3.5 top-1/2 -translate-y-1/2 text-slate-400" />
                  <input
                    type="text"
                    value={mobile}
                    onChange={(e) => setMobile(e.target.value)}
                    placeholder="+91-XXXXXXXXXX"
                    className="w-full pl-10 pr-3.5 py-2 rounded-xl border border-slate-300 dark:border-night-border bg-white dark:bg-night-elevated text-xs text-slate-900 dark:text-white focus:outline-none focus:ring-2 focus:ring-blue-500"
                  />
                </div>
              </div>
            </>
          )}

          {error && (
            <div className="flex items-center gap-2 text-xs text-red-700 dark:text-red-300 bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-900/60 rounded-xl px-3 py-2">
              <AlertCircle size={14} className="shrink-0" />
              <span>{error}</span>
            </div>
          )}

          <button
            type="submit"
            disabled={loading}
            className="w-full py-2.5 rounded-xl bg-[#1A56DB] hover:bg-[#1E40AF] dark:bg-blue-600 dark:hover:bg-blue-500 disabled:opacity-60 text-white text-sm font-semibold transition-colors shadow-sm"
          >
            {loading ? "Please wait..." : mode === "login" ? "Sign In" : "Create Account & Sign In"}
          </button>
        </form>

        {mode === "login" && (
          <div className="mt-4 p-3 rounded-xl bg-orange-50/70 dark:bg-orange-950/20 border border-orange-200 dark:border-orange-900/50 border-l-4 border-l-[#EA580C] text-[11px] text-[#0F172A] dark:text-slate-300">
            <div className="font-semibold text-[#EA580C] dark:text-orange-300 mb-0.5">Demo Account</div>
            <div>Email: <span className="font-mono">aarav.s.demo@samanvay.ai</span></div>
            <div>Password: <span className="font-mono">password123</span></div>
          </div>
        )}

        <div className="mt-5 pt-4 border-t border-slate-200 dark:border-night-border flex items-center justify-between text-xs">
          <Link to="/" className="inline-flex items-center gap-1 text-slate-500 hover:text-blue-600 dark:text-slate-400 dark:hover:text-blue-400">
            <ArrowLeft size={13} />
            Back to Home
          </Link>
          <span className="text-slate-400 font-mono">JWT HS256</span>
        </div>
      </div>
    </div>
  )
}
