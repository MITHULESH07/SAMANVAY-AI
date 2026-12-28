import { useEffect, useState } from "react"
import { getAdminUsers, updateAdminUserStatus } from "../../services/adminApi"
import { Search, RefreshCw, Users as UsersIcon } from "lucide-react"
import Badge from "../../components/ui/Badge"
import Button from "../../components/ui/Button"
import ErrorBanner from "../../components/ui/ErrorBanner"
import SectionHeader from "../../components/ui/SectionHeader"

export default function Users() {
  const [users, setUsers] = useState([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState(null)
  const [search, setSearch] = useState("")
  const [roleFilter, setRoleFilter] = useState("")

  const load = async () => {
    setLoading(true)
    setError(null)
    try {
      const res = await getAdminUsers()
      setUsers(Array.isArray(res?.users) ? res.users : [])
    } catch (err) {
      setError(err.message || "Unable to load users. Administrator privileges required.")
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { load() }, [])

  const toggleStatus = async (user) => {
    const next = user.accountStatus === "ACTIVE" ? "DISABLED" : "ACTIVE"
    try {
      await updateAdminUserStatus(user.id, next)
      await load()
    } catch (err) {
      setError(err.message || "Failed to update account status.")
    }
  }

  const filtered = users.filter((u) => {
    const q = search.trim().toLowerCase()
    const matchSearch = !q || String(u.email || "").toLowerCase().includes(q) || String(u.phone || "").toLowerCase().includes(q) || String(u.fullName || "").toLowerCase().includes(q)
    const matchRole = !roleFilter || (Array.isArray(u.roles) && u.roles.includes(roleFilter))
    return matchSearch && matchRole
  })

  return (
    <div className="max-w-7xl mx-auto px-4 md:px-6 py-8 space-y-6">
      <SectionHeader
        title="User Management"
        description="Inspect platform accounts, filter by role, and manage account status (no passwords or tokens exposed)."
        actions={
          <Button variant="secondary" size="sm" onClick={load}>
            <RefreshCw size={14} /> Refresh
          </Button>
        }
      />
      {error && <ErrorBanner message={error} />}

      <div className="flex flex-wrap gap-3 bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl p-4 shadow-soft">
        <div className="flex-1 min-w-[220px] relative">
          <Search size={14} className="absolute left-3 top-1/2 -translate-y-1/2 text-slate-400" />
          <input
            value={search}
            onChange={(e) => setSearch(e.target.value)}
            placeholder="Search by name, email, or phone..."
            className="w-full pl-9 pr-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
          />
        </div>
        <select
          value={roleFilter}
          onChange={(e) => setRoleFilter(e.target.value)}
          className="px-3 py-2 rounded-xl border border-slate-200 dark:border-night-border bg-slate-50 dark:bg-night-elevated text-sm dark:text-white"
        >
          <option value="">All Roles</option>
          <option value="CITIZEN">CITIZEN</option>
          <option value="OPERATOR">OPERATOR</option>
          <option value="ADMIN">ADMIN</option>
        </select>
      </div>

      <div className="bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl overflow-x-auto shadow-soft">
        <table className="min-w-full text-sm">
          <thead className="bg-slate-50 dark:bg-night-elevated text-xs uppercase text-slate-500">
            <tr>
              <th className="px-4 py-3 text-left">User</th>
              <th className="px-4 py-3 text-left">Email / Phone</th>
              <th className="px-4 py-3 text-left">Roles</th>
              <th className="px-4 py-3 text-left">Status</th>
              <th className="px-4 py-3 text-right">Action</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-slate-100 dark:divide-night-border">
            {loading ? (
              <tr><td colSpan={5} className="px-4 py-6 text-center text-slate-500">Loading users...</td></tr>
            ) : filtered.length === 0 ? (
              <tr><td colSpan={5} className="px-4 py-6 text-center text-slate-500"><UsersIcon size={20} className="mx-auto mb-1 text-slate-300" />No matching users.</td></tr>
            ) : (
              filtered.map((u) => (
                <tr key={u.id} className="hover:bg-slate-50/70 dark:hover:bg-night-elevated/40">
                  <td className="px-4 py-3">
                    <div className="font-semibold text-[#0f2140] dark:text-white">{u.fullName || "—"}</div>
                    <div className="font-mono text-[11px] text-slate-400">{u.id}</div>
                  </td>
                  <td className="px-4 py-3 text-xs text-slate-600 dark:text-slate-300">
                    <div>{u.email}</div>
                    <div className="text-slate-400">{u.phone || "—"}</div>
                  </td>
                  <td className="px-4 py-3">
                    <div className="flex flex-wrap gap-1">
                      {(u.roles || []).map((r) => (
                        <Badge key={r} tone={r === "ADMIN" ? "warning" : r === "OPERATOR" ? "info" : "neutral"}>{r}</Badge>
                      ))}
                    </div>
                  </td>
                  <td className="px-4 py-3">
                    <Badge tone={u.accountStatus === "ACTIVE" ? "success" : "error"}>{u.accountStatus}</Badge>
                  </td>
                  <td className="px-4 py-3 text-right">
                    <Button size="sm" variant="secondary" onClick={() => toggleStatus(u)}>
                      {u.accountStatus === "ACTIVE" ? "Disable" : "Activate"}
                    </Button>
                  </td>
                </tr>
              ))
            )}
          </tbody>
        </table>
      </div>
    </div>
  )
}
