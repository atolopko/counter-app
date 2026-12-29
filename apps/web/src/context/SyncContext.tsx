import { useQueryClient } from '@tanstack/react-query';
import React, {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useRef,
  useState
} from 'react';
import { api } from '../lib/api';
import { computePeriodBoundaries } from '../lib/dateHelpers';
import {
  classifySyncError,
  computeRetryBackoffMs,
  dropPendingForCounter,
  enqueuePendingIncrement,
  formatSyncError,
  overlayPendingOnCounters,
  popLatestPendingForCounter,
  readOutbox,
  removePendingByEventId,
  updatePendingByEventId,
  type PendingIncrement
} from '../lib/pendingOutbox';
import type { CounterSummaryDto, ListCountersResponse } from '../lib/types';
import { useToast } from './ToastContext';

export type SyncStatus =
  | { state: 'saved' }
  | { state: 'syncing'; pendingCount: number }
  | { state: 'unsaved'; pendingCount: number; lastError: string | null };

interface SyncContextValue {
  syncStatus: SyncStatus;
  enqueueIncrement: (counterId: string, amount: number) => void;
  cancelOrFlushBeforeUndo: (
    counterId: string
  ) => Promise<'cancelled_local' | 'proceed_server_undo'>;
  dropCounterPending: (counterId: string) => void;
  flushScope: () => Promise<void>;
  retrySync: () => void;
  overlayCounters: (serverCounters: CounterSummaryDto[]) => CounterSummaryDto[];
}

const SyncContext = createContext<SyncContextValue | null>(null);

function readScopedPending(scopeKey: string): PendingIncrement[] {
  if (typeof window === 'undefined') return [];
  return readOutbox(window.localStorage).filter((item) => item.scopeKey === scopeKey);
}

function computeStatus(
  items: PendingIncrement[],
  isSyncing: boolean,
  waitingRetry: boolean,
  authPaused: boolean,
  lastError: string | null
): SyncStatus {
  if (items.length === 0) {
    return { state: 'saved' };
  }
  if (isSyncing) {
    return { state: 'syncing', pendingCount: items.length };
  }
  const itemError = items.find((i) => i.lastError !== null)?.lastError ?? null;
  if (waitingRetry || authPaused || items.some((i) => i.retryCount > 0 || i.lastError !== null)) {
    return {
      state: 'unsaved',
      pendingCount: items.length,
      lastError: lastError ?? itemError
    };
  }
  return { state: 'syncing', pendingCount: items.length };
}

export function SyncProvider({
  scopeKey,
  children
}: {
  scopeKey: string;
  children: React.ReactNode;
}) {
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const [pendingItems, setPendingItems] = useState<PendingIncrement[]>(() =>
    readScopedPending(scopeKey)
  );
  const [syncStatus, setSyncStatus] = useState<SyncStatus>(() =>
    computeStatus(readScopedPending(scopeKey), false, false, false, null)
  );

  const mountedRef = useRef(true);
  const pendingRef = useRef<PendingIncrement[]>(pendingItems);
  const inFlightEventIdRef = useRef<string | null>(null);
  const drainingPromiseRef = useRef<Promise<void> | null>(null);
  const retryTimerRef = useRef<ReturnType<typeof setTimeout> | null>(null);
  const isSyncingRef = useRef(false);
  const waitingRetryRef = useRef(false);
  const authPausedRef = useRef(false);
  const lastErrorRef = useRef<string | null>(null);

  const clearRetryTimer = useCallback(() => {
    if (retryTimerRef.current !== null) {
      clearTimeout(retryTimerRef.current);
      retryTimerRef.current = null;
    }
  }, []);

  const syncStateFromStorage = useCallback(() => {
    const items = readScopedPending(scopeKey);
    pendingRef.current = items;
    if (mountedRef.current) {
      setPendingItems(items);
      setSyncStatus(
        computeStatus(
          items,
          isSyncingRef.current,
          waitingRetryRef.current,
          authPausedRef.current,
          lastErrorRef.current
        )
      );
    }
    return items;
  }, [scopeKey]);

  const drainScope = useCallback(async () => {
    if (drainingPromiseRef.current) {
      return drainingPromiseRef.current;
    }

    const promise = (async () => {
      clearRetryTimer();
      let shouldInvalidateCounters = false;

      while (mountedRef.current) {
        const scoped = readScopedPending(scopeKey);
        const nextItem = scoped[0];
        if (!nextItem) {
          isSyncingRef.current = false;
          waitingRetryRef.current = false;
          authPausedRef.current = false;
          lastErrorRef.current = null;
          syncStateFromStorage();
          break;
        }

        inFlightEventIdRef.current = nextItem.clientEventId;
        isSyncingRef.current = true;
        waitingRetryRef.current = false;
        authPausedRef.current = false;
        syncStateFromStorage();

        try {
          const res = await api.incrementCounter(
            nextItem.counterId,
            {
              amount: nextItem.amount,
              timestampMs: nextItem.timestampMs,
              clientEventId: nextItem.clientEventId
            },
            nextItem.clientEventId
          );

          inFlightEventIdRef.current = null;
          removePendingByEventId(window.localStorage, nextItem.clientEventId);
          lastErrorRef.current = null;
          shouldInvalidateCounters = true;

          // Update server cache in-place so removing from outbox never flickers backward.
          const boundaries = computePeriodBoundaries();
          queryClient.setQueryData<ListCountersResponse>(['counters'], (prev) => {
            if (!prev) return prev;
            return {
              counters: prev.counters.map((c) => {
                if (c.id !== nextItem.counterId) return c;
                if (res.idempotentReplay) {
                  return {
                    ...c,
                    ...res.counter,
                    latestLog:
                      !c.latestLog || res.log.timestampMs >= c.latestLog.timestampMs
                        ? res.log
                        : c.latestLog
                  };
                }
                const delta = nextItem.amount;
                const ts = nextItem.timestampMs;
                return {
                  ...c,
                  ...res.counter,
                  addedToday: c.addedToday + (ts >= boundaries.dayStartMs ? delta : 0),
                  addedThisWeek: c.addedThisWeek + (ts >= boundaries.weekStartMs ? delta : 0),
                  addedThisMonth: c.addedThisMonth + (ts >= boundaries.monthStartMs ? delta : 0),
                  addedThisYear: c.addedThisYear + (ts >= boundaries.yearStartMs ? delta : 0),
                  latestLog:
                    !c.latestLog || res.log.timestampMs >= c.latestLog.timestampMs
                      ? res.log
                      : c.latestLog
                };
              })
            };
          });

          if (res.idempotentReplay) {
            void queryClient.invalidateQueries({ queryKey: ['counters'] });
          }

          syncStateFromStorage();
        } catch (err) {
          inFlightEventIdRef.current = null;
          const kind = classifySyncError(err);
          const message = formatSyncError(err);

          if (kind === 'permanent') {
            removePendingByEventId(window.localStorage, nextItem.clientEventId);
            shouldInvalidateCounters = true;
            syncStateFromStorage();
            notify(`Failed to save increment: ${message}`, 'error');
            continue;
          }

          if (kind === 'auth_pause') {
            updatePendingByEventId(window.localStorage, nextItem.clientEventId, {
              lastError: message
            });
            isSyncingRef.current = false;
            waitingRetryRef.current = true;
            authPausedRef.current = true;
            lastErrorRef.current = message;
            syncStateFromStorage();
            break;
          }

          // Retryable transient failure
          const nextRetryCount = nextItem.retryCount + 1;
          updatePendingByEventId(window.localStorage, nextItem.clientEventId, {
            retryCount: nextRetryCount,
            lastError: message
          });
          isSyncingRef.current = false;
          waitingRetryRef.current = true;
          authPausedRef.current = false;
          lastErrorRef.current = message;
          syncStateFromStorage();

          if (mountedRef.current) {
            const delayMs = computeRetryBackoffMs(nextRetryCount);
            retryTimerRef.current = setTimeout(() => {
              retryTimerRef.current = null;
              if (mountedRef.current) {
                void drainScope();
              }
            }, delayMs);
          }
          break;
        }
      }

      if (shouldInvalidateCounters && mountedRef.current) {
        void queryClient.invalidateQueries({ queryKey: ['counters'] });
      }
    })();

    drainingPromiseRef.current = promise;
    try {
      await promise;
    } finally {
      if (drainingPromiseRef.current === promise) {
        drainingPromiseRef.current = null;
      }
    }
  }, [clearRetryTimer, notify, queryClient, scopeKey, syncStateFromStorage]);

  useEffect(() => {
    mountedRef.current = true;
    if (readScopedPending(scopeKey).length > 0) {
      void drainScope();
    }

    const handleResume = () => {
      authPausedRef.current = false;
      if (readScopedPending(scopeKey).length > 0) {
        void drainScope();
      }
    };

    window.addEventListener('online', handleResume);
    window.addEventListener('focus', handleResume);

    return () => {
      mountedRef.current = false;
      clearRetryTimer();
      window.removeEventListener('online', handleResume);
      window.removeEventListener('focus', handleResume);
    };
  }, [clearRetryTimer, drainScope, scopeKey]);

  const enqueueIncrement = useCallback(
    (counterId: string, amount: number) => {
      const now = Date.now();
      const item: PendingIncrement = {
        clientEventId: crypto.randomUUID(),
        scopeKey,
        counterId,
        amount,
        timestampMs: now,
        createdAtMs: now,
        retryCount: 0,
        lastError: null
      };
      enqueuePendingIncrement(window.localStorage, item);
      waitingRetryRef.current = false;
      authPausedRef.current = false;
      syncStateFromStorage();
      void drainScope();
    },
    [drainScope, scopeKey, syncStateFromStorage]
  );

  const cancelOrFlushBeforeUndo = useCallback(
    async (counterId: string): Promise<'cancelled_local' | 'proceed_server_undo'> => {
      const firstAttempt = popLatestPendingForCounter(
        window.localStorage,
        scopeKey,
        counterId,
        inFlightEventIdRef.current ?? undefined
      );
      if (firstAttempt.popped) {
        if (readScopedPending(scopeKey).length === 0) {
          clearRetryTimer();
          waitingRetryRef.current = false;
          authPausedRef.current = false;
          lastErrorRef.current = null;
        }
        syncStateFromStorage();
        return 'cancelled_local';
      }

      if (drainingPromiseRef.current) {
        await drainingPromiseRef.current;
      }

      // If the in-flight item failed transiently while awaiting, it is now unsent and can be cancelled locally.
      const secondAttempt = popLatestPendingForCounter(window.localStorage, scopeKey, counterId);
      if (secondAttempt.popped) {
        if (readScopedPending(scopeKey).length === 0) {
          clearRetryTimer();
          waitingRetryRef.current = false;
          authPausedRef.current = false;
          lastErrorRef.current = null;
        }
        syncStateFromStorage();
        return 'cancelled_local';
      }

      return 'proceed_server_undo';
    },
    [clearRetryTimer, scopeKey, syncStateFromStorage]
  );

  const dropCounterPending = useCallback(
    (counterId: string) => {
      dropPendingForCounter(window.localStorage, scopeKey, counterId);
      if (readScopedPending(scopeKey).length === 0) {
        clearRetryTimer();
        waitingRetryRef.current = false;
        authPausedRef.current = false;
        lastErrorRef.current = null;
      }
      syncStateFromStorage();
    },
    [clearRetryTimer, scopeKey, syncStateFromStorage]
  );

  const flushScope = useCallback(async () => {
    authPausedRef.current = false;
    await drainScope();
  }, [drainScope]);

  const retrySync = useCallback(() => {
    authPausedRef.current = false;
    clearRetryTimer();
    void drainScope();
  }, [clearRetryTimer, drainScope]);

  const overlayCounters = useCallback(
    (serverCounters: CounterSummaryDto[]) =>
      overlayPendingOnCounters(serverCounters, pendingItems, computePeriodBoundaries()),
    [pendingItems]
  );

  const value = useMemo<SyncContextValue>(
    () => ({
      syncStatus,
      enqueueIncrement,
      cancelOrFlushBeforeUndo,
      dropCounterPending,
      flushScope,
      retrySync,
      overlayCounters
    }),
    [
      syncStatus,
      enqueueIncrement,
      cancelOrFlushBeforeUndo,
      dropCounterPending,
      flushScope,
      retrySync,
      overlayCounters
    ]
  );

  return <SyncContext.Provider value={value}>{children}</SyncContext.Provider>;
}

export function useSync(): SyncContextValue {
  const ctx = useContext(SyncContext);
  if (!ctx) {
    throw new Error('useSync must be used inside SyncProvider');
  }
  return ctx;
}
