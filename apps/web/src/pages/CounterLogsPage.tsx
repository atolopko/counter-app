import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, RefreshCw } from 'lucide-react';
import { useEffect, useMemo, useState } from 'react';
import { EditLogModal } from '../components/EditLogModal';
import { ErrorBanner } from '../components/ErrorBanner';
import { GroupedLogRow } from '../components/GroupedLogRow';
import { HistoryChart } from '../components/HistoryChart';
import { HistoryRangeSelector } from '../components/HistoryRangeSelector';
import { LogRow } from '../components/LogRow';
import { TimeWindowNav } from '../components/TimeWindowNav';
import { useToast } from '../context/ToastContext';
import { ApiError, api } from '../lib/api';
import { computePeriodBoundaries } from '../lib/dateHelpers';
import {
  buildGoalLines,
  type ChartBucketPoint,
  type ChartMode
} from '../lib/historyChart';
import {
  aggregateHistoryWindow,
  computeHistoryWindow,
  type HistoryRange
} from '../lib/historyWindow';
import type { EventLogDto, UpdateEventLogRequest } from '../lib/types';

function getLocalDayKey(d: Date = new Date()): string {
  return `${d.getFullYear()}-${d.getMonth()}-${d.getDate()}`;
}

function formatError(err: unknown): string {
  if (err instanceof ApiError) return err.message;
  return err instanceof Error ? err.message : 'Unable to load counter logs.';
}

export function CounterLogsPage({
  counterId,
  onBack,
  beforeLoadFlush
}: {
  counterId: string;
  onBack: () => void;
  beforeLoadFlush?: () => Promise<void>;
}) {
  const queryClient = useQueryClient();
  const { notify } = useToast();

  const [range, setRange] = useState<HistoryRange>('WEEK');
  const [chartMode, setChartMode] = useState<ChartMode>('DELTA');
  const [windowOffset, setWindowOffset] = useState(0);
  const [editingLog, setEditingLog] = useState<EventLogDto | null>(null);
  const [todayDate, setTodayDate] = useState(() => new Date());

  useEffect(() => {
    const syncToday = () => {
      const now = new Date();
      setTodayDate((prev) =>
        getLocalDayKey(prev) === getLocalDayKey(now) ? prev : now
      );
    };
    window.addEventListener('focus', syncToday);
    return () => window.removeEventListener('focus', syncToday);
  }, []);

  const counterQ = useQuery({
    queryKey: ['counter', counterId],
    queryFn: async () => {
      if (beforeLoadFlush) {
        await beforeLoadFlush().catch(() => undefined);
      }
      return api.getCounter(counterId, computePeriodBoundaries());
    },
    staleTime: 15_000,
    refetchOnMount: 'always'
  });

  const logsQ = useQuery({
    queryKey: ['counter-logs', counterId],
    queryFn: async () => {
      if (beforeLoadFlush) {
        await beforeLoadFlush().catch(() => undefined);
      }
      return api.listCounterLogs(counterId);
    },
    staleTime: 10_000,
    refetchOnMount: 'always'
  });

  const invalidateRelated = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['counter-logs', counterId] }),
      queryClient.invalidateQueries({ queryKey: ['counter', counterId] }),
      queryClient.invalidateQueries({ queryKey: ['counters'] })
    ]);
  };

  const updateMutation = useMutation({
    mutationFn: ({
      logId,
      patch
    }: {
      logId: string;
      patch: UpdateEventLogRequest;
    }) => api.updateCounterLog(counterId, logId, patch),
    onSuccess: async () => {
      setEditingLog(null);
      await invalidateRelated();
      notify('Entry updated.', 'success');
    },
    onError: (err) => {
      notify(formatError(err), 'error');
    }
  });

  const deleteMutation = useMutation({
    mutationFn: (logId: string) => api.deleteCounterLog(counterId, logId),
    onSuccess: async () => {
      setEditingLog(null);
      await invalidateRelated();
      notify('Entry deleted.', 'success');
    },
    onError: (err) => {
      notify(formatError(err), 'error');
    }
  });

  const handleRangeChange = (nextRange: HistoryRange) => {
    setRange(nextRange);
    setWindowOffset(0);
  };

  const handleRefresh = () => {
    const now = new Date();
    setTodayDate((prev) =>
      getLocalDayKey(prev) === getLocalDayKey(now) ? prev : now
    );
    void Promise.all([counterQ.refetch(), logsQ.refetch()]);
  };

  const isRefreshing = counterQ.isFetching || logsQ.isFetching;

  const historyWindow = useMemo(
    () => computeHistoryWindow(range, todayDate, windowOffset),
    [range, todayDate, windowOffset]
  );

  const aggregation = useMemo(
    () => aggregateHistoryWindow(logsQ.data?.logs ?? [], historyWindow),
    [logsQ.data?.logs, historyWindow]
  );

  const chartPoints = useMemo<ChartBucketPoint[]>(
    () =>
      aggregation.buckets.map((bucket) => ({
        label: bucket.axisLabel,
        periodLabel: bucket.periodLabel,
        delta: bucket.delta,
        cumulative: bucket.closingCount
      })),
    [aggregation.buckets]
  );

  const goalLines = useMemo(
    () =>
      buildGoalLines(
        counterQ.data,
        logsQ.data?.logs ?? [],
        historyWindow,
        chartMode
      ),
    [counterQ.data, logsQ.data?.logs, historyWindow, chartMode]
  );

  const hasNoWindowData =
    chartPoints.length === 0 ||
    (aggregation.windowLogs.length === 0 && aggregation.openingCount === 0);

  const isEmpty =
    range === 'DAY'
      ? aggregation.windowLogs.length === 0
      : aggregation.groupedLogRows.length === 0;

  return (
    <div className="flex-1 bg-[var(--m3-bg)] text-[var(--m3-on-surface)] flex flex-col">
      <header className="sticky top-0 z-20 h-14 bg-[var(--m3-surface)]/95 backdrop-blur border-b border-[var(--m3-outline-variant)]/40">
        <div className="max-w-2xl mx-auto h-full px-4 flex items-center justify-between gap-3">
          <button
            type="button"
            onClick={onBack}
            aria-label="Back to counters"
            className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition shrink-0"
          >
            <ArrowLeft className="w-5 h-5" />
          </button>

          <div className="min-w-0 flex-1 text-center">
            <h1 className="text-base font-bold tracking-tight truncate">
              {counterQ.data?.name ?? 'Counter Logs'}
            </h1>
            {counterQ.data && (
              <p className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
                Current total: {counterQ.data.currentCount}
              </p>
            )}
          </div>

          <button
            type="button"
            onClick={handleRefresh}
            disabled={isRefreshing}
            aria-label="Refresh"
            className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] disabled:opacity-50 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition shrink-0"
          >
            <RefreshCw className={`w-5 h-5 ${isRefreshing ? 'animate-spin' : ''}`} />
          </button>
        </div>
      </header>

      <div className="sticky top-14 z-10 bg-[var(--m3-surface)]/95 backdrop-blur border-b border-[var(--m3-outline-variant)]/50">
        <div className="max-w-2xl mx-auto px-4 pt-3 pb-2 space-y-2.5">
          <HistoryRangeSelector value={range} onChange={handleRangeChange} />
          <TimeWindowNav
            label={historyWindow.label}
            isCurrentWindow={historyWindow.isCurrentWindow}
            onPrev={() => setWindowOffset((prev) => prev - 1)}
            onNext={() => setWindowOffset((prev) => Math.min(0, prev + 1))}
          />
        </div>
      </div>

      <main className="max-w-2xl w-full mx-auto px-4 py-4 flex-1">
        {logsQ.isError && (
          <div className="mb-4">
            <ErrorBanner message={formatError(logsQ.error)} onRetry={() => void logsQ.refetch()} />
          </div>
        )}

        {logsQ.isLoading ? (
          <div className="py-12 text-center text-sm text-[var(--m3-on-surface-variant)]">
            Loading logs...
          </div>
        ) : (
          <>
            <section className="mb-4 pb-4 border-b border-[var(--m3-outline-variant)]/50">
              <HistoryChart
                points={hasNoWindowData ? [] : chartPoints}
                mode={chartMode}
                onModeChange={setChartMode}
                openingCount={aggregation.openingCount}
                goalLines={goalLines}
              />
            </section>

            {range !== 'DAY' && (
              <p className="text-xs text-[var(--m3-on-surface-variant)] mb-3">
                Switch to Day view to edit or delete individual entries.
              </p>
            )}

            {isEmpty ? (
              <div className="py-12 text-center text-sm text-[var(--m3-on-surface-variant)]">
                No entries for this time window.
              </div>
            ) : range === 'DAY' ? (
              <div className="divide-y divide-[var(--m3-outline-variant)]/50">
                {aggregation.windowLogs.map((log) => (
                  <LogRow
                    key={log.id}
                    log={log}
                    onEdit={setEditingLog}
                    onDelete={async (logId) => {
                      try {
                        await deleteMutation.mutateAsync(logId);
                      } catch {
                        // Error toast handled by deleteMutation.onError
                      }
                    }}
                    isDeleting={deleteMutation.isPending}
                  />
                ))}
              </div>
            ) : (
              <div className="divide-y divide-[var(--m3-outline-variant)]/50">
                {aggregation.groupedLogRows.map((bucket) => (
                  <GroupedLogRow
                    key={`${bucket.startDate.year}-${bucket.startDate.month}-${bucket.startDate.day}-${bucket.periodLabel}`}
                    bucket={bucket}
                  />
                ))}
              </div>
            )}
          </>
        )}
      </main>

      {editingLog && (
        <EditLogModal
          log={editingLog}
          onClose={() => setEditingLog(null)}
          isSaving={updateMutation.isPending}
          isDeleting={deleteMutation.isPending}
          onSave={async (patch) => {
            await updateMutation.mutateAsync({ logId: editingLog.id, patch });
          }}
          onDelete={async () => {
            await deleteMutation.mutateAsync(editingLog.id);
          }}
        />
      )}
    </div>
  );
}
