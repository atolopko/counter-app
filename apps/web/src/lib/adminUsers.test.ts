import { describe, expect, it } from 'vitest';
import {
  canToggleUserActive,
  canToggleUserAdmin,
  formatLastSeen,
  isValidEmail,
  normalizeInviteEmail
} from './adminUsers';
import { formatUndoTimestamp } from './dateHelpers';

describe('adminUsers', () => {
  it('normalizes invite emails by trimming and lowercasing', () => {
    expect(normalizeInviteEmail('  Alice.Example@Gmail.COM \n')).toBe('alice.example@gmail.com');
    expect(normalizeInviteEmail('')).toBe('');
  });

  it('validates email addresses after normalization', () => {
    expect(isValidEmail('user@example.com')).toBe(true);
    expect(isValidEmail('  User+tag@Sub.Example.ORG  ')).toBe(true);
    expect(isValidEmail('')).toBe(false);
    expect(isValidEmail('   ')).toBe(false);
    expect(isValidEmail('not-an-email')).toBe(false);
    expect(isValidEmail('missing-domain@')).toBe(false);
    expect(isValidEmail('@missing-local.com')).toBe(false);
    expect(isValidEmail('has space@example.com')).toBe(false);
    expect(isValidEmail('user@localhost')).toBe(false);
  });

  it('disallows self-deactivation and allows toggling other users', () => {
    expect(canToggleUserActive('user-1', 'user-1')).toBe(false);
    expect(canToggleUserActive('user-1', 'user-2')).toBe(true);
  });

  it('disallows self-demotion and allows toggling admin on other users', () => {
    expect(canToggleUserAdmin('user-1', 'user-1')).toBe(false);
    expect(canToggleUserAdmin('user-1', 'user-2')).toBe(true);
  });

  it('formats lastSeenAt or returns "Never signed in"', () => {
    expect(formatLastSeen(null)).toBe('Never signed in');
    expect(formatLastSeen(undefined)).toBe('Never signed in');
    expect(formatLastSeen('')).toBe('Never signed in');
    expect(formatLastSeen('not-a-timestamp')).toBe('Never signed in');

    const iso = '2026-12-28T21:35:00.000Z';
    const expected = formatUndoTimestamp(Date.parse(iso));
    expect(formatLastSeen(iso)).toBe(expected);
  });
});
