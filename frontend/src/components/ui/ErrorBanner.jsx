import { AlertCircle, RotateCcw } from "lucide-react"
import Button from "./Button"

export default function ErrorBanner({ message, onRetry, retryLabel = "Retry" }) {
  return (
    <div
      role="alert"
      aria-live="polite"
      className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 p-4 rounded-xl bg-rose-50 dark:bg-rose-950/30 border border-rose-200 dark:border-rose-900/70 text-rose-700 dark:text-rose-300"
    >
      <div className="flex items-start gap-2.5 text-sm">
        <AlertCircle size={18} className="shrink-0 mt-0.5" />
        <span className="leading-relaxed">{message}</span>
      </div>
      {onRetry && (
        <Button variant="dangerOutline" size="xs" onClick={onRetry} className="shrink-0 self-start sm:self-center">
          <RotateCcw size={13} />
          {retryLabel}
        </Button>
      )}
    </div>
  )
}
