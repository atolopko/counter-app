import { RefreshCw } from 'lucide-react';
import React from 'react';
import type { WebUserDto } from '../lib/types';
import { AccountMenu } from './AccountMenu';

export function TopBar({
  user,
  onRefresh,
  isRefreshing = false,
  onSignOut,
  syncStatusSlot
}: {
  user: WebUserDto;
  onRefresh: () => void;
  isRefreshing?: boolean;
  onSignOut: () => void;
  syncStatusSlot?: React.ReactNode;
}) {
  return (
    <header className="sticky top-0 z-20 h-14 bg-[var(--m3-surface)]/95 backdrop-blur border-b border-[var(--m3-outline-variant)]/40">
      <div className="max-w-2xl mx-auto h-full px-4 relative flex items-center justify-between">
        <div className="w-20" aria-hidden="true" />

        <h1 className="absolute left-1/2 -translate-x-1/2 text-lg font-bold tracking-tight pointer-events-none">
          Count It!
        </h1>

        <div className="flex items-center gap-1">
          {syncStatusSlot}
          <button
            type="button"
            onClick={onRefresh}
            disabled={isRefreshing}
            aria-label="Refresh"
            className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] disabled:opacity-50 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
          >
            <RefreshCw className={`w-5 h-5 ${isRefreshing ? 'animate-spin' : ''}`} />
          </button>
          <AccountMenu user={user} onSignOut={onSignOut} />
        </div>
      </div>
    </header>
  );
}
