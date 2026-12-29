import { AlertTriangle } from 'lucide-react';
import { useAuth } from '../context/AuthContext';

export function NonProdBanner() {
  const { mode } = useAuth();
  const appEnv = (import.meta.env.VITE_APP_ENV || '').trim().toLowerCase();
  const isNonProd = mode === 'dev' || (Boolean(appEnv) && appEnv !== 'prod');

  if (!isNonProd) {
    return null;
  }

  const envLabel = mode === 'dev' ? 'LOCAL DEV' : appEnv.toUpperCase();
  const authLabel = mode === 'dev' ? 'X-Dev-User-Email' : 'Firebase';

  return (
    <div
      role="status"
      className="w-full bg-amber-400 text-amber-950 px-4 py-1.5 text-xs font-semibold flex items-center justify-center gap-2 border-b border-amber-500/40"
    >
      <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
      <span>
        {envLabel} ENVIRONMENT · Auth: {authLabel}
      </span>
    </div>
  );
}
