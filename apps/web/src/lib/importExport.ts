import { LosslessExportPayloadSchema, type LosslessExportPayload } from '@counter-app/shared';

export type ImportParseResult =
  | { ok: true; payload: LosslessExportPayload }
  | { ok: false; error: string };

export interface ImportedCounterSummary {
  name: string;
  entryCount: number;
}

export function parseAndValidateImportJson(rawText: string): ImportParseResult {
  const trimmed = rawText.trim();
  if (!trimmed) {
    return {
      ok: false,
      error: 'Please paste JSON backup text or choose a .json file.'
    };
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(trimmed);
  } catch {
    return {
      ok: false,
      error: 'Invalid JSON syntax. Please check the file or pasted text.'
    };
  }

  if (
    parsed !== null &&
    typeof parsed === 'object' &&
    !Array.isArray(parsed) &&
    'schemaVersion' in parsed &&
    (parsed as { schemaVersion: unknown }).schemaVersion !== 1
  ) {
    const version = (parsed as { schemaVersion: unknown }).schemaVersion;
    return {
      ok: false,
      error: `Unsupported schemaVersion (${String(version)}). Expected schemaVersion 1.`
    };
  }

  const validation = LosslessExportPayloadSchema.safeParse(parsed);
  if (!validation.success) {
    const firstIssue = validation.error.issues[0];
    if (!firstIssue) {
      return { ok: false, error: 'Invalid backup format.' };
    }
    const path = firstIssue.path.length > 0 ? `${firstIssue.path.join('.')}: ` : '';
    return {
      ok: false,
      error: `Invalid backup format (${path}${firstIssue.message}).`
    };
  }

  if (validation.data.counters.length === 0) {
    return {
      ok: false,
      error: 'Backup contains no counters to import.'
    };
  }

  return { ok: true, payload: validation.data };
}

export function summarizeImportedPayload(
  payload: LosslessExportPayload
): ImportedCounterSummary[] {
  return payload.counters.map((counter) => ({
    name: counter.name,
    entryCount: counter.logs.length
  }));
}

export function buildBackupFilename(now: Date = new Date()): string {
  const year = now.getFullYear();
  const month = String(now.getMonth() + 1).padStart(2, '0');
  const day = String(now.getDate()).padStart(2, '0');
  return `count-it-backup-${year}-${month}-${day}.json`;
}
