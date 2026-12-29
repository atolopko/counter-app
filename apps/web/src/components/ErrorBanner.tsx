import { AlertCircle, X } from 'lucide-react';

export function ErrorBanner({
  message,
  onRetry,
  onDismiss
}: {
  message: string;
  onRetry?: () => void;
  onDismiss?: () => void;
}) {
  return (
    <div
      role="alert"
      className="rounded-xl bg-[var(--m3-error-container)] text-[var(--m3-on-error-container)] border border-[var(--m3-error)]/30 px-4 py-3 flex items-center justify-between gap-3 text-sm"
    >
      <div className="flex items-center gap-2.5 min-w-0">
        <AlertCircle className="w-4 h-4 shrink-0 text-[var(--m3-error)]" />
        <span className="break-words">{message}</span>
      </div>
      <div className="flex items-center gap-2 shrink-0">
        {onRetry && (
          <button
            type="button"
            onClick={onRetry}
            className="px-2.5 py-1 rounded-lg bg-[var(--m3-error)] text-white text-xs font-semibold hover:opacity-90 cursor-pointer transition"
          >
            Retry
          </button>
        )}
        {onDismiss && (
          <button
            type="button"
            onClick={onDismiss}
            aria-label="Dismiss error"
            className="p-1 rounded-lg hover:bg-black/10 cursor-pointer transition"
          >
            <X className="w-4 h-4" />
          </button>
        )}
      </div>
    </div>
  );
}
