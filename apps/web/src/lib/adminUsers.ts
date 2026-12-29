import { formatUndoTimestamp } from './dateHelpers';

const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

/**
 * Normalizes an invite email by trimming surrounding whitespace and lowercasing.
 */
export function normalizeInviteEmail(email: string): string {
  return email.trim().toLowerCase();
}

/**
 * Returns true if the given email address is syntactically valid after normalization.
 */
export function isValidEmail(email: string): boolean {
  const normalized = normalizeInviteEmail(email);
  return normalized.length > 0 && normalized.length <= 254 && EMAIL_REGEX.test(normalized);
}

/**
 * Self-deactivation guardrail: an admin cannot toggle active status on their own account.
 */
export function canToggleUserActive(currentUserId: string, targetUserId: string): boolean {
  return currentUserId !== targetUserId;
}

/**
 * Self-demotion guardrail: an admin cannot toggle admin role on their own account.
 */
export function canToggleUserAdmin(currentUserId: string, targetUserId: string): boolean {
  return currentUserId !== targetUserId;
}

/**
 * Formats a user's lastSeenAt ISO timestamp in local time, or returns "Never signed in".
 */
export function formatLastSeen(lastSeenAt?: string | null): string {
  if (!lastSeenAt) return 'Never signed in';
  const ms = Date.parse(lastSeenAt);
  if (Number.isNaN(ms)) return 'Never signed in';
  return formatUndoTimestamp(ms);
}
