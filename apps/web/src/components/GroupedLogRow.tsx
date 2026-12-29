import type { HistoryBucket } from '../lib/historyWindow';

function formatSignedDelta(delta: number): string {
  return delta > 0 ? `+${delta}` : String(delta);
}

export function GroupedLogRow({ bucket }: { bucket: HistoryBucket }) {
  const entryLabel = bucket.entryCount === 1 ? '1 entry' : `${bucket.entryCount} entries`;

  return (
    <div className="py-3 px-1 flex items-center justify-between gap-3">
      <div className="min-w-0">
        <div className="text-sm font-semibold tabular-nums text-[var(--m3-on-surface)]">
          {formatSignedDelta(bucket.delta)} ({bucket.closingCount})
        </div>
        <div className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums">
          {entryLabel}
        </div>
      </div>

      <span className="text-xs font-medium text-[var(--m3-on-surface-variant)] shrink-0">
        {bucket.periodLabel}
      </span>
    </div>
  );
}
