import { useIsFetching, useQuery, useQueryClient } from '@tanstack/react-query';
import { NonProdBanner } from './components/NonProdBanner';
import { SignInScreen } from './components/SignInScreen';
import { TopBar } from './components/TopBar';
import { useAuth } from './context/AuthContext';
import { useToast } from './context/ToastContext';
import { ApiError, api } from './lib/api';
import { HomePage } from './pages/HomePage';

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
  const queryClient = useQueryClient();
  const { notify } = useToast();
  const isCountersFetching = useIsFetching({ queryKey: ['counters'] });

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

  const { user } = meQ.data;

  return (
    <div className="min-h-screen bg-[var(--m3-bg)] text-[var(--m3-on-surface)] flex flex-col">
      <TopBar
        user={user}
        isRefreshing={isCountersFetching > 0}
        onRefresh={() => void queryClient.invalidateQueries({ queryKey: ['counters'] })}
        onSignOut={() => void auth.logout()}
      />

      <NonProdBanner />

      <HomePage
        onNavigateToLogs={() => {
          notify('Counter logs view will be available soon.', 'info');
        }}
      />
    </div>
  );
}
