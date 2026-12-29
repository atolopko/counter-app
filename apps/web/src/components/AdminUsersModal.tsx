import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Check, Pencil, Shield, UserPlus, X } from 'lucide-react';
import React, { useState } from 'react';
import { useToast } from '../context/ToastContext';
import {
  canToggleUserActive,
  canToggleUserAdmin,
  formatLastSeen,
  isValidEmail,
  normalizeInviteEmail
} from '../lib/adminUsers';
import { ApiError, api } from '../lib/api';
import type { InviteUserRequest, UpdateUserRequest, WebUserDto } from '../lib/types';
import { ModalBackdrop } from './ModalBackdrop';

export function AdminUsersModal({
  open,
  currentUser,
  onClose
}: {
  open: boolean;
  currentUser: WebUserDto;
  onClose: () => void;
}) {
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const [editingUserId, setEditingUserId] = useState<string | null>(null);
  const [editingName, setEditingName] = useState('');

  const [inviteEmail, setInviteEmail] = useState('');
  const [inviteDisplayName, setInviteDisplayName] = useState('');
  const [inviteIsAdmin, setInviteIsAdmin] = useState(false);

  const usersQuery = useQuery({
    queryKey: ['admin-users'],
    queryFn: () => api.listUsers(),
    enabled: open && currentUser.isAdmin,
    staleTime: 15_000
  });

  const updateUserMutation = useMutation({
    mutationFn: ({ userId, body }: { userId: string; body: UpdateUserRequest }) =>
      api.updateUser(userId, body),
    onSuccess: (updated) => {
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] });
      if (updated.id === currentUser.id) {
        void queryClient.invalidateQueries({ queryKey: ['me'] });
      }
      setEditingUserId(null);
      notify(`Updated ${updated.displayName || updated.email}`);
    },
    onError: (err) => {
      notify(err instanceof ApiError ? err.message : 'Failed to update user', 'error');
    }
  });

  const inviteUserMutation = useMutation({
    mutationFn: (body: InviteUserRequest) => api.inviteUser(body),
    onSuccess: (created) => {
      void queryClient.invalidateQueries({ queryKey: ['admin-users'] });
      setInviteEmail('');
      setInviteDisplayName('');
      setInviteIsAdmin(false);
      notify(`Invited ${created.email}`);
    },
    onError: (err) => {
      if (err instanceof ApiError && (err.status === 409 || err.code === 'CONFLICT')) {
        notify('A user with this email already exists', 'error');
        return;
      }
      notify(err instanceof ApiError ? err.message : 'Failed to invite user', 'error');
    }
  });

  if (!open) return null;

  const busy = updateUserMutation.isPending || inviteUserMutation.isPending;
  const users = usersQuery.data?.users ?? [];
  const normalizedEmail = normalizeInviteEmail(inviteEmail);
  const emailValid = isValidEmail(inviteEmail);

  const startRename = (user: WebUserDto) => {
    setEditingUserId(user.id);
    setEditingName(user.displayName ?? '');
  };

  const commitRename = (user: WebUserDto) => {
    const trimmed = editingName.trim();
    if (!trimmed || trimmed.length > 120) {
      notify('Display name must be between 1 and 120 characters', 'error');
      return;
    }
    if (trimmed === user.displayName) {
      setEditingUserId(null);
      return;
    }
    updateUserMutation.mutate({ userId: user.id, body: { displayName: trimmed } });
  };

  const handleInviteSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!emailValid || inviteUserMutation.isPending) return;
    const trimmedName = inviteDisplayName.trim();
    inviteUserMutation.mutate({
      email: normalizedEmail,
      ...(trimmedName ? { displayName: trimmedName } : {}),
      isAdmin: inviteIsAdmin
    });
  };

  return (
    <ModalBackdrop
      onClose={onClose}
      busy={busy}
      ariaLabelledBy="admin-users-modal-title"
      maxWidthClass="max-w-2xl"
    >
      <div className="flex flex-col max-h-[82vh]">
        <div className="flex items-center justify-between gap-3 pb-4 border-b border-[var(--m3-outline-variant)]/40">
          <div>
            <h2 id="admin-users-modal-title" className="text-lg font-semibold">
              Manage Users (Allowlist)
            </h2>
            <p className="text-xs text-[var(--m3-on-surface-variant)] mt-0.5">
              Control who can sign in and manage administrator access.
            </p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={busy}
            aria-label="Close"
            className="p-1.5 rounded-lg text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
          >
            <X className="w-4 h-4" />
          </button>
        </div>

        <div className="flex-1 overflow-y-auto py-4 space-y-2.5 min-h-[140px]">
          {usersQuery.isLoading ? (
            <p className="text-sm text-[var(--m3-on-surface-variant)] py-6 text-center">
              Loading allowlisted users...
            </p>
          ) : usersQuery.isError ? (
            <div className="rounded-xl border border-[var(--m3-error)]/40 bg-[var(--m3-error-container)] text-[var(--m3-on-error-container)] p-3 text-xs flex items-center justify-between gap-3">
              <span>
                {usersQuery.error instanceof ApiError
                  ? usersQuery.error.message
                  : 'Failed to load users'}
              </span>
              <button
                type="button"
                onClick={() => void usersQuery.refetch()}
                className="px-2.5 py-1 rounded-lg bg-[var(--m3-surface)] text-[var(--m3-on-surface)] font-medium cursor-pointer"
              >
                Retry
              </button>
            </div>
          ) : users.length === 0 ? (
            <p className="text-sm text-[var(--m3-on-surface-variant)] py-6 text-center">
              No allowlisted users found.
            </p>
          ) : (
            users.map((u) => {
              const isSelf = u.id === currentUser.id;
              const canToggleActive = canToggleUserActive(currentUser.id, u.id);
              const canToggleAdmin = canToggleUserAdmin(currentUser.id, u.id);
              const isEditing = editingUserId === u.id;

              return (
                <div
                  key={u.id}
                  className="rounded-xl border border-[var(--m3-outline-variant)]/50 bg-[var(--m3-surface)] px-3.5 py-3 flex flex-col sm:flex-row sm:items-center justify-between gap-3"
                >
                  <div className="min-w-0 flex-1">
                    {isEditing ? (
                      <div className="flex items-center gap-1.5">
                        <input
                          type="text"
                          value={editingName}
                          onChange={(e) => setEditingName(e.target.value)}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter') {
                              e.preventDefault();
                              commitRename(u);
                            } else if (e.key === 'Escape') {
                              e.stopPropagation();
                              setEditingUserId(null);
                            }
                          }}
                          maxLength={120}
                          autoFocus
                          aria-label={`Display name for ${u.email}`}
                          className="w-full max-w-xs px-2.5 py-1 rounded-lg bg-[var(--m3-surface-elevated)] border border-[var(--m3-outline-variant)] text-sm text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
                        />
                        <button
                          type="button"
                          onClick={() => commitRename(u)}
                          disabled={busy}
                          aria-label="Save display name"
                          className="p-1.5 rounded-lg bg-[var(--m3-primary)] text-[var(--m3-on-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 cursor-pointer"
                        >
                          <Check className="w-3.5 h-3.5" />
                        </button>
                        <button
                          type="button"
                          onClick={() => setEditingUserId(null)}
                          disabled={busy}
                          aria-label="Cancel rename"
                          className="p-1.5 rounded-lg border border-[var(--m3-outline-variant)] text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] cursor-pointer"
                        >
                          <X className="w-3.5 h-3.5" />
                        </button>
                      </div>
                    ) : (
                      <div className="flex items-center gap-1.5 flex-wrap">
                        <span className="text-sm font-semibold truncate">
                          {u.displayName || u.email}
                        </span>
                        {isSelf && (
                          <span className="text-[10px] font-medium px-1.5 py-0.5 rounded bg-[var(--m3-surface-elevated)] text-[var(--m3-on-surface-variant)]">
                            You
                          </span>
                        )}
                        <button
                          type="button"
                          onClick={() => startRename(u)}
                          disabled={busy}
                          title="Rename user"
                          aria-label={`Rename ${u.displayName || u.email}`}
                          className="p-1 rounded text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
                        >
                          <Pencil className="w-3 h-3" />
                        </button>
                      </div>
                    )}

                    <p className="text-xs text-[var(--m3-on-surface-variant)] truncate mt-0.5">
                      {u.email}
                    </p>
                    <p className="text-[11px] text-[var(--m3-on-surface-variant)] mt-1">
                      Last seen: {formatLastSeen(u.lastSeenAt)}
                    </p>
                  </div>

                  <div className="flex items-center gap-2 shrink-0 flex-wrap">
                    <span
                      className={`inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-semibold ${
                        u.isAdmin
                          ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)]'
                          : 'bg-[var(--m3-surface-elevated)] text-[var(--m3-on-surface-variant)]'
                      }`}
                    >
                      {u.isAdmin && <Shield className="w-3 h-3" />}
                      {u.isAdmin ? 'Admin' : 'Member'}
                    </span>

                    <span
                      className={`inline-flex items-center px-2 py-0.5 rounded-full text-[11px] font-semibold ${
                        u.isActive
                          ? 'bg-emerald-500/15 text-emerald-700 dark:text-emerald-300'
                          : 'bg-[var(--m3-error-container)] text-[var(--m3-on-error-container)]'
                      }`}
                    >
                      {u.isActive ? 'Active' : 'Disabled'}
                    </span>

                    <button
                      type="button"
                      disabled={busy || !canToggleAdmin}
                      title={
                        !canToggleAdmin
                          ? 'You cannot remove your own admin role'
                          : u.isAdmin
                            ? 'Demote to Member'
                            : 'Promote to Admin'
                      }
                      onClick={() =>
                        updateUserMutation.mutate({
                          userId: u.id,
                          body: { isAdmin: !u.isAdmin }
                        })
                      }
                      className="px-2.5 py-1 rounded-lg border border-[var(--m3-outline-variant)] text-xs font-medium text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-45 disabled:cursor-not-allowed cursor-pointer transition"
                    >
                      {u.isAdmin ? 'Remove Admin' : 'Make Admin'}
                    </button>

                    <button
                      type="button"
                      disabled={busy || !canToggleActive}
                      title={
                        !canToggleActive
                          ? 'You cannot deactivate your own account'
                          : u.isActive
                            ? 'Disable user access'
                            : 'Re-enable user access'
                      }
                      onClick={() =>
                        updateUserMutation.mutate({
                          userId: u.id,
                          body: { isActive: !u.isActive }
                        })
                      }
                      className="px-2.5 py-1 rounded-lg border border-[var(--m3-outline-variant)] text-xs font-medium text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-45 disabled:cursor-not-allowed cursor-pointer transition"
                    >
                      {u.isActive ? 'Disable' : 'Enable'}
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>

        <form
          onSubmit={handleInviteSubmit}
          className="pt-4 border-t border-[var(--m3-outline-variant)]/40 space-y-3"
        >
          <div className="flex items-center gap-2 text-sm font-semibold">
            <UserPlus className="w-4 h-4 text-[var(--m3-primary)]" />
            <span>Invite User</span>
          </div>

          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
            <div>
              <label
                htmlFor="invite-user-email"
                className="block text-xs font-medium text-[var(--m3-on-surface-variant)] mb-1"
              >
                Google Email *
              </label>
              <input
                id="invite-user-email"
                type="email"
                required
                value={inviteEmail}
                onChange={(e) => setInviteEmail(e.target.value)}
                placeholder="name@gmail.com"
                className="w-full px-3 py-2 rounded-xl bg-[var(--m3-surface)] border border-[var(--m3-outline-variant)] text-sm text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
              />
            </div>

            <div>
              <label
                htmlFor="invite-user-display-name"
                className="block text-xs font-medium text-[var(--m3-on-surface-variant)] mb-1"
              >
                Display Name (optional)
              </label>
              <input
                id="invite-user-display-name"
                type="text"
                maxLength={120}
                value={inviteDisplayName}
                onChange={(e) => setInviteDisplayName(e.target.value)}
                placeholder="Defaults to email prefix"
                className="w-full px-3 py-2 rounded-xl bg-[var(--m3-surface)] border border-[var(--m3-outline-variant)] text-sm text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)]"
              />
            </div>
          </div>

          <div className="flex items-center justify-between gap-3 pt-1">
            <label className="inline-flex items-center gap-2 text-xs font-medium text-[var(--m3-on-surface)] cursor-pointer select-none">
              <input
                type="checkbox"
                checked={inviteIsAdmin}
                onChange={(e) => setInviteIsAdmin(e.target.checked)}
                className="rounded border-[var(--m3-outline-variant)] text-[var(--m3-primary)] focus:ring-[var(--m3-primary)]"
              />
              <span>Grant Admin privileges</span>
            </label>

            <button
              type="submit"
              disabled={!emailValid || busy}
              className="px-4 py-2 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 disabled:cursor-not-allowed text-[var(--m3-on-primary)] text-sm font-semibold cursor-pointer transition"
            >
              {inviteUserMutation.isPending ? 'Inviting...' : 'Invite User'}
            </button>
          </div>
        </form>
      </div>
    </ModalBackdrop>
  );
}
