import { describe, expect, it } from 'vitest';
import {
  buildBackupFilename,
  parseAndValidateImportJson,
  summarizeImportedPayload
} from './importExport';

const v200Backup = {
  schemaVersion: 1,
  exportedAt: '2026-03-01T12:00:00.000Z',
  exportedAtMs: 1772366400000,
  counters: [
    {
      name: 'Pushups',
      currentCount: 25,
      lastIncrementAmount: 10,
      isExpanded: true,
      sortOrder: 0,
      logs: [
        {
          seq: 1,
          timestampMs: 1772366000000,
          amountChanged: 10,
          resultingCount: 10
        },
        {
          seq: 2,
          timestampMs: 1772366200000,
          amountChanged: 15,
          resultingCount: 25
        }
      ]
    }
  ]
};

const v21Backup = {
  schemaVersion: 1,
  exportedAt: '2026-04-01T15:30:00.000Z',
  exportedAtMs: 1775057400000,
  counters: [
    {
      name: 'Water (oz)',
      currentCount: 64,
      lastIncrementAmount: 16,
      incrementStep: 8,
      dailyGoal: 64,
      weeklyGoal: 448,
      monthlyGoal: null,
      yearlyGoal: 23360,
      isExpanded: true,
      sortOrder: 0,
      logs: [
        {
          seq: 1,
          timestampMs: 1775050000000,
          amountChanged: 64,
          resultingCount: 64
        }
      ]
    },
    {
      name: 'Reading (pages)',
      currentCount: 0,
      lastIncrementAmount: 20,
      incrementStep: 5,
      dailyGoal: 20,
      weeklyGoal: null,
      monthlyGoal: null,
      yearlyGoal: null,
      isExpanded: false,
      sortOrder: 1,
      logs: []
    }
  ]
};

describe('parseAndValidateImportJson', () => {
  it('accepts a valid v2.0.0 schemaVersion 1 backup without incrementStep or goals', () => {
    const result = parseAndValidateImportJson(JSON.stringify(v200Backup));
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.payload.schemaVersion).toBe(1);
      expect(result.payload.counters).toHaveLength(1);
      expect(result.payload.counters[0]?.incrementStep).toBeUndefined();
      expect(result.payload.counters[0]?.logs).toHaveLength(2);
    }
  });

  it('accepts a valid v2.1 schemaVersion 1 backup with incrementStep and goals', () => {
    const result = parseAndValidateImportJson(JSON.stringify(v21Backup));
    expect(result.ok).toBe(true);
    if (result.ok) {
      expect(result.payload.counters).toHaveLength(2);
      expect(result.payload.counters[0]?.incrementStep).toBe(8);
      expect(result.payload.counters[0]?.dailyGoal).toBe(64);
      expect(result.payload.counters[0]?.monthlyGoal).toBeNull();
    }
  });

  it('rejects empty or whitespace-only input', () => {
    const result = parseAndValidateImportJson('   \n\t ');
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error.toLowerCase()).toContain('paste');
    }
  });

  it('rejects malformed JSON syntax', () => {
    const result = parseAndValidateImportJson('{ "schemaVersion": 1, ');
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error).toContain('Invalid JSON syntax');
    }
  });

  it('rejects wrong schemaVersion with a clear error', () => {
    const result = parseAndValidateImportJson(
      JSON.stringify({ ...v21Backup, schemaVersion: 2 })
    );
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error).toContain('schemaVersion');
      expect(result.error).toContain('2');
    }
  });

  it('rejects empty counters array', () => {
    const result = parseAndValidateImportJson(
      JSON.stringify({ ...v21Backup, counters: [] })
    );
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error).toContain('no counters');
    }
  });

  it('rejects schema validation failures such as negative incrementStep or missing fields', () => {
    const badCounter = {
      ...v21Backup,
      counters: [
        {
          ...v21Backup.counters[0],
          incrementStep: 0
        }
      ]
    };
    const result = parseAndValidateImportJson(JSON.stringify(badCounter));
    expect(result.ok).toBe(false);
    if (!result.ok) {
      expect(result.error).toContain('Invalid backup format');
    }
  });
});

describe('summarizeImportedPayload', () => {
  it('returns per-counter name and entryCount', () => {
    const parsed = parseAndValidateImportJson(JSON.stringify(v21Backup));
    expect(parsed.ok).toBe(true);
    if (!parsed.ok) return;

    expect(summarizeImportedPayload(parsed.payload)).toEqual([
      { name: 'Water (oz)', entryCount: 1 },
      { name: 'Reading (pages)', entryCount: 0 }
    ]);
  });
});

describe('buildBackupFilename', () => {
  it('formats local date as count-it-backup-YYYY-MM-DD.json', () => {
    const date = new Date(2026, 3, 5, 23, 59, 0); // April 5, 2026 local time
    expect(buildBackupFilename(date)).toBe('count-it-backup-2026-04-05.json');
  });

  it('pads single-digit months and days with leading zeros', () => {
    const date = new Date(2026, 0, 9, 0, 5, 0); // Jan 9, 2026 local time
    expect(buildBackupFilename(date)).toBe('count-it-backup-2026-01-09.json');
  });
});
