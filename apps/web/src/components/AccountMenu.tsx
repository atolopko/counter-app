import { LogOut, Shield, Users } from 'lucide-react';
import { useEffect, useRef, useState } from 'react';
import type { WebUserDto } from '../lib/types';
import { APP_VERSION } from '../lib/version';
import { AdminUsersModal } from './AdminUsersModal';

export function AccountMenu({
  user,
  onSignOut
}: {
  user: WebUserDto;
  onSignOut: () => void;
}) {
  const [open, setOpen] = useState(false);
  const [adminModalOpen, setAdminModalOpen] = useState(false);
  const containerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;

    const handlePointerDown = (e: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setOpen(false);
      }
    };

    document.addEventListener('mousedown', handlePointerDown);
    window.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  const displayLabel = user.displayName || user.email;
  const initial = displayLabel.trim().charAt(0).toUpperCase() || '?';

  return (
    <>
      <div ref={containerRef} className="relative">
      <button
        type="button"
        onClick={() => setOpen((prev) => !prev)}
        aria-label="Account"
        aria-expanded={open}
        aria-haspopup="menu"
        className="w-9 h-9 rounded-full flex items-center justify-center bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] font-semibold text-sm hover:opacity-90 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition overflow-hidden"
      >
        {user.avatarUrl ? (
          <img
            src={user.avatarUrl}
            alt={displayLabel}
            referrerPolicy="no-referrer"
            className="w-full h-full object-cover"
          />
        ) : (
          <span>{initial}</span>
        )}
      </button>

      {open && (
        <div
          role="menu"
          className="absolute right-0 mt-2 w-64 rounded-2xl bg-[var(--m3-surface-modal)] text-[var(--m3-on-surface)] border border-[var(--m3-outline-variant)]/50 shadow-xl py-2 z-40"
        >
          <div className="px-4 py-2.5 border-b border-[var(--m3-outline-variant)]/40">
            <div className="flex items-center justify-between gap-2">
              <p className="text-sm font-semibold truncate">{displayLabel}</p>
              {user.isAdmin && (
                <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] text-[10px] font-semibold shrink-0">
                  <Shield className="w-3 h-3" />
                  Admin
                </span>
              )}
            </div>
            <p className="text-xs text-[var(--m3-on-surface-variant)] truncate mt-0.5">
              {user.email}
            </p>
          </div>

          <div className="py-1">
            {user.isAdmin && (
              <button
                type="button"
                role="menuitem"
                onClick={() => {
                  setOpen(false);
                  setAdminModalOpen(true);
                }}
                className="w-full px-4 py-2 text-left text-sm flex items-center gap-2.5 text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
              >
                <Users className="w-4 h-4 text-[var(--m3-on-surface-variant)]" />
                <span>Manage Users (Allowlist)</span>
              </button>
            )}
            <button
              type="button"
              role="menuitem"
              onClick={() => {
                setOpen(false);
                onSignOut();
              }}
              className="w-full px-4 py-2 text-left text-sm flex items-center gap-2.5 text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
            >
              <LogOut className="w-4 h-4 text-[var(--m3-on-surface-variant)]" />
              <span>Sign out</span>
            </button>
          </div>

          <div className="px-4 pt-2 pb-1 border-t border-[var(--m3-outline-variant)]/40">
            <p className="font-mono text-[11px] text-[var(--m3-on-surface-variant)] truncate">
              {APP_VERSION}
            </p>
          </div>
        </div>
      )}
    </div>

      {user.isAdmin && adminModalOpen && (
        <AdminUsersModal
          open={adminModalOpen}
          currentUser={user}
          onClose={() => setAdminModalOpen(false)}
        />
      )}
    </>
  );
}
