import { useMutation, useQueryClient } from '@tanstack/react-query';
import { AlertCircle, CheckCircle2, FileUp, Loader2, Upload } from 'lucide-react';
import React, { useRef, useState } from 'react';
import { api } from '../lib/api';
import { parseAndValidateImportJson, summarizeImportedPayload } from '../lib/importExport';
import type { ImportJsonResponse, LosslessExportPayload } from '../lib/types';
import { ModalBackdrop } from './ModalBackdrop';

export function ImportJsonModal({
  onClose,
  onImported
}: {
  onClose: () => void;
  onImported: (result: ImportJsonResponse, payload: LosslessExportPayload) => void;
}) {
  const queryClient = useQueryClient();
  const fileInputRef = useRef<HTMLInputElement>(null);

  const [rawText, setRawText] = useState('');
  const [validationError, setValidationError] = useState<string | null>(null);

  const importM = useMutation({
    mutationFn: (payload: LosslessExportPayload) => api.importJson(payload),
    onSuccess: (result, payload) => {
      void queryClient.invalidateQueries({ queryKey: ['counters'] });
      onImported(result, payload);
    },
    onError: (err) => {
      setValidationError(
        err instanceof Error ? err.message : 'Failed to import JSON backup.'
      );
    }
  });

  const handleFileChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    e.target.value = '';
    if (!file) return;
    try {
      const text = await file.text();
      setRawText(text);
      setValidationError(null);
    } catch {
      setValidationError('Unable to read the selected file.');
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const parsed = parseAndValidateImportJson(rawText);
    if (!parsed.ok) {
      setValidationError(parsed.error);
      return;
    }
    setValidationError(null);
    importM.mutate(parsed.payload);
  };

  return (
    <ModalBackdrop
      onClose={onClose}
      busy={importM.isPending}
      ariaLabelledBy="import-json-title"
      maxWidthClass="max-w-lg"
    >
      <form onSubmit={handleSubmit} className="space-y-4">
        <div className="flex items-start justify-between gap-3">
          <div>
            <h2
              id="import-json-title"
              className="text-lg font-semibold text-[var(--m3-on-surface)]"
            >
              Import JSON Backup
            </h2>
            <p className="text-xs text-[var(--m3-on-surface-variant)] mt-1">
              Paste a schemaVersion 1 backup JSON or choose a <code>.json</code> file.
            </p>
          </div>
          <div>
            <input
              ref={fileInputRef}
              type="file"
              accept=".json,application/json"
              onChange={(e) => void handleFileChange(e)}
              className="hidden"
              aria-label="Choose JSON backup file"
            />
            <button
              type="button"
              disabled={importM.isPending}
              onClick={() => fileInputRef.current?.click()}
              className="px-3 py-1.5 rounded-xl border border-[var(--m3-outline)] text-xs font-semibold text-[var(--m3-primary)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 inline-flex items-center gap-1.5 shrink-0 cursor-pointer transition"
            >
              <FileUp className="w-3.5 h-3.5" />
              <span>Choose File</span>
            </button>
          </div>
        </div>

        <textarea
          value={rawText}
          onChange={(e) => {
            setRawText(e.target.value);
            if (validationError) setValidationError(null);
          }}
          placeholder='{ "schemaVersion": 1, "exportedAt": "...", "exportedAtMs": ..., "counters": [...] }'
          aria-label="JSON backup text"
          disabled={importM.isPending}
          className="w-full h-56 rounded-xl border border-[var(--m3-outline)] bg-[var(--m3-surface)] px-3 py-2.5 font-mono text-xs text-[var(--m3-on-surface)] placeholder:text-[var(--m3-on-surface-variant)]/50 focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] resize-none"
        />

        {validationError && (
          <div
            role="alert"
            className="rounded-xl bg-[var(--m3-error-container)] text-[var(--m3-on-error-container)] border border-[var(--m3-error)]/30 px-3 py-2.5 flex items-start gap-2 text-xs"
          >
            <AlertCircle className="w-4 h-4 shrink-0 text-[var(--m3-error)] mt-0.5" />
            <span className="break-words">{validationError}</span>
          </div>
        )}

        <div className="flex items-center justify-end gap-2 pt-1">
          <button
            type="button"
            onClick={onClose}
            disabled={importM.isPending}
            className="px-4 py-2 rounded-xl border border-[var(--m3-outline)] text-sm font-medium text-[var(--m3-on-surface)] hover:bg-[var(--m3-surface-elevated)] disabled:opacity-50 cursor-pointer transition"
          >
            Cancel
          </button>
          <button
            type="submit"
            disabled={importM.isPending || rawText.trim().length === 0}
            className="px-4 py-2 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] disabled:opacity-50 text-[var(--m3-on-primary)] text-sm font-semibold inline-flex items-center gap-1.5 cursor-pointer transition"
          >
            {importM.isPending ? (
              <>
                <Loader2 className="w-4 h-4 animate-spin" />
                <span>Importing...</span>
              </>
            ) : (
              <>
                <Upload className="w-4 h-4" />
                <span>Import</span>
              </>
            )}
          </button>
        </div>
      </form>
    </ModalBackdrop>
  );
}

export function ImportResultModal({
  result,
  payload,
  onClose
}: {
  result: ImportJsonResponse;
  payload: LosslessExportPayload;
  onClose: () => void;
}) {
  const summaries = summarizeImportedPayload(payload);

  return (
    <ModalBackdrop onClose={onClose} ariaLabelledBy="import-result-title" maxWidthClass="max-w-md">
      <div className="space-y-4">
        <div className="flex items-center gap-2.5">
          <CheckCircle2 className="w-6 h-6 text-[var(--m3-primary)] shrink-0" />
          <h2
            id="import-result-title"
            className="text-lg font-semibold text-[var(--m3-on-surface)]"
          >
            Import Complete
          </h2>
        </div>

        <p className="text-sm text-[var(--m3-on-surface)]">
          Imported {result.countersImported} counters and {result.eventsImported} events.
        </p>

        {summaries.length > 0 && (
          <div className="max-h-56 overflow-y-auto rounded-xl border border-[var(--m3-outline-variant)] bg-[var(--m3-surface)] divide-y divide-[var(--m3-outline-variant)]/50">
            {summaries.map((item, idx) => (
              <div
                key={`${item.name}-${idx}`}
                className="px-3 py-2 flex items-center justify-between gap-3 text-xs"
              >
                <span className="font-medium text-[var(--m3-on-surface)] truncate">
                  {item.name}
                </span>
                <span className="text-[var(--m3-on-surface-variant)] shrink-0 tabular-nums">
                  {item.entryCount} {item.entryCount === 1 ? 'entry' : 'entries'}
                </span>
              </div>
            ))}
          </div>
        )}

        <div className="flex justify-end pt-1">
          <button
            type="button"
            onClick={onClose}
            className="px-4 py-2 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] text-sm font-semibold cursor-pointer transition"
          >
            Done
          </button>
        </div>
      </div>
    </ModalBackdrop>
  );
}
