import React, { useMemo, useState } from 'react';
import { fromDateTimeLocalValue, toDateTimeLocalValue } from '../lib/dateHelpers';
import { parseSignedInt } from '../lib/stepInput';
import type { EventLogDto, UpdateEventLogRequest } from '../lib/types';
import { ModalBackdrop } from './ModalBackdrop';

export function EditLogModal({
  log,
  onClose,
  onSave,
  onDelete,
  isSaving = false,
  isDeleting = false
}: {
  log: EventLogDto;
  onClose: () => void;
  onSave: (patch: UpdateEventLogRequest) => Promise<void> | void;
  onDelete: () => Promise<void> | void;
  isSaving?: boolean;
  isDeleting?: boolean;
}) {
  const initialTimestampInput = useMemo(
    () => toDateTimeLocalValue(log.timestampMs),
    [log.timestampMs]
  );
  const [amountInput, setAmountInput] = useState(() => String(log.amountChanged));
  const [timestampInput, setTimestampInput] = useState(initialTimestampInput);
  const [amountError, setAmountError] = useState<string | null>(null);
  const [timestampError, setTimestampError] = useState<string | null>(null);
  const [confirmDelete, setConfirmDelete] = useState(false);

  const busy = isSaving || isDeleting;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (busy) return;

    const parsedAmount = parseSignedInt(amountInput);
    const nextAmountError =
      parsedAmount === null ? 'Enter a valid integer for Amount Changed.' : null;

    const timestampUnchanged = timestampInput.trim() === initialTimestampInput;
    const parsedTimestampMs = timestampUnchanged
      ? undefined
      : fromDateTimeLocalValue(timestampInput);
    const nextTimestampError =
      !timestampUnchanged && parsedTimestampMs === null
        ? 'Enter a valid local date and time.'
        : null;

    setAmountError(nextAmountError);
    setTimestampError(nextTimestampError);
    if (nextAmountError || nextTimestampError || parsedAmount === null) {
      return;
    }

    const patch: UpdateEventLogRequest = { amountChanged: parsedAmount };
    if (parsedTimestampMs !== undefined && parsedTimestampMs !== null) {
      patch.timestampMs = parsedTimestampMs;
    }

    try {
      await onSave(patch);
    } catch {
      // Parent mutation handles error notification; avoid unhandled rejection.
    }
  };

  const handleDelete = async () => {
    if (busy) return;
    try {
      await onDelete();
    } catch {
      // Parent mutation handles error notification; avoid unhandled rejection.
    }
  };

  return (
    <ModalBackdrop
      onClose={onClose}
      busy={busy}
      ariaLabelledBy="edit-log-modal-title"
      maxWidthClass="max-w-md"
    >
      <h2 id="edit-log-modal-title" className="text-lg font-bold mb-4">
        Edit Entry
      </h2>

      <form onSubmit={(e) => void handleSubmit(e)} className="space-y-4">
        <div>
          <label
            htmlFor="edit-log-amount"
            className="block text-xs font-semibold text-[var(--m3-on-surface-variant)] mb-1.5"
          >
            Amount Changed
          </label>
          <input
            id="edit-log-amount"
            type="text"
            value={amountInput}
            onChange={(e) => {
              setAmountInput(e.target.value);
              if (amountError) setAmountError(null);
            }}
            disabled={busy}
            className="w-full rounded-xl px-3.5 py-2.5 text-sm bg-[var(--m3-surface)] border border-[var(--m3-outline-variant)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] tabular-nums"
          />
          {amountError && (
            <p role="alert" className="text-xs font-medium text-[var(--m3-error)] mt-1">
              {amountError}
            </p>
          )}
        </div>

        <div>
          <label
            htmlFor="edit-log-timestamp"
            className="block text-xs font-semibold text-[var(--m3-on-surface-variant)] mb-1.5"
          >
            Timestamp
          </label>
          <input
            id="edit-log-timestamp"
            type="datetime-local"
            value={timestampInput}
            onChange={(e) => {
              setTimestampInput(e.target.value);
              if (timestampError) setTimestampError(null);
            }}
            disabled={busy}
            className="w-full rounded-xl px-3.5 py-2.5 text-sm bg-[var(--m3-surface)] border border-[var(--m3-outline-variant)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] tabular-nums"
          />
          {timestampError && (
            <p role="alert" className="text-xs font-medium text-[var(--m3-error)] mt-1">
              {timestampError}
            </p>
          )}
        </div>

        <div className="flex justify-end gap-2 pt-1">
          <button
            type="button"
            disabled={busy}
            onClick={onClose}
            className="px-4 py-2 rounded-xl text-sm font-semibold text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={busy}
            className="px-4 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-primary)] text-[var(--m3-on-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 cursor-pointer transition"
          >
            {isSaving ? 'Saving...' : 'Save'}
          </button>
        </div>
      </form>

      <div className="mt-5 pt-4 border-t border-[var(--m3-outline-variant)]/50">
        {!confirmDelete ? (
          <button
            type="button"
            disabled={busy}
            onClick={() => setConfirmDelete(true)}
            className="text-xs font-semibold text-[var(--m3-error)] hover:underline disabled:opacity-50 cursor-pointer"
          >
            Delete this entry
          </button>
        ) : (
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs font-semibold text-[var(--m3-error)]">Are you sure?</span>
            <div className="flex items-center gap-2">
              <button
                type="button"
                disabled={busy}
                onClick={() => setConfirmDelete(false)}
                className="px-3 py-1.5 rounded-lg text-xs font-semibold text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
              >
                No
              </button>
              <button
                type="button"
                disabled={busy}
                onClick={() => void handleDelete()}
                className="px-3 py-1.5 rounded-lg text-xs font-semibold bg-[var(--m3-error)] text-white hover:opacity-90 disabled:opacity-50 cursor-pointer transition"
              >
                {isDeleting ? 'Deleting...' : 'Yes, Delete'}
              </button>
            </div>
          </div>
        )}
      </div>
    </ModalBackdrop>
  );
}
