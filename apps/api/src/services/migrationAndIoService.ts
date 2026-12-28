import crypto from 'node:crypto';
import type {
  BulkMigrationRequest,
  BulkMigrationResponseDto,
  CounterDto,
  LosslessExportPayload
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
