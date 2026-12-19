import { cn } from "../../utils/cn"

export default function Card({
  children,
  hover = false,
  padding = "p-5",
  className = "",
  ...props
}) {
  return (
    <div
      className={cn(
        "bg-white dark:bg-night-surface border border-slate-200/80 dark:border-night-border rounded-2xl shadow-soft",
        hover && "transition-all duration-200 hover:shadow-md hover:border-slate-300 dark:hover:border-slate-700 hover:-translate-y-0.5",
        padding,
        className
      )}
      {...props}
    >
      {children}
    </div>
  )
}
