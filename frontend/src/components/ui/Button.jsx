import { Loader2 } from "lucide-react"
import { cn } from "../../utils/cn"

const VARIANTS = {
  primary:
    "bg-[#1A56DB] dark:bg-blue-600 text-white hover:bg-[#1E40AF] dark:hover:bg-blue-500 shadow-sm",
  accent:
    "bg-[#EA580C] text-white hover:bg-[#C2410C] shadow-sm",
  success:
    "bg-[#15803D] text-white hover:bg-[#166534] shadow-sm",
  admin:
    "bg-violet-700 dark:bg-violet-600 text-white hover:bg-violet-800 dark:hover:bg-violet-500 shadow-sm",
  secondary:
    "bg-white dark:bg-night-elevated text-[#0F172A] dark:text-slate-100 border border-slate-200 dark:border-night-border hover:bg-slate-50 dark:hover:bg-slate-800 shadow-sm",
  outline:
    "bg-transparent text-[#1A56DB] dark:text-blue-400 border-2 border-[#1A56DB] dark:border-blue-500 hover:bg-blue-50 dark:hover:bg-night-elevated",
  ghost:
    "bg-transparent text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-night-elevated",
  danger:
    "bg-rose-600 text-white hover:bg-rose-700 shadow-sm",
  dangerOutline:
    "bg-transparent text-rose-600 dark:text-rose-400 border border-rose-200 dark:border-rose-900/70 hover:bg-rose-50 dark:hover:bg-rose-950/40",
}

const SIZES = {
  xs: "px-2.5 py-1 text-xs rounded-lg gap-1.5",
  sm: "px-3.5 py-2 text-xs font-semibold rounded-xl gap-1.5",
  md: "px-4 py-2.5 text-sm font-semibold rounded-xl gap-2",
  lg: "px-5 py-3.5 text-sm font-semibold rounded-xl gap-2",
}

export default function Button({
  variant = "primary",
  size = "md",
  loading = false,
  disabled = false,
  type = "button",
  className = "",
  children,
  ...props
}) {
  return (
    <button
      type={type}
      disabled={disabled || loading}
      className={cn(
        "inline-flex items-center justify-center transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#1A56DB] focus-visible:ring-offset-2 dark:focus-visible:ring-offset-night-bg active:scale-[0.98] disabled:opacity-50 disabled:pointer-events-none",
        VARIANTS[variant] || VARIANTS.primary,
        SIZES[size] || SIZES.md,
        className
      )}
      {...props}
    >
      {loading && <Loader2 size={15} className="animate-spin shrink-0" />}
      {children}
    </button>
  )
}
