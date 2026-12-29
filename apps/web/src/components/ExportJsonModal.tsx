import { useQuery } from '@tanstack/react-query';
import { Copy, Download, Loader2 } from 'lucide-react';
import { useMemo } from 'react';
import { useSync } from '../context/SyncContext';
import { useToast } from '../context/ToastContext';
import { api } from '../lib/api';
import { buildBackupFilename } from '../lib/importExport';
import { ErrorBanner } from './ErrorBanner';
import { ModalBackdrop } from './ModalBackdrop';

function fallbackCopyText(text: string): boolean {
  const textarea = document.createElement('textarea');
  textarea.value = text;
  textarea.setAttribute('readonly', '');
  textarea.style.position = 'fixed';
  textarea.style.opacity = '0';
  document.body.appendChild(textarea);
  textarea.select();
  let copied = false;
  try {
    copied = document.execCommand('copy');
  } catch {
    copied = false;
  } finally {
    textarea.remove();
  }
  return copied;
}

export function ExportJsonModal({ onClose }: { onClose: () => void }) {
  const { notify } = useToast();
  const { flushScope, syncStatus } = useSync();

  const exportQ = useQuery({
    queryKey: ['export-json'],
    queryFn: async () => {
      await flushScope().catch(() => undefined);
      return api.exportJson();
    },
    staleTime: 0,
    gcTime: 0,
    retry: false
  });

  const prettyJson = useMemo(
    () => (exportQ.data ? JSON.stringify(exportQ.data, null, 2) : ''),
    [exportQ.data]
  );

  const handleCopy = async () => {
    if (!prettyJson) return;
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(prettyJson);
      } else if (!fallbackCopyText(prettyJson)) {
        throw new Error('Clipboard unavailable');
      }
      notify('Backup JSON copied to clipboard', 'success');
    } catch {
      if (fallbackCopyText(prettyJson)) {
        notify('Backup JSON copied to clipboard', 'success');
      } else {
        notify('Failed to copy to clipboard', 'error');
      }
    }
  };

  const handleDownload = () => {
    if (!prettyJson) return;
    const blob = new Blob([prettyJson], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = buildBackupFilename();
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    notify('Backup file downloaded', 'success');
  };

  return (
    <ModalBackdrop onClose={onClose} ariaLabelledBy="export-json-title" maxWidthClass="max-w-lg">
      <div className="space-y-4">
        <div>
          <h2
            id="export-json-title"
            className="text-lg font-semibold text-[var(--m3-on-surface)]"
          >
            Export JSON Backup
          </h2>
          <p className="text-xs text-[var(--m3-on-surface-variant)] mt-1">
            Lossless backup (schemaVersion 1) including all counters, goals, and event logs.
          </p>
        </div>

        {exportQ.isLoading ? (
          <div className="h-56 flex flex-col items-center justify-center gap-2 rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] text-[var(--m3-on-surface-variant)]">
            <Loader2 className="w-6 h-6 animate-spin text-[var(--m3-primary)]" />
            <span className="text-xs font-medium">Preparing backup...</span>
          </div>
        ) : exportQ.isError ? (
          <ErrorBanner
            message={
              exportQ.error instanceof Error
                ? exportQ.error.message
                : 'Failed to export JSON backup.'
            }
            onRetry={() => void exportQ.refetch()}
          />
        ) : (
          <textarea
            readOnly
            value={prettyJson}
            aria-label="Exported JSON backup"
            className="w-full h-56 rounded-xl border border-[var(--m3-outline)] bg-[var(--m3-surface)] px-3 py-2.5 font-mono text-xs text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] resize-none"
          />
        )}

        {exportQ.isSuccess && syncStatus.state === 'unsaved' && (
          <p className="text-xs rounded-xl px-3 py-2 bg-amber-500/10 text-amber-700 dark:text-amber-300 border border-amber-500/30">
            Some local increments are still unsaved and may not be included in this backup.
          </p>
        )}

        <div className="flex flex-wrap items-center justify-end gap-2 pt-1">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-xl border border-[var(--m3-outline)] text-sm font-medium text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] cursor-pointer transition"
          >
            Close
          </button>
          <button
            type="button"
            onClick={() => void handleCopy()}
            disabled={!prettyJson}
            className="px-4 py-2 rounded-xl border border-[var(--m3-outline)] text-sm font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 inline-flex items-center gap-1.5 cursor-pointer transition"
          >
            <Copy className="w-4 h-4" />
            <span>Copy</span>
          </button>
          <button
            type="button"
            onClick={handleDownload}
            disabled={!prettyJson}
            className="px-4 py-2 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 text-[var(--m3-on-primary)] text-sm font-semibold inline-flex items-center gap-1.5 cursor-pointer transition"
          >
            <Download className="w-4 h-4" />
            <span>Download .json</span>
          </button>
        </div>
      </div>
    </ModalBackdrop>
  );
}
