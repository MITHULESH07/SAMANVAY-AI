import { useCallback, useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { Bell, Check, CheckCircle2, AlertTriangle, XCircle } from "lucide-react"
import { getCitizenToken, getNotifications, hasRole, markNotificationRead } from "../services/api"
import { connectScopedSse } from "../services/sseClient"
import { cn } from "../utils/cn"

const POLL_INTERVAL_MS = 30_000

function iconFor(type) {
  if (type === "APPROVED") return <CheckCircle2 size={14} className="text-emerald-600 dark:text-emerald-400 shrink-0 mt-0.5" />
  if (type === "REJECTED") return <XCircle size={14} className="text-rose-600 dark:text-rose-400 shrink-0 mt-0.5" />
  return <AlertTriangle size={14} className="text-amber-600 dark:text-amber-400 shrink-0 mt-0.5" />
}

export default function NotificationBell() {
  const nav = useNavigate()
  const [open, setOpen] = useState(false)
  const [items, setItems] = useState([])
  const [unreadCount, setUnreadCount] = useState(0)
  const [loading, setLoading] = useState(false)
  const inFlightRef = useRef(false)
  const abortRef = useRef(null)
  const dropdownRef = useRef(null)

  const canPoll = Boolean(getCitizenToken()) && hasRole("CITIZEN")

  const fetchLatest = useCallback(async () => {
    if (!getCitizenToken() || !hasRole("CITIZEN")) return
    if (document.visibilityState === "hidden") return
    if (inFlightRef.current) return

    inFlightRef.current = true
    const controller = new AbortController()
    abortRef.current = controller
    try {
      const res = await getNotifications({ page: 0, size: 10, unreadOnly: false, signal: controller.signal })
      setItems(Array.isArray(res?.notifications) ? res.notifications : [])
      setUnreadCount(typeof res?.unreadCount === "number" ? res.unreadCount : 0)
    } catch (err) {
      if (err?.name !== "AbortError" && err?.status === 401) {
        setItems([])
        setUnreadCount(0)
      }
    } finally {
      inFlightRef.current = false
    }
  }, [])

  useEffect(() => {
    if (!canPoll) return undefined

    setLoading(true)
    fetchLatest().finally(() => setLoading(false))

    let intervalId = null
    const startPolling = () => {
      if (intervalId) return
      intervalId = setInterval(() => {
        if (document.visibilityState === "visible") fetchLatest()
      }, POLL_INTERVAL_MS)
    }
    const stopPolling = () => {
      if (intervalId) {
        clearInterval(intervalId)
        intervalId = null
      }
    }

    // Prefer fetch-based scoped SSE; fall back to 30s polling only while SSE is disconnected.
    const disconnectSse = connectScopedSse("/events/citizen", {
      onEvent: () => fetchLatest(),
      onStatusChange: (status) => {
        if (status === "connected") stopPolling()
        else if (status === "fallback" || status === "disconnected") startPolling()
      },
      onRevoked: () => stopPolling(),
    })

    const onVisibility = () => {
      if (document.visibilityState === "visible") fetchLatest()
    }
    document.addEventListener("visibilitychange", onVisibility)

    return () => {
      disconnectSse()
      stopPolling()
      document.removeEventListener("visibilitychange", onVisibility)
      if (abortRef.current) abortRef.current.abort()
    }
  }, [canPoll, fetchLatest])

  useEffect(() => {
    if (!open) return undefined
    const onOutside = (e) => {
      if (dropdownRef.current && !dropdownRef.current.contains(e.target)) setOpen(false)
    }
    document.addEventListener("mousedown", onOutside)
    return () => document.removeEventListener("mousedown", onOutside)
  }, [open])

  if (!canPoll) return null

  const handleMarkRead = async (n, navigateAfter = false) => {
    if (!n.readAt) {
      try {
        const res = await markNotificationRead(n.id)
        const updated = res?.notification
        setItems((prev) => prev.map((it) => (it.id === n.id ? (updated || { ...it, readAt: new Date().toISOString() }) : it)))
        setUnreadCount((c) => Math.max(0, c - 1))
      } catch { /* ignore */ }
    }
    if (navigateAfter && n.applicationId) {
      setOpen(false)
      nav(`/citizen/applications/${encodeURIComponent(n.applicationId)}`)
    }
  }

  return (
    <div className="relative" ref={dropdownRef}>
      <button
        type="button"
        onClick={() => {
          const next = !open
          setOpen(next)
          if (next) fetchLatest()
        }}
        aria-label={`Notifications${unreadCount > 0 ? ` (${unreadCount} unread)` : ""}`}
        title="Notifications"
        className="relative w-9 h-9 rounded-full border border-slate-200 dark:border-night-border flex items-center justify-center text-slate-600 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-night-elevated transition-colors"
      >
        <Bell size={15} />
        {unreadCount > 0 && (
          <span className="absolute -top-1 -right-1 min-w-[18px] h-[18px] px-1 rounded-full bg-rose-600 text-white text-[10px] font-bold flex items-center justify-center leading-none">
            {unreadCount > 99 ? "99+" : unreadCount}
          </span>
        )}
      </button>

      {open && (
        <div className="absolute right-0 mt-2 w-80 sm:w-96 bg-white dark:bg-night-surface border border-slate-200 dark:border-night-border rounded-2xl shadow-xl z-50 overflow-hidden">
          <div className="px-4 py-3 border-b border-slate-100 dark:border-night-border flex items-center justify-between">
            <span className="text-xs font-bold text-[#0f2140] dark:text-white">
              Notifications {unreadCount > 0 ? `(${unreadCount} unread)` : ""}
            </span>
            <span className="text-[10px] text-slate-400">Auto-refreshes every 30s</span>
          </div>

          <div className="max-h-80 overflow-y-auto divide-y divide-slate-100 dark:divide-night-border">
            {loading && items.length === 0 ? (
              <div className="p-4 text-xs text-slate-500 text-center">Loading notifications...</div>
            ) : items.length === 0 ? (
              <div className="p-6 text-xs text-slate-500 text-center">No notifications yet.</div>
            ) : (
              items.map((n) => (
                <div
                  key={n.id}
                  className={cn(
                    "p-3.5 text-xs flex gap-2.5 items-start transition-colors",
                    !n.readAt ? "bg-blue-50/60 dark:bg-blue-950/20" : "bg-white dark:bg-night-surface"
                  )}
                >
                  {iconFor(n.notificationType)}
                  <button
                    type="button"
                    onClick={() => handleMarkRead(n, true)}
                    className="flex-1 text-left min-w-0"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-bold text-[#0f2140] dark:text-white">{n.serviceCode}</span>
                      <span className="text-[10px] font-mono text-slate-400">
                        {n.createdAt ? new Date(n.createdAt).toLocaleString() : ""}
                      </span>
                    </div>
                    <p className="text-slate-600 dark:text-slate-300 mt-0.5 leading-snug">{n.message}</p>
                  </button>
                  {!n.readAt && (
                    <button
                      type="button"
                      onClick={() => handleMarkRead(n, false)}
                      title="Mark as read"
                      aria-label="Mark notification as read"
                      className="p-1 rounded hover:bg-slate-200 dark:hover:bg-slate-700 text-slate-500 shrink-0"
                    >
                      <Check size={12} />
                    </button>
                  )}
                </div>
              ))
            )}
          </div>
        </div>
      )}
    </div>
  )
}
