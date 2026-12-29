import { useState } from 'react';
import { BarChart3, ShieldCheck } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { APP_VERSION } from '../lib/version';

export function SignInScreen({
  apiErrorMessage,
  onSignOut,
  onDevRetry
}: {
  apiErrorMessage?: string | null;
  onSignOut?: () => void;
  onDevRetry?: () => void;
}) {
  const { mode, signInWithGoogle, signInDev, error } = useAuth();
  const [devEmailInput, setDevEmailInput] = useState(
    import.meta.env.VITE_DEV_DEFAULT_EMAIL || 'atolopko@gmail.com'
  );

  return (
    <div className="min-h-screen flex items-center justify-center p-4 bg-[var(--m3-bg)] text-[var(--m3-on-surface)]">
      <div className="w-full max-w-md rounded-2xl bg-[var(--m3-surface-card)] border border-[var(--m3-outline-variant)]/50 shadow-lg p-7 space-y-6">
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-xl bg-[var(--m3-primary)] text-[var(--m3-on-primary)] flex items-center justify-center shrink-0">
            <BarChart3 className="w-5 h-5" />
          </div>
          <div>
            <h1 className="text-lg font-bold tracking-tight">Count It!</h1>
            <p className="text-xs text-[var(--m3-on-surface-variant)]">
              Cloud-synced counter &amp; event tracker
            </p>
          </div>
        </div>

        {(error || apiErrorMessage) && (
          <div
            role="alert"
            className="p-3 rounded-xl bg-[var(--m3-error-container)] border border-[var(--m3-error)]/30 text-xs text-[var(--m3-on-error-container)]"
          >
            {apiErrorMessage || error}
          </div>
        )}

        {mode === 'firebase' ? (
          <div className="space-y-3">
            <button
              type="button"
              onClick={() => void signInWithGoogle()}
              className="w-full py-2.5 px-4 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] font-semibold text-sm transition cursor-pointer"
            >
              Sign in with Google
            </button>
            <p className="text-xs text-[var(--m3-on-surface-variant)] flex items-center gap-1.5">
              <ShieldCheck className="w-4 h-4 shrink-0 text-[var(--goal-daily)]" />
              Restricted to allowlisted Google accounts.
            </p>
          </div>
        ) : (
          <form
            onSubmit={(e) => {
              e.preventDefault();
              if (devEmailInput.trim()) {
                signInDev(devEmailInput);
                onDevRetry?.();
              }
            }}
            className="space-y-3"
          >
            <label className="block text-xs font-medium text-[var(--m3-on-surface-variant)]">
              Local Dev Email (<code>VITE_AUTH_MODE=dev</code>)
              <input
                type="email"
                required
                value={devEmailInput}
                onChange={(e) => setDevEmailInput(e.target.value)}
                className="mt-1.5 w-full px-3 py-2 rounded-xl border border-[var(--m3-outline)]/60 bg-[var(--m3-surface)] text-[var(--m3-on-surface)] text-sm focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
              />
            </label>
            <button
              type="submit"
              className="w-full py-2.5 px-4 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] font-semibold text-sm transition cursor-pointer"
            >
              Continue in Local Dev Mode
            </button>
          </form>
        )}

        {(apiErrorMessage || onSignOut) && (
          <div className="pt-3 border-t border-[var(--m3-outline-variant)]/50 flex items-center justify-center gap-4">
            {apiErrorMessage && onDevRetry && (
              <button
                type="button"
                onClick={onDevRetry}
                className="text-xs font-semibold text-[var(--m3-primary)] hover:underline cursor-pointer"
              >
                Retry
              </button>
            )}
            {onSignOut && (
              <button
                type="button"
                onClick={onSignOut}
                className="text-xs text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] hover:underline cursor-pointer"
              >
                Sign out and switch account
              </button>
            )}
          </div>
        )}

        <div className="pt-1 text-center font-mono text-[11px] text-[var(--m3-on-surface-variant)]/70">
          {APP_VERSION}
        </div>
      </div>
    </div>
  );
}
