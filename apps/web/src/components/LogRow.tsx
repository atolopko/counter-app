import { Pencil, Trash2 } from 'lucide-react';
import { useState } from 'react';
import { formatDayLogTime } from '../lib/dateHelpers';
import type { EventLogDto } from '../lib/types';
import { ModalBackdrop } from './ModalBackdrop';

function formatSignedDelta(amount: number): string {
  return amount > 0 ? `+${amount}` : String(amount);
}

export function LogRow({
  log,
  onEdit,
  onDelete,
  isDeleting = false
}: {
  log: EventLogDto;
  onEdit: (log: EventLogDto) => void;
  onDelete: (logId: string) => Promise<void> | void;
  isDeleting?: boolean;
}) {
  const [confirmOpen, setConfirmOpen] = useState(false);

  const handleConfirmDelete = async () => {
    try {
      await onDelete(log.id);
      setConfirmOpen(false);
    } catch {
      // Error surfaced via parent mutation handler/toast; keep modal open or close cleanly
    }
  };

  return (
    <>
      <div className="py-3 px-1 flex items-center justify-between gap-3">
        <div className="min-w-0">
          <span className="text-sm font-semibold tabular-nums text-[var(--m3-on-surface)]">
            {formatSignedDelta(log.amountChanged)} ({log.resultingCount})
          </span>
        </div>

        <div className="flex items-center gap-1.5 shrink-0">
          <span className="text-xs text-[var(--m3-on-surface-variant)] tabular-nums mr-1">
            {formatDayLogTime(log.timestampMs)}
          </span>
          <button
            type="button"
            onClick={() => onEdit(log)}
            aria-label="Edit entry"
            className="w-8 h-8 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
          >
            <Pencil className="w-4 h-4" />
          </button>
          <button
            type="button"
            onClick={() => setConfirmOpen(true)}
            aria-label="Delete entry"
            className="w-8 h-8 rounded-full flex items-center justify-center text-[var(--m3-error)] hover:bg-[var(--m3-error-container)]/60 focus:outline-none focus:ring-2 focus:ring-[var(--m3-error)] cursor-pointer transition"
          >
            <Trash2 className="w-4 h-4" />
          </button>
        </div>
      </div>

      {confirmOpen && (
        <ModalBackdrop
          onClose={() => setConfirmOpen(false)}
          busy={isDeleting}
          ariaLabelledBy={`delete-log-title-${log.id}`}
          maxWidthClass="max-w-sm"
        >
          <h2 id={`delete-log-title-${log.id}`} className="text-base font-bold mb-2">
            Delete entry?
          </h2>
          <p className="text-sm text-[var(--m3-on-surface-variant)] mb-5">
            Are you sure you want to delete this entry? The total count will be recalculated.
          </p>
          <div className="flex justify-end gap-2">
            <button
              type="button"
              disabled={isDeleting}
              onClick={() => setConfirmOpen(false)}
              className="px-4 py-2 rounded-xl text-sm font-semibold text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
            >
              Cancel
            </button>
            <button
              type="button"
              disabled={isDeleting}
              onClick={() => void handleConfirmDelete()}
              className="px-4 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-error)] text-white hover:opacity-90 disabled:opacity-50 cursor-pointer transition"
            >
              {isDeleting ? 'Deleting...' : 'Delete'}
            </button>
          </div>
        </ModalBackdrop>
      )}
    </>
  );
}
