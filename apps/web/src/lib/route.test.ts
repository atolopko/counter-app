import { describe, expect, it } from 'vitest';
import { buildLogsPath, parseAppRoute } from './route';

describe('route', () => {
  it('parses root path as home', () => {
    expect(parseAppRoute('/')).toEqual({ page: 'home' });
    expect(parseAppRoute('')).toEqual({ page: 'home' });
  });

  it('parses /counters/:id/logs as logs route', () => {
    expect(parseAppRoute('/counters/abc-123/logs')).toEqual({
      page: 'logs',
      counterId: 'abc-123'
    });
    expect(parseAppRoute('/counters/abc-123/logs/')).toEqual({
      page: 'logs',
      counterId: 'abc-123'
    });
  });

  it('decodes URL-encoded counter IDs and falls back on malformed encoding', () => {
    expect(parseAppRoute('/counters/id%20with%20space/logs')).toEqual({
      page: 'logs',
      counterId: 'id with space'
    });
    expect(parseAppRoute('/counters/%E0%A4%A/logs')).toEqual({ page: 'home' });
  });

  it('falls back to home on unknown paths', () => {
    expect(parseAppRoute('/unknown')).toEqual({ page: 'home' });
    expect(parseAppRoute('/counters')).toEqual({ page: 'home' });
    expect(parseAppRoute('/counters/abc-123')).toEqual({ page: 'home' });
    expect(parseAppRoute('/counters/abc-123/other')).toEqual({ page: 'home' });
  });

  it('builds encoded logs paths', () => {
    expect(buildLogsPath('abc-123')).toBe('/counters/abc-123/logs');
    expect(buildLogsPath('a/b')).toBe('/counters/a%2Fb/logs');
  });
});
