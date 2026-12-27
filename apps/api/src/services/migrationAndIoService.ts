import crypto from 'node:crypto';
import type {
  BulkMigrationRequest,
  BulkMigrationResponseDto,
  CounterDto,
  LosslessExportPayload,
  TextImportRequest,
  TextImportResponseDto
} from '@counter-app/shared';
import type { DbClient } from '../db/client.js';
import { AppError } from '../plugins/errorHandler.js';
import {
  type CounterRow,
  type EventLogRow,
  mapCounterRow,
  toEpochMs
} from './counterService.js';

interface ClientMigrationRow extends Record<string, unknown> {
  id: string;
  user_id: string;
  client_migration_id: string;
  source_app_version: string | null;
  counters_imported: number;
  events_imported: number;
  payload_sha256: string;
  created_at: string | Date;
}

export async function importBulkMigration(
  db: DbClient,
  userId: string,
  input: BulkMigrationRequest,
  idempotencyKeyHeader?: string
): Promise<{ statusCode: number; body: BulkMigrationResponseDto }> {
  const clientMigrationId =
    input.clientMigrationId?.trim() ||
    idempotencyKeyHeader?.trim() ||
    input.sourceDeviceId?.trim();

  if (!clientMigrationId) {
    throw new AppError(
      400,
      'VALIDATION_ERROR',
      'clientMigrationId (or Idempotency-Key header) is required for bulk migration'
    );
  }

  const payloadSha256 = crypto
    .createHash('sha256')
    .update(JSON.stringify(input))
    .digest('hex');

  return db.transaction(async (tx) => {
    // Check if this migration was already imported for this user
    const existingRes = await tx.query<ClientMigrationRow>(
      `SELECT id, user_id, client_migration_id, source_app_version, counters_imported, events_imported, payload_sha256, created_at
       FROM client_migrations
       WHERE user_id = $1 AND client_migration_id = $2`,
      [userId, clientMigrationId]
    );

    const existing = existingRes.rows[0];
    if (existing) {
      const userCountersRes = await tx.query<CounterRow>(
        `SELECT id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at
         FROM counters
         WHERE user_id = $1
         ORDER BY sort_order ASC, created_at ASC`,
        [userId]
      );
      return {
        statusCode: 200,
        body: {
          idempotentReplay: true,
          clientMigrationId,
          countersImported: Number(existing.counters_imported),
          eventsImported: Number(existing.events_imported),
          payloadSha256: existing.payload_sha256,
          migratedCounters: Number(existing.counters_imported),
          skippedCounters: 0,
          migratedLogs: Number(existing.events_imported),
          skippedLogs: 0,
          counters: userCountersRes.rows.map(mapCounterRow)
        }
      };
    }

    const createdCounters: CounterDto[] = [];
    let eventsImported = 0;

    for (const cInput of input.counters) {
      const lastInc = cInput.lastIncrementAmount > 0 ? cInput.lastIncrementAmount : 10;

      // Preserve exact input order for ties on identical millisecond timestamps
      const orderedLogs = cInput.logs
        .map((log, idx) => ({ log, idx }))
        .sort((a, b) => a.log.timestampMs - b.log.timestampMs || a.idx - b.idx);

      let runningCount = 0;
      const computedLogs = orderedLogs.map(({ log }) => {
        runningCount += log.amountChanged;
        return {
          occurredAtIso: new Date(log.timestampMs).toISOString(),
          amountChanged: log.amountChanged,
          resultingCount: runningCount
        };
      });

      const finalCount =
        computedLogs.length > 0 ? runningCount : (cInput.currentCount ?? 0);

      const counterRes = await tx.query<CounterRow>(
        `INSERT INTO counters (user_id, name, current_count, last_increment_amount, is_expanded, sort_order)
         VALUES ($1, $2, $3, $4, $5, $6)
         RETURNING id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at`,
        [userId, cInput.name, finalCount, lastInc, cInput.isExpanded, cInput.sortOrder]
      );
      const created = counterRes.rows[0];

      for (const log of computedLogs) {
        await tx.query(
          `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count)
           VALUES ($1, $2, $3::timestamptz, $4, $5)`,
          [created.id, userId, log.occurredAtIso, log.amountChanged, log.resultingCount]
        );
        eventsImported += 1;
      }

      createdCounters.push(mapCounterRow(created));
    }

    await tx.query(
      `INSERT INTO client_migrations (user_id, client_migration_id, source_app_version, counters_imported, events_imported, payload_sha256)
       VALUES ($1, $2, $3, $4, $5, $6)`,
      [
        userId,
        clientMigrationId,
        input.sourceAppVersion ?? null,
        createdCounters.length,
        eventsImported,
        payloadSha256
      ]
    );

    return {
      statusCode: 201,
      body: {
        idempotentReplay: false,
        clientMigrationId,
        countersImported: createdCounters.length,
        eventsImported,
        payloadSha256,
        migratedCounters: createdCounters.length,
        skippedCounters: 0,
        migratedLogs: eventsImported,
        skippedLogs: 0,
        counters: createdCounters
      }
    };
  });
}

export async function exportJson(
  db: DbClient,
  userId: string
): Promise<LosslessExportPayload> {
  const nowMs = Date.now();
  const [countersRes, logsRes] = await Promise.all([
    db.query<CounterRow>(
      `SELECT id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at
       FROM counters
       WHERE user_id = $1
       ORDER BY sort_order ASC, created_at ASC`,
      [userId]
    ),
    db.query<EventLogRow>(
      `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
       FROM event_logs
       WHERE user_id = $1
       ORDER BY occurred_at ASC, seq ASC`,
      [userId]
    )
  ]);

  const logsByCounter = new Map<string, EventLogRow[]>();
  for (const log of logsRes.rows) {
    const arr = logsByCounter.get(log.counter_id);
    if (arr) {
      arr.push(log);
    } else {
      logsByCounter.set(log.counter_id, [log]);
    }
  }

  return {
    schemaVersion: 1,
    exportedAt: new Date(nowMs).toISOString(),
    exportedAtMs: nowMs,
    counters: countersRes.rows.map((c) => ({
      name: c.name,
      currentCount: Number(c.current_count),
      lastIncrementAmount: Number(c.last_increment_amount),
      isExpanded: Boolean(c.is_expanded),
      sortOrder: Number(c.sort_order),
      logs: (logsByCounter.get(c.id) ?? []).map((l) => ({
        seq: Number(l.seq),
        timestampMs: toEpochMs(l.occurred_at),
        amountChanged: Number(l.amount_changed),
        resultingCount: Number(l.resulting_count)
      }))
    }))
  };
}

export async function importJson(
  db: DbClient,
  userId: string,
  payload: LosslessExportPayload
): Promise<{ countersImported: number; eventsImported: number; counters: CounterDto[] }> {
  return db.transaction(async (tx) => {
    const createdCounters: CounterDto[] = [];
    let eventsImported = 0;

    for (const cInput of payload.counters) {
      const lastInc = cInput.lastIncrementAmount > 0 ? cInput.lastIncrementAmount : 10;
      const orderedLogs = [...cInput.logs].sort(
        (a, b) => a.timestampMs - b.timestampMs || a.seq - b.seq
      );

      let runningCount = 0;
      const computedLogs = orderedLogs.map((log) => {
        runningCount += log.amountChanged;
        return {
          occurredAtIso: new Date(log.timestampMs).toISOString(),
          amountChanged: log.amountChanged,
          resultingCount: runningCount
        };
      });

      const finalCount = computedLogs.length > 0 ? runningCount : cInput.currentCount;

      const counterRes = await tx.query<CounterRow>(
        `INSERT INTO counters (user_id, name, current_count, last_increment_amount, is_expanded, sort_order)
         VALUES ($1, $2, $3, $4, $5, $6)
         RETURNING id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at`,
        [userId, cInput.name, finalCount, lastInc, cInput.isExpanded, cInput.sortOrder]
      );
      const created = counterRes.rows[0];

      for (const log of computedLogs) {
        await tx.query(
          `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count)
           VALUES ($1, $2, $3::timestamptz, $4, $5)`,
          [created.id, userId, log.occurredAtIso, log.amountChanged, log.resultingCount]
        );
        eventsImported += 1;
      }

      createdCounters.push(mapCounterRow(created));
    }

    return {
      countersImported: createdCounters.length,
      eventsImported,
      counters: createdCounters
    };
  });
}

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

export async function exportText(
  db: DbClient,
  userId: string,
  timezoneOffsetMinutes = 0
): Promise<{ text: string }> {
  const offsetMs = timezoneOffsetMinutes * 60_000;

  const [countersRes, logsRes] = await Promise.all([
    db.query<CounterRow>(
      `SELECT id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at
       FROM counters
       WHERE user_id = $1
       ORDER BY sort_order ASC, created_at ASC`,
      [userId]
    ),
    db.query<EventLogRow>(
      `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
       FROM event_logs
       WHERE user_id = $1
       ORDER BY occurred_at ASC, seq ASC`,
      [userId]
    )
  ]);

  const logsByCounter = new Map<string, EventLogRow[]>();
  for (const log of logsRes.rows) {
    const arr = logsByCounter.get(log.counter_id);
    if (arr) {
      arr.push(log);
    } else {
      logsByCounter.set(log.counter_id, [log]);
    }
  }

  const blocks: string[] = [];

  for (const counter of countersRes.rows) {
    const logs = logsByCounter.get(counter.id) ?? [];
    if (logs.length === 0) continue;

    // Group by calendar day (YYYY-MM-DD key for chronological sort, MM/DD/YY for display)
    const byDay = new Map<string, { label: string; amounts: number[] }>();
    for (const log of logs) {
      const shifted = new Date(toEpochMs(log.occurred_at) + offsetMs);
      const yyyy = shifted.getUTCFullYear();
      const mm = pad2(shifted.getUTCMonth() + 1);
      const dd = pad2(shifted.getUTCDate());
      const yy = pad2(yyyy % 100);
      const sortKey = `${yyyy}-${mm}-${dd}`;
      const label = `${mm}/${dd}/${yy}`;
      const existing = byDay.get(sortKey);
      if (existing) {
        existing.amounts.push(Number(log.amount_changed));
      } else {
        byDay.set(sortKey, { label, amounts: [Number(log.amount_changed)] });
      }
    }

    const sortedKeys = [...byDay.keys()].sort();
    const lines = [counter.name];
    for (const key of sortedKeys) {
      const entry = byDay.get(key)!;
      lines.push(`${entry.label} ${entry.amounts.join(' ')}`);
    }
    blocks.push(lines.join('\n'));
  }

  return { text: blocks.join('\n\n').trim() };
}

const LEGACY_DATA_REGEX = /^(\d{1,2}\/\d{1,2}(?:\/\d{2,4})?)\s+(.+)$/;

export async function importText(
  db: DbClient,
  userId: string,
  input: TextImportRequest
): Promise<TextImportResponseDto> {
  const offsetMs = (input.timezoneOffsetMinutes ?? 0) * 60_000;
  const currentYear = new Date().getUTCFullYear();
  const lines = input.text
    .split(/\r?\n/)
    .map((l) => l.trim())
    .filter((l) => l.length > 0);

  let currentCounterName: string | null = null;
  const pendingData = new Map<string, Array<{ timestampMs: number; amount: number }>>();
  const importedByCounter: Record<string, number> = {};
  let totalLogsImported = 0;

  for (const line of lines) {
    const match = LEGACY_DATA_REGEX.exec(line);
    if (match) {
      if (!currentCounterName) continue;

      const dateStr = match[1];
      const valuesStr = match[2];
      const dateParts = dateStr.split('/');
      const month = Number.parseInt(dateParts[0], 10);
      const day = Number.parseInt(dateParts[1], 10);
      let year = dateParts.length > 2 ? Number.parseInt(dateParts[2], 10) : currentYear;
      if (year < 100) year += 2000;

      if (month < 1 || month > 12 || day < 1 || day > 31) continue;

      const noonUtc = Date.UTC(year, month - 1, day, 12, 0, 0, 0);
      const timestampMs = noonUtc - offsetMs;

      const amounts = valuesStr
        .split(/\s+/)
        .filter((s) => s.length > 0)
        .map((s) => Number.parseInt(s, 10))
        .filter((n) => Number.isInteger(n));

      if (amounts.length > 0) {
        const list = pendingData.get(currentCounterName) ?? [];
        for (const amount of amounts) {
          list.push({ timestampMs, amount });
        }
        pendingData.set(currentCounterName, list);
        importedByCounter[currentCounterName] =
          (importedByCounter[currentCounterName] ?? 0) + amounts.length;
        totalLogsImported += amounts.length;
      }
    } else {
      currentCounterName = line;
    }
  }

  if (pendingData.size === 0) {
    throw new AppError(400, 'VALIDATION_ERROR', 'No valid data found in import text.');
  }

  await db.transaction(async (tx) => {
    for (const [name, newEntries] of pendingData.entries()) {
      const existingCounterRes = await tx.query<CounterRow>(
        `SELECT id, user_id, name, current_count, last_increment_amount, is_expanded, sort_order, created_at, updated_at
         FROM counters
         WHERE user_id = $1 AND name = $2
         ORDER BY created_at ASC
         LIMIT 1
         FOR UPDATE`,
        [userId, name]
      );

      let counterId: string;
      if (existingCounterRes.rows[0]) {
        counterId = existingCounterRes.rows[0].id;
      } else {
        const maxOrderRes = await tx.query<{ next_order: number }>(
          `SELECT COALESCE(MAX(sort_order) + 1, 0)::int AS next_order FROM counters WHERE user_id = $1`,
          [userId]
        );
        const ins = await tx.query<{ id: string }>(
          `INSERT INTO counters (user_id, name, current_count, last_increment_amount, is_expanded, sort_order)
           VALUES ($1, $2, 0, 10, TRUE, $3)
           RETURNING id`,
          [userId, name, Number(maxOrderRes.rows[0]?.next_order ?? 0)]
        );
        counterId = ins.rows[0].id;
      }

      const existingLogsRes = await tx.query<EventLogRow>(
        `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
         FROM event_logs
         WHERE counter_id = $1 AND user_id = $2
         ORDER BY occurred_at ASC, seq ASC`,
        [counterId, userId]
      );

      const merged = [
        ...existingLogsRes.rows.map((r, idx) => ({
          timestampMs: toEpochMs(r.occurred_at),
          amount: Number(r.amount_changed),
          order: idx
        })),
        ...newEntries.map((e, idx) => ({
          timestampMs: e.timestampMs,
          amount: e.amount,
          order: existingLogsRes.rows.length + idx
        }))
      ].sort((a, b) => a.timestampMs - b.timestampMs || a.order - b.order);

      await tx.query(`DELETE FROM event_logs WHERE counter_id = $1 AND user_id = $2`, [
        counterId,
        userId
      ]);

      let runningCount = 0;
      for (const entry of merged) {
        runningCount += entry.amount;
        await tx.query(
          `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count)
           VALUES ($1, $2, $3::timestamptz, $4, $5)`,
          [counterId, userId, new Date(entry.timestampMs).toISOString(), entry.amount, runningCount]
        );
      }

      await tx.query(
        `UPDATE counters SET current_count = $1, updated_at = NOW() WHERE id = $2 AND user_id = $3`,
        [runningCount, counterId, userId]
      );
    }
  });

  return { importedByCounter, totalLogsImported };
}
