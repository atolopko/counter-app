import { ApiError } from './api';
import type { CounterSummaryDto, EventLogDto, PeriodBoundariesMs } from './types';

export const PENDING_OUTBOX_STORAGE_KEY = 'counter_app_pending_increments_v1';

export interface PendingIncrement {
  clientEventId: string;
  scopeKey: string;
  counterId: string;
  amount: number;
  timestampMs: number;
  createdAtMs: number;
  retryCount: number;
  lastError: string | null;
}

export interface StorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
}

const memoryFallbackMap = new Map<string, string>();
let forceMemoryFallback = false;

const memoryStorage: StorageLike = {
  getItem: (key) => memoryFallbackMap.get(key) ?? null,
  setItem: (key, value) => {
    memoryFallbackMap.set(key, value);
  }
};

export function getSafeLocalStorage(): StorageLike {
  if (forceMemoryFallback || typeof window === 'undefined') {
    return memoryStorage;
  }

  try {
    const storage = window.localStorage;
    if (!storage) {
      return memoryStorage;
    }
    return {
      getItem: (key: string) => {
        if (forceMemoryFallback) {
          return memoryStorage.getItem(key);
        }
        try {
          return storage.getItem(key);
        } catch {
          forceMemoryFallback = true;
          return memoryStorage.getItem(key);
        }
      },
      setItem: (key: string, value: string) => {
        if (forceMemoryFallback) {
          memoryStorage.setItem(key, value);
          return;
        }
        try {
          storage.setItem(key, value);
        } catch {
          forceMemoryFallback = true;
          memoryStorage.setItem(key, value);
        }
      }
    };
  } catch {
    forceMemoryFallback = true;
    return memoryStorage;
  }
}

export function resetSafeLocalStorageFallbackForTest(): void {
  forceMemoryFallback = false;
  memoryFallbackMap.clear();
}

export type SyncErrorKind = 'retryable' | 'auth_pause' | 'permanent';

export function buildSyncScopeKey(origin: string, authMode: string, email: string): string {
  return `${origin}|${authMode}|${email.trim().toLowerCase()}`;
}

function isValidPendingIncrement(value: unknown): value is PendingIncrement {
  if (!value || typeof value !== 'object') return false;
  const item = value as Record<string, unknown>;
  return (
    typeof item.clientEventId === 'string' &&
    item.clientEventId.length > 0 &&
    typeof item.scopeKey === 'string' &&
    item.scopeKey.length > 0 &&
    typeof item.counterId === 'string' &&
    item.counterId.length > 0 &&
    typeof item.amount === 'number' &&
    Number.isFinite(item.amount) &&
    typeof item.timestampMs === 'number' &&
    Number.isFinite(item.timestampMs) &&
    typeof item.createdAtMs === 'number' &&
    Number.isFinite(item.createdAtMs) &&
    typeof item.retryCount === 'number' &&
    Number.isFinite(item.retryCount) &&
    (item.lastError === null || typeof item.lastError === 'string')
  );
}

export function readOutbox(storage: StorageLike): PendingIncrement[] {
  try {
    const raw = storage.getItem(PENDING_OUTBOX_STORAGE_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    return parsed.filter(isValidPendingIncrement);
  } catch {
    return [];
  }
}

export function writeOutbox(storage: StorageLike, items: PendingIncrement[]): boolean {
  try {
    storage.setItem(PENDING_OUTBOX_STORAGE_KEY, JSON.stringify(items));
    return true;
  } catch {
    return false;
  }
}

export function enqueuePendingIncrement(
  storage: StorageLike,
  item: PendingIncrement
): PendingIncrement[] {
  const next = [...readOutbox(storage), item];
  writeOutbox(storage, next);
  return next;
}

export function removePendingByEventId(
  storage: StorageLike,
  clientEventId: string
): PendingIncrement[] {
  const current = readOutbox(storage);
  const next = current.filter((item) => item.clientEventId !== clientEventId);
  if (next.length !== current.length) {
    writeOutbox(storage, next);
  }
  return next;
}

export function updatePendingByEventId(
  storage: StorageLike,
  clientEventId: string,
  patch: Partial<Pick<PendingIncrement, 'retryCount' | 'lastError'>>
): PendingIncrement[] {
  const current = readOutbox(storage);
  let changed = false;
  const next = current.map((item) => {
    if (item.clientEventId !== clientEventId) return item;
    changed = true;
    return { ...item, ...patch };
  });
  if (changed) {
    writeOutbox(storage, next);
  }
  return next;
}

export function dropPendingForCounter(
  storage: StorageLike,
  scopeKey: string,
  counterId: string
): PendingIncrement[] {
  const current = readOutbox(storage);
  const next = current.filter(
    (item) => !(item.scopeKey === scopeKey && item.counterId === counterId)
  );
  if (next.length !== current.length) {
    writeOutbox(storage, next);
  }
  return next;
}

export function popLatestPendingForCounter(
  storage: StorageLike,
  scopeKey: string,
  counterId: string,
  excludeEventId?: string
): { popped: PendingIncrement | null; remaining: PendingIncrement[] } {
  const current = readOutbox(storage);
  let targetIndex = -1;
  for (let i = current.length - 1; i >= 0; i -= 1) {
    const item = current[i];
    if (
      item.scopeKey === scopeKey &&
      item.counterId === counterId &&
      item.clientEventId !== excludeEventId
    ) {
      targetIndex = i;
      break;
    }
  }
  if (targetIndex < 0) {
    return { popped: null, remaining: current };
  }
  const popped = current[targetIndex];
  const remaining = [...current.slice(0, targetIndex), ...current.slice(targetIndex + 1)];
  writeOutbox(storage, remaining);
  return { popped, remaining };
}

export function overlayPendingOnCounters(
  counters: CounterSummaryDto[],
  pending: PendingIncrement[],
  boundaries: PeriodBoundariesMs
): CounterSummaryDto[] {
  if (pending.length === 0 || counters.length === 0) {
    return counters;
  }

  const byCounter = new Map<string, PendingIncrement[]>();
  for (const item of pending) {
    const list = byCounter.get(item.counterId);
    if (list) {
      list.push(item);
    } else {
      byCounter.set(item.counterId, [item]);
    }
  }

  return counters.map((counter) => {
    const items = byCounter.get(counter.id);
    if (!items || items.length === 0) {
      return counter;
    }

    let currentCount = counter.currentCount;
    let addedToday = counter.addedToday;
    let addedThisWeek = counter.addedThisWeek;
    let addedThisMonth = counter.addedThisMonth;
    let addedThisYear = counter.addedThisYear;
    let latestLog: EventLogDto | null = counter.latestLog;

    for (const item of items) {
      const delta = item.amount;
      const ts = item.timestampMs;
      currentCount += delta;
      if (ts >= boundaries.dayStartMs) addedToday += delta;
      if (ts >= boundaries.weekStartMs) addedThisWeek += delta;
      if (ts >= boundaries.monthStartMs) addedThisMonth += delta;
      if (ts >= boundaries.yearStartMs) addedThisYear += delta;

      if (!latestLog || ts >= latestLog.timestampMs) {
        latestLog = {
          id: `pending:${item.clientEventId}`,
          counterId: counter.id,
          seq: Number.MAX_SAFE_INTEGER,
          timestampMs: ts,
          occurredAt: new Date(ts).toISOString(),
          amountChanged: delta,
          resultingCount: currentCount
        };
      }
    }

    return {
      ...counter,
      currentCount,
      addedToday,
      addedThisWeek,
      addedThisMonth,
      addedThisYear,
      latestLog
    };
  });
}

export function classifySyncError(err: unknown): SyncErrorKind {
  if (err instanceof ApiError) {
    if (err.status === 408 || err.status === 429 || err.status >= 500) {
      return 'retryable';
    }
    if (err.status === 401 || err.status === 403) {
      return 'auth_pause';
    }
    return 'permanent';
  }
  return 'retryable';
}

export function isRetryableSyncError(err: unknown): boolean {
  return classifySyncError(err) === 'retryable';
}

export function formatSyncError(err: unknown): string {
  if (err instanceof ApiError) return err.message;
  if (err instanceof Error && err.message.trim().length > 0) return err.message;
  return 'Network error';
}

export function computeRetryBackoffMs(retryCount: number): number {
  const step = Math.max(0, retryCount - 1);
  return Math.min(15_000, 1_000 * 2 ** step);
}
