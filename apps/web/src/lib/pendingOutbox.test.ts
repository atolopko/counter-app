import { afterEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './api';
import {
  PENDING_OUTBOX_STORAGE_KEY,
  buildSyncScopeKey,
  classifySyncError,
  computeRetryBackoffMs,
  dropPendingForCounter,
  enqueuePendingIncrement,
  getSafeLocalStorage,
  isRetryableSyncError,
  overlayPendingOnCounters,
  popLatestPendingForCounter,
  readOutbox,
  removePendingByEventId,
  resetSafeLocalStorageFallbackForTest,
  updatePendingByEventId,
  writeOutbox,
  type PendingIncrement,
  type StorageLike
} from './pendingOutbox';
import type { CounterSummaryDto, PeriodBoundariesMs } from './types';

function createMemoryStorage(): StorageLike {
  const map = new Map<string, string>();
  return {
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => {
      map.set(key, value);
    }
  };
}

function makePending(overrides: Partial<PendingIncrement> = {}): PendingIncrement {
  return {
    clientEventId: 'evt-1',
    scopeKey: 'https://app.example.com|firebase|alice@example.com',
    counterId: 'counter-1',
    amount: 5,
    timestampMs: 1_700_000_100_000,
    createdAtMs: 1_700_000_100_000,
    retryCount: 0,
    lastError: null,
    ...overrides
  };
}

function makeCounter(overrides: Partial<CounterSummaryDto> = {}): CounterSummaryDto {
  return {
    id: 'counter-1',
    userId: 'user-1',
    name: 'Pushups',
    currentCount: 20,
    lastIncrementAmount: 5,
    incrementStep: 1,
    dailyGoal: 50,
    weeklyGoal: 200,
    monthlyGoal: null,
    yearlyGoal: null,
    isExpanded: true,
    sortOrder: 0,
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-01-01T00:00:00.000Z',
    addedToday: 10,
    addedThisWeek: 30,
    addedThisMonth: 40,
    addedThisYear: 100,
    latestLog: {
      id: 'log-1',
      counterId: 'counter-1',
      seq: 1,
      timestampMs: 1_700_000_050_000,
      occurredAt: '2023-11-14T22:14:10.000Z',
      amountChanged: 10,
      resultingCount: 20
    },
    ...overrides
  };
}

describe('pendingOutbox', () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    resetSafeLocalStorageFallbackForTest();
  });
  it('builds normalized scope keys isolating origin, authMode, and email', () => {
    const a = buildSyncScopeKey('http://localhost:5173', 'dev', '  Alice@Example.COM ');
    const b = buildSyncScopeKey('http://localhost:5173', 'firebase', 'alice@example.com');
    const c = buildSyncScopeKey('https://prod.example.com', 'firebase', 'alice@example.com');

    expect(a).toBe('http://localhost:5173|dev|alice@example.com');
    expect(a).not.toBe(b);
    expect(b).not.toBe(c);
  });

  it('persists, reloads, updates, and removes pending increments cleanly', () => {
    const storage = createMemoryStorage();
    expect(readOutbox(storage)).toEqual([]);

    const item1 = makePending({ clientEventId: 'evt-1' });
    const item2 = makePending({ clientEventId: 'evt-2', amount: 10 });
    enqueuePendingIncrement(storage, item1);
    enqueuePendingIncrement(storage, item2);

    expect(readOutbox(storage)).toEqual([item1, item2]);

    updatePendingByEventId(storage, 'evt-1', { retryCount: 2, lastError: 'Timeout' });
    expect(readOutbox(storage)[0]).toMatchObject({ retryCount: 2, lastError: 'Timeout' });

    removePendingByEventId(storage, 'evt-1');
    expect(readOutbox(storage)).toEqual([item2]);
  });

  it('handles corrupt JSON in storage gracefully', () => {
    const storage = createMemoryStorage();
    storage.setItem(PENDING_OUTBOX_STORAGE_KEY, '{not-valid-json');
    expect(readOutbox(storage)).toEqual([]);

    storage.setItem(PENDING_OUTBOX_STORAGE_KEY, JSON.stringify([{ bad: true }]));
    expect(readOutbox(storage)).toEqual([]);
  });

  it('pops latest unsent item for local undo while respecting excludeEventId and scope', () => {
    const storage = createMemoryStorage();
    const scopeA = 'http://localhost|dev|a@example.com';
    const scopeB = 'http://localhost|dev|b@example.com';

    const a1 = makePending({ clientEventId: 'a1', scopeKey: scopeA, counterId: 'c1', amount: 1 });
    const a2 = makePending({ clientEventId: 'a2', scopeKey: scopeA, counterId: 'c1', amount: 2 });
    const b1 = makePending({ clientEventId: 'b1', scopeKey: scopeB, counterId: 'c1', amount: 9 });
    writeOutbox(storage, [a1, a2, b1]);

    // Excluding a2 (e.g. if a2 were in-flight) pops a1, leaving [a2, b1]
    const res1 = popLatestPendingForCounter(storage, scopeA, 'c1', 'a2');
    expect(res1.popped?.clientEventId).toBe('a1');
    expect(readOutbox(storage).map((i) => i.clientEventId)).toEqual(['a2', 'b1']);

    // Excluding a2 when only a2 remains in scopeA returns null
    const res2 = popLatestPendingForCounter(storage, scopeA, 'c1', 'a2');
    expect(res2.popped).toBeNull();
    expect(readOutbox(storage).map((i) => i.clientEventId)).toEqual(['a2', 'b1']);

    // Without exclusion, pops a2 and never touches scopeB
    const res3 = popLatestPendingForCounter(storage, scopeA, 'c1');
    expect(res3.popped?.clientEventId).toBe('a2');
    expect(readOutbox(storage).map((i) => i.clientEventId)).toEqual(['b1']);
  });

  it('drops pending items only for the matching scope and counter on delete', () => {
    const storage = createMemoryStorage();
    const scopeA = 'http://localhost|dev|a@example.com';
    const scopeB = 'http://localhost|dev|b@example.com';

    writeOutbox(storage, [
      makePending({ clientEventId: 'a-c1', scopeKey: scopeA, counterId: 'c1' }),
      makePending({ clientEventId: 'a-c2', scopeKey: scopeA, counterId: 'c2' }),
      makePending({ clientEventId: 'b-c1', scopeKey: scopeB, counterId: 'c1' })
    ]);

    dropPendingForCounter(storage, scopeA, 'c1');
    expect(readOutbox(storage).map((i) => i.clientEventId)).toEqual(['a-c2', 'b-c1']);
  });

  it('overlays pending increments onto server counters across period boundaries', () => {
    const boundaries: PeriodBoundariesMs = {
      dayStartMs: 1_700_000_080_000,
      weekStartMs: 1_700_000_040_000,
      monthStartMs: 1_700_000_020_000,
      yearStartMs: 1_700_000_000_000
    };

    const serverCounters = [
      makeCounter({ id: 'c1', currentCount: 20, lastIncrementAmount: 5 }),
      makeCounter({ id: 'c2', currentCount: 100, lastIncrementAmount: 10 })
    ];

    const pending = [
      // Falls in week/month/year, but before dayStartMs
      makePending({
        clientEventId: 'evt-yesterday',
        counterId: 'c1',
        amount: 3,
        timestampMs: 1_700_000_060_000
      }),
      // Falls in all periods (including today)
      makePending({
        clientEventId: 'evt-today',
        counterId: 'c1',
        amount: 7,
        timestampMs: 1_700_000_090_000
      })
    ];

    const overlaid = overlayPendingOnCounters(serverCounters, pending, boundaries);
    expect(overlaid[0]).toMatchObject({
      currentCount: 30,
      lastIncrementAmount: 5,
      addedToday: 17,
      addedThisWeek: 40,
      addedThisMonth: 50,
      addedThisYear: 110
    });
    expect(overlaid[0].latestLog).toMatchObject({
      id: 'pending:evt-today',
      amountChanged: 7,
      resultingCount: 30,
      timestampMs: 1_700_000_090_000
    });
    // Untouched counter remains reference-equal
    expect(overlaid[1]).toBe(serverCounters[1]);
  });

  it('classifies retryable, auth-pause, and permanent errors accurately', () => {
    expect(isRetryableSyncError(new TypeError('Failed to fetch'))).toBe(true);
    expect(isRetryableSyncError(new ApiError(408, 'TIMEOUT', 'Timeout'))).toBe(true);
    expect(isRetryableSyncError(new ApiError(429, 'RATE_LIMIT', 'Too many requests'))).toBe(true);
    expect(isRetryableSyncError(new ApiError(503, 'UNAVAILABLE', 'Service unavailable'))).toBe(true);

    expect(classifySyncError(new ApiError(401, 'UNAUTHORIZED', 'Unauthorized'))).toBe('auth_pause');
    expect(classifySyncError(new ApiError(403, 'FORBIDDEN', 'Forbidden'))).toBe('auth_pause');
    expect(isRetryableSyncError(new ApiError(401, 'UNAUTHORIZED', 'Unauthorized'))).toBe(false);

    expect(classifySyncError(new ApiError(400, 'BAD_REQUEST', 'Bad request'))).toBe('permanent');
    expect(classifySyncError(new ApiError(404, 'NOT_FOUND', 'Not found'))).toBe('permanent');
    expect(classifySyncError(new ApiError(409, 'CONFLICT', 'Conflict'))).toBe('permanent');
    expect(isRetryableSyncError(new ApiError(404, 'NOT_FOUND', 'Not found'))).toBe(false);
  });

  it('computes exponential backoff capped at 15 seconds', () => {
    expect(computeRetryBackoffMs(1)).toBe(1000);
    expect(computeRetryBackoffMs(2)).toBe(2000);
    expect(computeRetryBackoffMs(3)).toBe(4000);
    expect(computeRetryBackoffMs(4)).toBe(8000);
    expect(computeRetryBackoffMs(5)).toBe(15000);
    expect(computeRetryBackoffMs(10)).toBe(15000);
  });

  it('never throws from writeOutbox when storage throws QuotaExceededError', () => {
    const throwingStorage: StorageLike = {
      getItem: () => null,
      setItem: () => {
        throw new DOMException('Quota exceeded', 'QuotaExceededError');
      }
    };
    expect(writeOutbox(throwingStorage, [makePending()])).toBe(false);
  });

  it('falls back to in-memory storage when window.localStorage throws SecurityError or QuotaExceededError', () => {
    vi.stubGlobal('window', {
      get localStorage() {
        throw new DOMException('Access denied', 'SecurityError');
      }
    });

    const safeFromSecurityErr = getSafeLocalStorage();
    const item = makePending({ clientEventId: 'mem-1' });
    expect(writeOutbox(safeFromSecurityErr, [item])).toBe(true);
    expect(readOutbox(safeFromSecurityErr)).toEqual([item]);

    resetSafeLocalStorageFallbackForTest();
    vi.stubGlobal('window', {
      localStorage: {
        getItem: () => null,
        setItem: () => {
          throw new DOMException('Quota exceeded', 'QuotaExceededError');
        }
      }
    });

    const safeFromQuotaErr = getSafeLocalStorage();
    const item2 = makePending({ clientEventId: 'mem-2' });
    expect(writeOutbox(safeFromQuotaErr, [item2])).toBe(true);
    expect(readOutbox(safeFromQuotaErr)).toEqual([item2]);
  });
});
