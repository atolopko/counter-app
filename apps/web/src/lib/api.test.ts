import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, api, setAuthHeaderProvider } from './api';
import type { LosslessExportPayload, PeriodBoundariesMs } from './types';

function mockJsonResponse(status: number, body: unknown): Response {
  return new Response(body === undefined ? null : JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' }
  });
}

describe('api client', () => {
  const fetchMock = vi.fn<typeof fetch>();

  beforeEach(() => {
    vi.stubGlobal('fetch', fetchMock);
    setAuthHeaderProvider(async () => ({ Authorization: 'Bearer test-token' }));
  });

  afterEach(() => {
    vi.unstubAllGlobals();
    fetchMock.mockReset();
    setAuthHeaderProvider(async () => ({}));
  });

  it('injects auth headers from setAuthHeaderProvider (Bearer and X-Dev-User-Email)', async () => {
    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(200, { user: { id: 'u1', email: 'a@b.com' }, authMode: 'firebase' })
    );
    await api.getMe();

    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/me',
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer test-token' })
      })
    );

    setAuthHeaderProvider(async () => ({ 'X-Dev-User-Email': 'dev@example.com' }));
    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(200, { user: { id: 'u2', email: 'dev@example.com' }, authMode: 'dev' })
    );
    await api.getMe();

    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/me',
      expect.objectContaining({
        headers: expect.objectContaining({ 'X-Dev-User-Email': 'dev@example.com' })
      })
    );
  });

  it('formats period boundary query params on listCounters and getCounter', async () => {
    const periods: PeriodBoundariesMs = {
      dayStartMs: 1000,
      weekStartMs: 2000,
      monthStartMs: 3000,
      yearStartMs: 4000
    };

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { counters: [] }));
    await api.listCounters(periods);
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/counters?dayStartMs=1000&weekStartMs=2000&monthStartMs=3000&yearStartMs=4000',
      expect.objectContaining({ method: 'GET' })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { id: 'c1' }));
    await api.getCounter('c1', periods);
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1?dayStartMs=1000&weekStartMs=2000&monthStartMs=3000&yearStartMs=4000',
      expect.objectContaining({ method: 'GET' })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { id: 'c1' }));
    await api.getCounter('c1');
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1',
      expect.objectContaining({ method: 'GET' })
    );
  });

  it('creates counters and preserves explicit null goal clears on updateCounter', async () => {
    fetchMock.mockResolvedValueOnce(mockJsonResponse(201, { id: 'c1', name: 'Water' }));
    await api.createCounter({
      name: 'Water',
      lastIncrementAmount: 1,
      incrementStep: 1,
      dailyGoal: 8,
      isExpanded: true
    });
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/counters',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({
          name: 'Water',
          lastIncrementAmount: 1,
          incrementStep: 1,
          dailyGoal: 8,
          isExpanded: true
        })
      })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { id: 'c1', dailyGoal: null }));
    await api.updateCounter('c1', { dailyGoal: null, weeklyGoal: undefined, incrementStep: 2 });
    const [, init] = fetchMock.mock.calls[1];
    const parsedBody = JSON.parse(String(init?.body)) as Record<string, unknown>;
    expect(parsedBody).toEqual({ dailyGoal: null, incrementStep: 2 });
    expect('dailyGoal' in parsedBody).toBe(true);
    expect('weeklyGoal' in parsedBody).toBe(false);
  });

  it('handles 204 No Content on deleteCounter without JSON.parse error', async () => {
    fetchMock.mockResolvedValueOnce(new Response(null, { status: 204 }));
    const res = await api.deleteCounter('c1');
    expect(res).toBeUndefined();
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/counters/c1',
      expect.objectContaining({ method: 'DELETE' })
    );
  });

  it('sets Idempotency-Key automatically or from argument on incrementCounter', async () => {
    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(200, { counter: { id: 'c1' }, log: { id: 'l1' }, idempotentReplay: false })
    );
    await api.incrementCounter('c1', { amount: 5, timestampMs: 12345 });

    const [, firstInit] = fetchMock.mock.calls[0];
    const firstHeaders = firstInit?.headers as Record<string, string>;
    expect(firstHeaders['Idempotency-Key']).toBeTruthy();

    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(200, { counter: { id: 'c1' }, log: { id: 'l1' }, idempotentReplay: true })
    );
    await api.incrementCounter('c1', { amount: 5, timestampMs: 12345 }, 'custom-key-123');
    const [, secondInit] = fetchMock.mock.calls[1];
    const secondHeaders = secondInit?.headers as Record<string, string>;
    expect(secondHeaders['Idempotency-Key']).toBe('custom-key-123');
  });

  it('calls undoCounter, listCounterLogs (with no query params), updateCounterLog, and deleteCounterLog', async () => {
    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { counter: { id: 'c1' }, undoneLog: null }));
    await api.undoCounter('c1');
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1/undo',
      expect.objectContaining({ method: 'POST' })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { logs: [] }));
    await api.listCounterLogs('c1');
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1/logs',
      expect.objectContaining({ method: 'GET' })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { counter: { id: 'c1' }, log: { id: 'l1' } }));
    await api.updateCounterLog('c1', 'l1', { amountChanged: 3, timestampMs: 9999 });
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1/logs/l1',
      expect.objectContaining({
        method: 'PATCH',
        body: JSON.stringify({ amountChanged: 3, timestampMs: 9999 })
      })
    );

    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(200, { counter: { id: 'c1' }, deletedLogId: 'l1' })
    );
    await api.deleteCounterLog('c1', 'l1');
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/counters/c1/logs/l1',
      expect.objectContaining({ method: 'DELETE' })
    );
  });

  it('calls exportJson, importJson, listUsers, inviteUser, and updateUser', async () => {
    const payload: LosslessExportPayload = {
      schemaVersion: 1,
      exportedAt: '2026-12-28T00:00:00.000Z',
      exportedAtMs: 1798416000000,
      counters: []
    };

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, payload));
    await api.exportJson();
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/export/json',
      expect.objectContaining({ method: 'GET' })
    );

    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(201, { countersImported: 0, eventsImported: 0, counters: [] })
    );
    await api.importJson(payload);
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/import/json',
      expect.objectContaining({ method: 'POST', body: JSON.stringify(payload) })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { users: [] }));
    await api.listUsers();
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/users',
      expect.objectContaining({ method: 'GET' })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(201, { id: 'u2', email: 'new@example.com' }));
    await api.inviteUser({ email: 'new@example.com', displayName: 'New User', isAdmin: false });
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/users',
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ email: 'new@example.com', displayName: 'New User', isAdmin: false })
      })
    );

    fetchMock.mockResolvedValueOnce(mockJsonResponse(200, { id: 'u2', isActive: false }));
    await api.updateUser('u2', { isActive: false });
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/users/u2',
      expect.objectContaining({
        method: 'PATCH',
        body: JSON.stringify({ isActive: false })
      })
    );
  });

  it('throws structured ApiError for JSON error envelopes and non-JSON responses', async () => {
    fetchMock.mockResolvedValueOnce(
      mockJsonResponse(403, {
        error: {
          code: 'ACCESS_DENIED',
          message: 'Account test@example.com is not on the authorized allowlist.',
          requestId: 'req-42'
        }
      })
    );

    try {
      await api.getMe();
      expect.fail('Expected ApiError');
    } catch (err) {
      expect(err).toBeInstanceOf(ApiError);
      const apiErr = err as ApiError;
      expect(apiErr.status).toBe(403);
      expect(apiErr.code).toBe('ACCESS_DENIED');
      expect(apiErr.message).toBe('Account test@example.com is not on the authorized allowlist.');
      expect(apiErr.requestId).toBe('req-42');
    }

    fetchMock.mockResolvedValueOnce(new Response('Bad Gateway', { status: 502 }));
    try {
      await api.getMe();
      expect.fail('Expected ApiError');
    } catch (err) {
      expect(err).toBeInstanceOf(ApiError);
      const apiErr = err as ApiError;
      expect(apiErr.status).toBe(502);
      expect(apiErr.code).toBe('API_ERROR');
      expect(apiErr.message).toBe('Request failed (502)');
    }
  });

  it('retries once with forceRefresh=true on 401 and stops after one retry', async () => {
    const provider = vi.fn(async (forceRefresh?: boolean) => ({
      Authorization: forceRefresh ? 'Bearer fresh-token' : 'Bearer stale-token'
    }));
    setAuthHeaderProvider(provider);

    fetchMock
      .mockResolvedValueOnce(
        mockJsonResponse(401, { error: { code: 'UNAUTHORIZED', message: 'Expired token' } })
      )
      .mockResolvedValueOnce(
        mockJsonResponse(200, { user: { id: 'u1', email: 'a@b.com' }, authMode: 'firebase' })
      );

    const me = await api.getMe();
    expect(me.user.id).toBe('u1');
    expect(provider).toHaveBeenCalledTimes(2);
    expect(provider).toHaveBeenNthCalledWith(1, false);
    expect(provider).toHaveBeenNthCalledWith(2, true);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(fetchMock).toHaveBeenLastCalledWith(
      '/api/v1/me',
      expect.objectContaining({
        headers: expect.objectContaining({ Authorization: 'Bearer fresh-token' })
      })
    );

    provider.mockClear();
    fetchMock.mockReset();

    fetchMock
      .mockResolvedValueOnce(
        mockJsonResponse(401, { error: { code: 'UNAUTHORIZED', message: 'Still invalid' } })
      )
      .mockResolvedValueOnce(
        mockJsonResponse(401, { error: { code: 'UNAUTHORIZED', message: 'Still invalid' } })
      );

    await expect(api.getMe()).rejects.toMatchObject({ status: 401, code: 'UNAUTHORIZED' });
    expect(provider).toHaveBeenCalledTimes(2);
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });
});
