import { useQuery } from '@tanstack/react-query';
import { LogOut, Shield } from 'lucide-react';
import { NonProdBanner } from './components/NonProdBanner';
import { SignInScreen } from './components/SignInScreen';
import { useAuth } from './context/AuthContext';
import { ApiError, api } from './lib/api';
import { APP_VERSION } from './lib/version';

function formatMeError(err: unknown): string {
  if (err instanceof ApiError) {
    if (err.code === 'EMAIL_NOT_VERIFIED') {
      return `${err.message} Please verify your Google account email and try again.`;
    }
    return err.message;
  }
  return err instanceof Error ? err.message : 'Unable to connect to Count It! API.';
}

export function App() {
  const auth = useAuth();

  const meQ = useQuery({
    queryKey: ['me'],
    queryFn: () => api.getMe(),
    enabled: auth.isAuthenticated,
    staleTime: 60_000,
    retry: false
  });

  if (auth.loading) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-[var(--m3-bg)] text-[var(--m3-on-surface-variant)] text-sm">
        Checking sign-in...
      </div>
    );
  }

  if (!auth.isAuthenticated) {
    return <SignInScreen />;
  }

  if (meQ.isLoading) {
    return (
      <div className="min-h-screen flex items-center justify-center bg-[var(--m3-bg)] text-[var(--m3-on-surface-variant)] text-sm">
        Connecting to Count It!...
      </div>
    );
  }

  if (meQ.isError || !meQ.data) {
    return (
      <SignInScreen
        apiErrorMessage={formatMeError(meQ.error)}
        onSignOut={() => void auth.logout()}
        onDevRetry={() => void meQ.refetch()}
      />
    );
  }

  const { user, authMode } = meQ.data;

  return (
    <div className="min-h-screen bg-[var(--m3-bg)] text-[var(--m3-on-surface)] flex flex-col">
      <header className="sticky top-0 z-20 h-14 bg-[var(--m3-surface)]/95 backdrop-blur border-b border-[var(--m3-outline-variant)]/40">
        <div className="max-w-2xl mx-auto h-full px-4 flex items-center justify-between">
          <div className="w-20" />
          <h1 className="text-lg font-bold tracking-tight">Count It!</h1>
          <div className="w-20 flex justify-end">
            <button
              type="button"
              onClick={() => void auth.logout()}
              className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-lg text-xs font-medium text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] cursor-pointer transition"
              aria-label="Sign out"
            >
              <LogOut className="w-4 h-4" />
              <span>Sign Out</span>
            </button>
          </div>
        </div>
      </header>

      <NonProdBanner />

      <main className="flex-1 max-w-2xl w-full mx-auto px-4 py-8">
        <div className="rounded-2xl bg-[var(--m3-surface-card)] border border-[var(--m3-outline-variant)]/40 p-6 space-y-3 shadow-sm">
          <div className="flex items-center justify-between gap-3">
            <div>
              <p className="text-xs uppercase tracking-wider text-[var(--m3-on-surface-variant)] font-semibold">
                Signed in
              </p>
              <h2 className="text-base font-bold">{user.displayName || user.email}</h2>
              <p className="text-xs text-[var(--m3-on-surface-variant)]">{user.email}</p>
            </div>
            {user.isAdmin && (
              <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] text-xs font-semibold">
                <Shield className="w-3.5 h-3.5" />
                Admin
              </span>
            )}
          </div>
          <p className="text-xs text-[var(--m3-on-surface-variant)]">
            Authenticated via <code className="font-mono">{authMode}</code> · Build{' '}
            <code className="font-mono">{APP_VERSION}</code>
          </p>
          <p className="text-sm text-[var(--m3-on-surface-variant)] pt-2 border-t border-[var(--m3-outline-variant)]/40">
            Web workspace scaffold ready for Home Screen &amp; Counter Cards (Issue W2).
          </p>
        </div>
      </main>
    </div>
  );
}
