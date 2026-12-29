import React, { createContext, useCallback, useContext, useRef, useState } from 'react';

export interface ToastAction {
  label: string;
  onClick: () => void | Promise<void>;
}

export interface ToastOptions {
  tone?: 'info' | 'success' | 'error';
  action?: ToastAction;
  durationMs?: number;
}

interface ToastItem {
  id: number;
  message: string;
  tone: 'info' | 'success' | 'error';
  action?: ToastAction;
  actionPending?: boolean;
}

interface ToastContextValue {
  notify: (message: string, toneOrOptions?: 'info' | 'success' | 'error' | ToastOptions) => void;
}

const ToastContext = createContext<ToastContextValue | null>(null);

export function ToastProvider({ children }: { children: React.ReactNode }) {
  const [toasts, setToasts] = useState<ToastItem[]>([]);
  const timersRef = useRef<Map<number, ReturnType<typeof setTimeout>>>(new Map());

  const dismiss = useCallback((id: number) => {
    const timer = timersRef.current.get(id);
    if (timer) {
      clearTimeout(timer);
      timersRef.current.delete(id);
    }
    setToasts((prev) => prev.filter((t) => t.id !== id));
  }, []);

  const notify = useCallback(
    (message: string, toneOrOptions: 'info' | 'success' | 'error' | ToastOptions = 'success') => {
      const opts: ToastOptions =
        typeof toneOrOptions === 'string' ? { tone: toneOrOptions } : toneOrOptions;
      const tone = opts.tone ?? 'success';
      const action = opts.action;
      const durationMs = opts.durationMs ?? (action ? 7000 : 4500);

      const id = Date.now() + Math.random();
      setToasts((prev) => [...prev.slice(-3), { id, message, tone, action }]);
      const timer = setTimeout(() => {
        timersRef.current.delete(id);
        setToasts((prev) => prev.filter((t) => t.id !== id));
      }, durationMs);
      timersRef.current.set(id, timer);
    },
    []
  );

  const handleAction = useCallback(
    async (toast: ToastItem) => {
      if (!toast.action || toast.actionPending) return;
      const timer = timersRef.current.get(toast.id);
      if (timer) {
        clearTimeout(timer);
        timersRef.current.delete(toast.id);
      }
      setToasts((prev) =>
        prev.map((t) => (t.id === toast.id ? { ...t, actionPending: true } : t))
      );
      try {
        await toast.action.onClick();
      } finally {
        dismiss(toast.id);
      }
    },
    [dismiss]
  );

  return (
    <ToastContext.Provider value={{ notify }}>
      {children}
      <div className="fixed bottom-4 right-4 z-50 flex flex-col gap-2 max-w-md">
        {toasts.map((t) => (
          <div
            key={t.id}
            role="status"
            className={`px-4 py-3 rounded-xl shadow-lg border text-xs font-medium flex items-center justify-between gap-3 ${
              t.tone === 'error'
                ? 'bg-[var(--m3-error-container)] border-[var(--m3-error)]/40 text-[var(--m3-on-error-container)]'
                : t.tone === 'success'
                  ? 'bg-[var(--m3-surface-elevated)] border-[var(--m3-primary)]/40 text-[var(--m3-on-surface)]'
                  : 'bg-[var(--m3-surface-elevated)] border-[var(--m3-outline-variant)] text-[var(--m3-on-surface)]'
            }`}
          >
            <span className="leading-snug">{t.message}</span>
            <div className="flex items-center gap-2 shrink-0">
              {t.action && (
                <button
                  type="button"
                  disabled={t.actionPending}
                  onClick={() => void handleAction(t)}
                  className="px-2.5 py-1 rounded-lg bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 text-[var(--m3-on-primary)] text-xs font-semibold cursor-pointer transition"
                >
                  {t.actionPending ? 'Working...' : t.action.label}
                </button>
              )}
              <button
                type="button"
                onClick={() => dismiss(t.id)}
                className="text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] cursor-pointer"
                aria-label="Dismiss notification"
              >
                ✕
              </button>
            </div>
          </div>
        ))}
      </div>
    </ToastContext.Provider>
  );
}

export function useToast() {
  const ctx = useContext(ToastContext);
  if (!ctx) throw new Error('useToast must be used inside ToastProvider');
  return ctx;
}
