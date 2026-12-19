export default function EmptyState({
  icon: Icon,
  title,
  description,
  action,
}) {
  return (
    <div className="flex flex-col items-center justify-center text-center py-10 px-6 bg-white dark:bg-night-surface border border-dashed border-slate-200 dark:border-night-border rounded-2xl">
      {Icon && (
        <div className="w-12 h-12 rounded-2xl bg-slate-100 dark:bg-night-elevated text-slate-400 dark:text-slate-500 flex items-center justify-center mb-3">
          <Icon size={22} />
        </div>
      )}
      <h3 className="text-sm font-semibold text-slate-800 dark:text-slate-100">{title}</h3>
      {description && (
        <p className="text-xs text-slate-500 dark:text-slate-400 mt-1 max-w-sm leading-relaxed">
          {description}
        </p>
      )}
      {action && <div className="mt-4">{action}</div>}
    </div>
  )
}
