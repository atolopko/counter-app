import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { BarChart3, Loader2, Plus, Upload } from 'lucide-react';
import { useMemo, useRef, useState } from 'react';
import { AddEditCounterModal } from '../components/AddEditCounterModal';
import { CounterCard } from '../components/CounterCard';
import { ErrorBanner } from '../components/ErrorBanner';
import { ExportJsonModal } from '../components/ExportJsonModal';
import { FabMenu } from '../components/FabMenu';
import { ImportJsonModal, ImportResultModal } from '../components/ImportJsonModal';
import { useSync } from '../context/SyncContext';
import { useToast } from '../context/ToastContext';
import { api } from '../lib/api';
import { computePeriodBoundaries } from '../lib/dateHelpers';
import type {
  CounterDto,
  CreateCounterRequest,
  ImportJsonResponse,
  ListCountersResponse,
  LosslessExportPayload,
  UpdateCounterRequest
} from '../lib/types';

function formatError(err: unknown): string {
  return err instanceof Error ? err.message : 'Something went wrong. Please try again.';
}

export function HomePage({
  onNavigateToLogs
}: {
  onNavigateToLogs: (counterId: string) => void;
}) {
  const queryClient = useQueryClient();
  const { notify } = useToast();
  const {
    enqueueIncrement,
    cancelOrFlushBeforeUndo,
    dropCounterPending,
    markCounterDeleted,
    overlayCounters
  } = useSync();
  const inlineQueueRef = useRef<Map<string, Promise<unknown>>>(new Map());

  const [showAddModal, setShowAddModal] = useState(false);
  const [editingCounter, setEditingCounter] = useState<CounterDto | null>(null);
  const [showExportModal, setShowExportModal] = useState(false);
  const [showImportModal, setShowImportModal] = useState(false);
  const [importOutcome, setImportOutcome] = useState<{
    result: ImportJsonResponse;
    payload: LosslessExportPayload;
  } | null>(null);
  const [errorDismissed, setErrorDismissed] = useState(false);

  const countersQ = useQuery({
    queryKey: ['counters'],
    queryFn: async () => {
      setErrorDismissed(false);
      return api.listCounters(computePeriodBoundaries());
    },
    staleTime: 15_000,
    refetchOnMount: 'always'
  });

  const createM = useMutation({
    mutationFn: (body: CreateCounterRequest) => api.createCounter(body),
    onSuccess: () => {
      setShowAddModal(false);
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
      notify('Counter created', 'success');
    },
    onError: (err) => {
      notify(formatError(err), 'error');
    }
  });

  const editModalM = useMutation({
    mutationFn: ({ id, body }: { id: string; body: UpdateCounterRequest }) =>
      api.updateCounter(id, body),
    onMutate: async ({ id, body }) => {
      await queryClient.cancelQueries({ queryKey: ['counters'] });
      const previous = queryClient.getQueryData<ListCountersResponse>(['counters']);
      if (previous) {
        queryClient.setQueryData<ListCountersResponse>(['counters'], {
          counters: previous.counters.map((item) =>
            item.id === id ? { ...item, ...body } : item
          )
        });
      }
      return { previous };
    },
    onError: (err, _vars, context) => {
      if (context?.previous) {
        queryClient.setQueryData(['counters'], context.previous);
      }
      notify(formatError(err), 'error');
    },
    onSuccess: (_data, vars) => {
      setEditingCounter(null);
      void queryClient.invalidateQueries({ queryKey: ['counter', vars.id] });
      void queryClient.invalidateQueries({ queryKey: ['counter-logs', vars.id] });
    },
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
    }
  });

  const inlineUpdateM = useMutation({
    mutationKey: ['counter-inline-update'],
    mutationFn: ({ id, body }: { id: string; body: UpdateCounterRequest }) => {
      const prev = inlineQueueRef.current.get(id) ?? Promise.resolve();
      const next = prev
        .catch(() => undefined)
        .then(() => api.updateCounter(id, body));
      inlineQueueRef.current.set(id, next);
      return next.finally(() => {
        if (inlineQueueRef.current.get(id) === next) {
          inlineQueueRef.current.delete(id);
        }
      });
    },
    onMutate: async ({ id, body }) => {
      await queryClient.cancelQueries({ queryKey: ['counters'] });
      queryClient.setQueryData<ListCountersResponse>(['counters'], (prev) => {
        if (!prev) return prev;
        return {
          counters: prev.counters.map((item) =>
            item.id === id ? { ...item, ...body } : item
          )
        };
      });
    },
    onError: (err) => {
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
      notify(formatError(err), 'error');
    },
    onSettled: (_data, _err, vars) => {
      if (queryClient.isMutating({ mutationKey: ['counter-inline-update'] }) <= 1) {
        void queryClient.invalidateQueries({ queryKey: ['counters'] });
      }
      void queryClient.invalidateQueries({ queryKey: ['counter', vars.id] });
    }
  });

  const deleteM = useMutation({
    mutationFn: (id: string) => api.deleteCounter(id),
    onSuccess: (_data, id) => {
      markCounterDeleted(id);
      dropCounterPending(id);
      setEditingCounter(null);
      queryClient.setQueryData<ListCountersResponse>(['counters'], (prev) =>
        prev ? { counters: prev.counters.filter((c) => c.id !== id) } : prev
      );
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
      notify('Counter deleted', 'success');
    },
    onError: (err) => {
      notify(formatError(err), 'error');
    }
  });

  const undoM = useMutation({
    mutationFn: async (id: string) => {
      const outcome = await cancelOrFlushBeforeUndo(id);
      if (outcome === 'cancelled_local') {
        return { cancelledLocally: true as const };
      }
      const res = await api.undoCounter(id);
      return { cancelledLocally: false as const, res };
    },
    onSuccess: (data, id) => {
      if (data.cancelledLocally) {
        notify('Undone last entry', 'info');
        return;
      }
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
      void queryClient.invalidateQueries({ queryKey: ['counter', id] });
      void queryClient.invalidateQueries({ queryKey: ['counter-logs', id] });
      if (data.res.undoneLog) {
        notify('Undone last entry', 'info');
      } else {
        notify('No entries to undo', 'info');
      }
    },
    onError: (err) => {
      notify(formatError(err), 'error');
    }
  });

  const serverCounters = countersQ.data?.counters ?? [];
  const counters = useMemo(
    () => overlayCounters(serverCounters),
    [overlayCounters, serverCounters]
  );
  const isInitialLoading = countersQ.isLoading && counters.length === 0;
  const isBackgroundRefreshing = countersQ.isFetching && counters.length > 0;

  return (
    <main className="flex-1 w-full flex flex-col">
      {isBackgroundRefreshing && (
        <div className="w-full h-0.5 bg-[var(--m3-primary-container)] overflow-hidden">
          <div className="h-full w-1/3 bg-[var(--m3-primary)] animate-pulse" />
        </div>
      )}

      <div className="max-w-2xl w-full mx-auto px-4 py-4 pb-24 flex-1 flex flex-col">
        {countersQ.isError && !errorDismissed && (
          <div className="mb-3">
            <ErrorBanner
              message={formatError(countersQ.error)}
              onRetry={() => void countersQ.refetch()}
              onDismiss={() => setErrorDismissed(true)}
            />
          </div>
        )}

        {isInitialLoading ? (
          <div className="flex-1 flex flex-col items-center justify-center gap-3 py-16 text-[var(--m3-on-surface-variant)]">
            <Loader2 className="w-8 h-8 animate-spin text-[var(--m3-primary)]" />
            <p className="text-sm font-medium">Loading counters...</p>
          </div>
        ) : counters.length === 0 && !countersQ.isError ? (
          <div className="flex-1 flex flex-col items-center justify-center text-center px-4 py-16">
            <BarChart3 className="w-16 h-16 text-[var(--m3-primary)]/60 mb-4" />
            <h2 className="text-2xl font-semibold text-[var(--m3-on-surface)] mb-1">
              Ready to count?
            </h2>
            <p className="text-sm text-[var(--m3-on-surface-variant)] mb-8 max-w-xs">
              Create your first counter to start tracking.
            </p>
            <div className="w-full max-w-xs space-y-2.5">
              <button
                type="button"
                onClick={() => setShowAddModal(true)}
                className="w-full py-2.5 px-4 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] text-sm font-semibold inline-flex items-center justify-center gap-2 shadow-sm cursor-pointer transition"
              >
                <Plus className="w-4 h-4" />
                <span>Create First Counter</span>
              </button>
              <button
                type="button"
                onClick={() => setShowImportModal(true)}
                className="w-full py-2.5 px-4 rounded-xl border border-[var(--m3-outline)] text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] text-sm font-semibold inline-flex items-center justify-center gap-2 cursor-pointer transition"
              >
                <Upload className="w-4 h-4" />
                <span>Import JSON Backup</span>
              </button>
            </div>
          </div>
        ) : (
          <div className="space-y-2.5">
            {counters.map((summary) => (
              <CounterCard
                key={summary.id}
                summary={summary}
                onIncrement={(amount) => enqueueIncrement(summary.id, amount)}
                onAdjustIncrement={(nextAmount, step) =>
                  inlineUpdateM.mutate({
                    id: summary.id,
                    body: { lastIncrementAmount: nextAmount, incrementStep: step }
                  })
                }
                onUpdateIncrementStep={(step) =>
                  inlineUpdateM.mutate({
                    id: summary.id,
                    body: { incrementStep: step }
                  })
                }
                onToggleExpand={(isExpanded, stepToPersist) => {
                  const body: UpdateCounterRequest = { isExpanded };
                  if (stepToPersist !== undefined && stepToPersist !== summary.incrementStep) {
                    body.incrementStep = stepToPersist;
                  }
                  inlineUpdateM.mutate({
                    id: summary.id,
                    body
                  });
                }}
                onUndo={() => undoM.mutate(summary.id)}
                onEdit={() => setEditingCounter(summary)}
                onViewHistory={() => onNavigateToLogs(summary.id)}
                isBusy={undoM.isPending && undoM.variables === summary.id}
              />
            ))}
          </div>
        )}
      </div>

      <FabMenu
        onNewCounter={() => setShowAddModal(true)}
        onImportJson={() => setShowImportModal(true)}
        onExportJson={() => setShowExportModal(true)}
      />

      {showAddModal && (
        <AddEditCounterModal
          onClose={() => setShowAddModal(false)}
          onCreate={(body) => createM.mutate(body)}
          busy={createM.isPending}
        />
      )}

      {editingCounter && (
        <AddEditCounterModal
          initialCounter={editingCounter}
          onClose={() => setEditingCounter(null)}
          onUpdate={(id, body) => editModalM.mutate({ id, body })}
          onDelete={(id) => deleteM.mutate(id)}
          busy={editModalM.isPending || deleteM.isPending}
        />
      )}

      {showExportModal && <ExportJsonModal onClose={() => setShowExportModal(false)} />}

      {showImportModal && (
        <ImportJsonModal
          onClose={() => setShowImportModal(false)}
          onImported={(result, payload) => {
            setShowImportModal(false);
            setImportOutcome({ result, payload });
          }}
        />
      )}

      {importOutcome && (
        <ImportResultModal
          result={importOutcome.result}
          payload={importOutcome.payload}
          onClose={() => setImportOutcome(null)}
        />
      )}
    </main>
  );
}
