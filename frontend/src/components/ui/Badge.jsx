import { cn } from "../../utils/cn"

const TONES = {
  success:
    "bg-emerald-50 dark:bg-emerald-950/50 text-[#15803D] dark:text-emerald-300 border-emerald-200 dark:border-emerald-800/80",
  warning:
    "bg-orange-50 dark:bg-orange-950/50 text-[#EA580C] dark:text-orange-300 border-orange-200 dark:border-orange-800/80",
  accent:
    "bg-orange-50 dark:bg-orange-950/50 text-[#EA580C] dark:text-orange-300 border-orange-200 dark:border-orange-800/80",
  error:
    "bg-rose-50 dark:bg-rose-950/50 text-rose-700 dark:text-rose-300 border-rose-200 dark:border-rose-800/80",
  info:
    "bg-blue-50 dark:bg-blue-950/50 text-[#1A56DB] dark:text-blue-300 border-blue-200 dark:border-blue-800/80",
  admin:
    "bg-violet-50 dark:bg-violet-950/50 text-violet-700 dark:text-violet-300 border-violet-200 dark:border-violet-800/80",
  teal:
    "bg-teal-50 dark:bg-teal-950/50 text-teal-700 dark:text-teal-300 border-teal-200 dark:border-teal-800/80",
  neutral:
    "bg-slate-100 dark:bg-night-elevated text-slate-600 dark:text-slate-300 border-slate-200 dark:border-night-border",
}

const DOT_TONES = {
  success: "bg-[#15803D]",
  warning: "bg-[#F97316]",
  accent: "bg-[#EA580C]",
  error: "bg-rose-500",
  info: "bg-[#1A56DB]",
  admin: "bg-violet-500",
  teal: "bg-teal-500",
  neutral: "bg-slate-400",
}

export default function Badge({
  tone = "neutral",
  dot = false,
  pulse = false,
  className = "",
  children,
}) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1.5 text-[11px] font-semibold px-2.5 py-0.5 rounded-full border whitespace-nowrap",
        TONES[tone] || TONES.neutral,
        className
      )}
    >
      {dot && (
        <span className="relative flex h-1.5 w-1.5 shrink-0">
          {pulse && (
            <span
              className={cn(
                "animate-ping absolute inline-flex h-full w-full rounded-full opacity-75",
                DOT_TONES[tone] || DOT_TONES.neutral
              )}
            />
          )}
          <span
            className={cn(
              "relative inline-flex rounded-full h-1.5 w-1.5",
              DOT_TONES[tone] || DOT_TONES.neutral
            )}
          />
        </span>
      )}
      {children}
    </span>
  )
}
