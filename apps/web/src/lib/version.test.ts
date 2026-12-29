import { describe, expect, it } from 'vitest';
import { formatAppVersion } from './version';

describe('formatAppVersion', () => {
  it('returns unknown when sha is empty or missing', () => {
    expect(formatAppVersion()).toBe('unknown');
    expect(formatAppVersion(null, 'main')).toBe('unknown');
    expect(formatAppVersion('   ', 'feat/test')).toBe('unknown');
  });

  it('truncates sha to 8 chars and omits main or HEAD branch', () => {
    expect(formatAppVersion('abcdef1234567890', 'main')).toBe('abcdef12');
    expect(formatAppVersion('abcdef1234567890', 'HEAD')).toBe('abcdef12');
    expect(formatAppVersion('abcdef1234567890', '')).toBe('abcdef12');
    expect(formatAppVersion('abcdef1234567890')).toBe('abcdef12');
  });

  it('includes feature or release branch prefix when not main/HEAD', () => {
    expect(formatAppVersion('abcdef1234567890', 'feat/issue-38-web-scaffold')).toBe(
      'feat/issue-38-web-scaffold@abcdef12'
    );
    expect(formatAppVersion('  aa2cdf6999  ', '  v2.2  ')).toBe('v2.2@aa2cdf69');
  });
});
