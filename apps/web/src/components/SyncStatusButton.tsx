import { Check, Cloud, CloudOff, CloudUpload } from 'lucide-react';
import { useState } from 'react';
import { useSync } from '../context/SyncContext';
import { ModalBackdrop } from './ModalBackdrop';

export function SyncStatusButton() {
  const { syncStatus, retrySync } = useSync();
  const [open, setOpen] = useState(false);

  const ariaLabel =
    syncStatus.state === 'saved'
      ? 'All changes saved'
      : syncStatus.state === 'syncing'
        ? 'Saving changes'
        : 'Pending updates need retry';

  const colorClass =
    syncStatus.state === 'saved'
      ? 'text-[var(--m3-on-surface-variant)]'
      : syncStatus.state === 'syncing'
        ? 'text-[var(--m3-primary)]'
        : 'text-[var(--m3-error)]';

  const summaryText =
    syncStatus.state === 'saved'
      ? 'All changes saved'
      : syncStatus.state === 'syncing'
        ? `Saving ${syncStatus.pendingCount} update${syncStatus.pendingCount === 1 ? '' : 's'}...`
        : `${syncStatus.pendingCount} update${syncStatus.pendingCount === 1 ? '' : 's'} pending locally${
            syncStatus.lastError ? ` — ${syncStatus.lastError}` : ''
          }`;

  return (
    <>
      <button
        type="button"
        onClick={() => setOpen(true)}
        aria-label={ariaLabel}
        title={ariaLabel}
        className={`w-9 h-9 rounded-full flex items-center justify-center hover:bg-[var(--m3-surface-elevated)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition ${colorClass}`}
      >
        {syncStatus.state === 'saved' && (
          <span className="relative inline-flex items-center justify-center">
            <Cloud className="w-5 h-5" />
            <Check className="w-2.5 h-2.5 absolute translate-y-[1px]" strokeWidth={3} />
          </span>
        )}
        {syncStatus.state === 'syncing' && <CloudUpload className="w-5 h-5 animate-pulse" />}
        {syncStatus.state === 'unsaved' && <CloudOff className="w-5 h-5" />}
      </button>

      {open && (
        <ModalBackdrop
          onClose={() => setOpen(false)}
          ariaLabelledBy="sync-status-modal-title"
          maxWidthClass="max-w-sm"
        >
          <h2 id="sync-status-modal-title" className="text-lg font-bold mb-2">
            Sync Status
          </h2>
          <p className="text-sm text-[var(--m3-on-surface-variant)] mb-5 break-words">
            {summaryText}
          </p>
          <div className="flex justify-end gap-2">
            {syncStatus.state !== 'saved' && (
              <button
                type="button"
                onClick={() => retrySync()}
                className="px-4 py-2 rounded-xl text-sm font-semibold bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] cursor-pointer transition"
              >
                Retry now
              </button>
            )}
            <button
              type="button"
              onClick={() => setOpen(false)}
              className="px-4 py-2 rounded-xl text-sm font-medium text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
            >
              Close
            </button>
          </div>
        </ModalBackdrop>
      )}
    </>
  );
}
