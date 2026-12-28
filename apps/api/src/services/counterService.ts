import type {
  CounterDto,
  CounterSummaryDto,
  CreateCounterRequest,
  EventLogDto,
  IncrementCounterRequest,
  UpdateCounterRequest,
  UpdateEventLogRequest
} from '@counter-app/shared';
import type { DbClient, QueryExecutor } from '../db/client.js';
import { AppError } from '../plugins/errorHandler.js';

export interface CounterRow extends Record<string, unknown> {
  id: string;
  user_id: string;
  name: string;
  current_count: number;
  last_increment_amount: number;
  increment_step: number;
  is_expanded: boolean;
  sort_order: number;
  created_at: string | Date;
  updated_at: string | Date;
  added_today?: number;
}

export interface EventLogRow extends Record<string, unknown> {
  id: string;
  counter_id: string;
  seq: string | number | bigint;
  occurred_at: string | Date;
  amount_changed: number;
  resulting_count: number;
  client_event_id?: string | null;
  created_at: string | Date;
}

export function toIso(val: string | Date): string {
  return val instanceof Date ? val.toISOString() : new Date(val).toISOString();
}

export function toEpochMs(val: string | Date): number {
  return val instanceof Date ? val.getTime() : Date.parse(val);
}

export function mapCounterRow(row: CounterRow): CounterDto {
  return {
    id: row.id,
    userId: row.user_id,
    name: row.name,
    currentCount: Number(row.current_count),
    lastIncrementAmount: Number(row.last_increment_amount),
    incrementStep: Number(row.increment_step),
    isExpanded: Boolean(row.is_expanded),
    sortOrder: Number(row.sort_order),
    createdAt: toIso(row.created_at),
    updatedAt: toIso(row.updated_at)
  };
}

export function mapEventLogRow(row: EventLogRow): EventLogDto {
  return {
    id: row.id,
    counterId: row.counter_id,
    seq: Number(row.seq),
    timestampMs: toEpochMs(row.occurred_at),
    occurredAt: toIso(row.occurred_at),
    amountChanged: Number(row.amount_changed),
    resultingCount: Number(row.resulting_count),
    createdAt: toIso(row.created_at)
  };
}

export function defaultDayStartMs(): number {
  const now = new Date();
  return Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
}

/**
 * Recalculates `resulting_count` across all logs for a counter in `(occurred_at ASC, seq ASC)` order
 * and updates `counters.current_count` & `updated_at`. Must be called inside a transaction with the
 * counter row locked.
 */
export async function recalculateCounterLogs(
  tx: QueryExecutor,
  counterId: string,
  userId: string
): Promise<{ counter: CounterDto; logsById: Map<string, EventLogDto> }> {
  const logsRes = await tx.query<EventLogRow>(
    `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
     FROM event_logs
     WHERE counter_id = $1 AND user_id = $2
     ORDER BY occurred_at ASC, seq ASC`,
    [counterId, userId]
  );

  let runningCount = 0;
  const logsById = new Map<string, EventLogDto>();

  for (const row of logsRes.rows) {
    runningCount += Number(row.amount_changed);
    if (Number(row.resulting_count) !== runningCount) {
      await tx.query(
        `UPDATE event_logs SET resulting_count = $1 WHERE id = $2 AND user_id = $3`,
        [runningCount, row.id, userId]
      );
      row.resulting_count = runningCount;
    }
    logsById.set(row.id, mapEventLogRow(row));
  }

  const counterRes = await tx.query<CounterRow>(
    `UPDATE counters
     SET current_count = $1, updated_at = NOW()
     WHERE id = $2 AND user_id = $3
     RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at`,
    [runningCount, counterId, userId]
  );

  if (!counterRes.rows[0]) {
    throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
  }

  return {
    counter: mapCounterRow(counterRes.rows[0]),
    logsById
  };
}

export async function listCounters(
  db: DbClient,
  userId: string,
  dayStartMs: number
): Promise<CounterSummaryDto[]> {
  const dayStartIso = new Date(dayStartMs).toISOString();

  const [countersRes, latestLogsRes] = await Promise.all([
    db.query<CounterRow>(
      `SELECT
         c.id,
         c.user_id,
         c.name,
         c.current_count,
         c.last_increment_amount,
         c.increment_step,
         c.is_expanded,
         c.sort_order,
         c.created_at,
         c.updated_at,
         COALESCE(today.added_today, 0)::int AS added_today
       FROM counters c
       LEFT JOIN (
         SELECT counter_id, SUM(amount_changed)::int AS added_today
         FROM event_logs
         WHERE user_id = $1 AND occurred_at >= $2::timestamptz
         GROUP BY counter_id
       ) today ON today.counter_id = c.id
       WHERE c.user_id = $1
       ORDER BY c.sort_order ASC, c.created_at ASC`,
      [userId, dayStartIso]
    ),
    db.query<EventLogRow>(
      `SELECT DISTINCT ON (counter_id)
         id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
       FROM event_logs
       WHERE user_id = $1
       ORDER BY counter_id, occurred_at DESC, seq DESC`,
      [userId]
    )
  ]);

  const latestByCounter = new Map<string, EventLogDto>();
  for (const row of latestLogsRes.rows) {
    latestByCounter.set(row.counter_id, mapEventLogRow(row));
  }

  return countersRes.rows.map((row) => ({
    ...mapCounterRow(row),
    addedToday: Number(row.added_today ?? 0),
    latestLog: latestByCounter.get(row.id) ?? null
  }));
}

export async function getCounterSummary(
  db: DbClient,
  userId: string,
  counterId: string,
  dayStartMs: number
): Promise<CounterSummaryDto> {
  const dayStartIso = new Date(dayStartMs).toISOString();

  const counterRes = await db.query<CounterRow>(
    `SELECT
       c.id,
       c.user_id,
       c.name,
       c.current_count,
       c.last_increment_amount,
       c.increment_step,
       c.is_expanded,
       c.sort_order,
       c.created_at,
       c.updated_at,
       COALESCE((
         SELECT SUM(e.amount_changed)::int
         FROM event_logs e
         WHERE e.counter_id = c.id AND e.user_id = c.user_id AND e.occurred_at >= $3::timestamptz
       ), 0)::int AS added_today
     FROM counters c
     WHERE c.id = $1 AND c.user_id = $2`,
    [counterId, userId, dayStartIso]
  );

  const row = counterRes.rows[0];
  if (!row) {
    throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
  }

  const latestRes = await db.query<EventLogRow>(
    `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
     FROM event_logs
     WHERE counter_id = $1 AND user_id = $2
     ORDER BY occurred_at DESC, seq DESC
     LIMIT 1`,
    [counterId, userId]
  );

  return {
    ...mapCounterRow(row),
    addedToday: Number(row.added_today ?? 0),
    latestLog: latestRes.rows[0] ? mapEventLogRow(latestRes.rows[0]) : null
  };
}

export async function createCounter(
  db: DbClient,
  userId: string,
  input: CreateCounterRequest
): Promise<CounterDto> {
  if (input.lastIncrementAmount <= 0) {
    throw new AppError(400, 'VALIDATION_ERROR', 'lastIncrementAmount must be greater than 0');
  }
  const incrementStep = input.incrementStep ?? 1;
  if (incrementStep <= 0) {
    throw new AppError(400, 'VALIDATION_ERROR', 'incrementStep must be greater than 0');
  }

  let sortOrder = input.sortOrder;
  if (sortOrder === undefined) {
    const maxRes = await db.query<{ next_order: number }>(
      `SELECT COALESCE(MAX(sort_order) + 1, 0)::int AS next_order FROM counters WHERE user_id = $1`,
      [userId]
    );
    sortOrder = Number(maxRes.rows[0]?.next_order ?? 0);
  }

  const res = await db.query<CounterRow>(
    `INSERT INTO counters (user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order)
     VALUES ($1, $2, 0, $3, $4, $5, $6)
     RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at`,
    [userId, input.name, input.lastIncrementAmount, incrementStep, input.isExpanded, sortOrder]
  );

  return mapCounterRow(res.rows[0]);
}

export async function updateCounter(
  db: DbClient,
  userId: string,
  counterId: string,
  input: UpdateCounterRequest
): Promise<CounterDto> {
  if (input.lastIncrementAmount !== undefined && input.lastIncrementAmount <= 0) {
    throw new AppError(400, 'VALIDATION_ERROR', 'lastIncrementAmount must be greater than 0');
  }
  if (input.incrementStep !== undefined && input.incrementStep <= 0) {
    throw new AppError(400, 'VALIDATION_ERROR', 'incrementStep must be greater than 0');
  }

  const res = await db.query<CounterRow>(
    `UPDATE counters
     SET name = COALESCE($3, name),
         last_increment_amount = COALESCE($4, last_increment_amount),
         increment_step = COALESCE($5, increment_step),
         is_expanded = COALESCE($6, is_expanded),
         sort_order = COALESCE($7, sort_order),
         updated_at = NOW()
     WHERE id = $1 AND user_id = $2
     RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at`,
    [
      counterId,
      userId,
      input.name ?? null,
      input.lastIncrementAmount ?? null,
      input.incrementStep ?? null,
      input.isExpanded ?? null,
      input.sortOrder ?? null
    ]
  );

  if (!res.rows[0]) {
    throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
  }

  return mapCounterRow(res.rows[0]);
}

export async function deleteCounter(
  db: DbClient,
  userId: string,
  counterId: string
): Promise<void> {
  const res = await db.query<{ id: string }>(
    `DELETE FROM counters WHERE id = $1 AND user_id = $2 RETURNING id`,
    [counterId, userId]
  );
  if (!res.rows[0]) {
    throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
  }
}

export async function incrementCounter(
  db: DbClient,
  userId: string,
  counterId: string,
  input: IncrementCounterRequest,
  idempotencyKeyHeader?: string
): Promise<{ counter: CounterDto; log: EventLogDto; idempotentReplay: boolean }> {
  const clientEventId =
    idempotencyKeyHeader?.trim() ||
    input.clientEventId?.trim() ||
    input.idempotencyKey?.trim() ||
    null;

  return db.transaction(async (tx) => {
    const counterRes = await tx.query<CounterRow>(
      `SELECT id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at
       FROM counters
       WHERE id = $1 AND user_id = $2
       FOR UPDATE`,
      [counterId, userId]
    );
    const counterRow = counterRes.rows[0];
    if (!counterRow) {
      throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
    }

    // Check idempotency key / clientEventId replay
    if (clientEventId) {
      const existingRes = await tx.query<EventLogRow>(
        `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
         FROM event_logs
         WHERE user_id = $1 AND client_event_id = $2`,
        [userId, clientEventId]
      );
      const existing = existingRes.rows[0];
      if (existing) {
        if (existing.counter_id !== counterId) {
          throw new AppError(
            409,
            'IDEMPOTENCY_KEY_CONFLICT',
            'Idempotency key was already used for a different counter'
          );
        }
        return {
          counter: mapCounterRow(counterRow),
          log: mapEventLogRow(existing),
          idempotentReplay: true
        };
      }
    }

    const occurredAtIso = new Date(input.timestampMs ?? Date.now()).toISOString();
    const provisionalCount = Number(counterRow.current_count) + input.amount;

    const insertedRes = await tx.query<EventLogRow>(
      `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count, client_event_id)
       VALUES ($1, $2, $3::timestamptz, $4, $5, $6)
       RETURNING id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at`,
      [counterId, userId, occurredAtIso, input.amount, provisionalCount, clientEventId]
    );
    const insertedLog = insertedRes.rows[0];

    // Check if backdated (any existing log has occurred_at > this log's occurred_at)
    const laterRes = await tx.query<{ exists: boolean }>(
      `SELECT EXISTS(
         SELECT 1 FROM event_logs
         WHERE counter_id = $1 AND user_id = $2 AND occurred_at > $3::timestamptz
       ) AS exists`,
      [counterId, userId, occurredAtIso]
    );

    if (laterRes.rows[0]?.exists) {
      const recalc = await recalculateCounterLogs(tx, counterId, userId);
      let finalCounter = recalc.counter;
      if (input.amount > 0) {
        const upd = await tx.query<CounterRow>(
          `UPDATE counters SET last_increment_amount = $1, updated_at = NOW()
           WHERE id = $2 AND user_id = $3
           RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at`,
          [input.amount, counterId, userId]
        );
        finalCounter = mapCounterRow(upd.rows[0]);
      }
      return {
        counter: finalCounter,
        log: recalc.logsById.get(insertedLog.id) ?? mapEventLogRow(insertedLog),
        idempotentReplay: false
      };
    }

    const updatedCounterRes = await tx.query<CounterRow>(
      `UPDATE counters
       SET current_count = $1,
           last_increment_amount = CASE WHEN $2 > 0 THEN $2 ELSE last_increment_amount END,
           updated_at = NOW()
       WHERE id = $3 AND user_id = $4
       RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at`,
      [provisionalCount, input.amount, counterId, userId]
    );

    return {
      counter: mapCounterRow(updatedCounterRes.rows[0]),
      log: mapEventLogRow(insertedLog),
      idempotentReplay: false
    };
  });
}

export async function undoLastIncrement(
  db: DbClient,
  userId: string,
  counterId: string
): Promise<{ counter: CounterDto; undoneLog: EventLogDto | null }> {
  return db.transaction(async (tx) => {
    const counterRes = await tx.query<CounterRow>(
      `SELECT id, user_id, name, current_count, last_increment_amount, increment_step, is_expanded, sort_order, created_at, updated_at
       FROM counters
       WHERE id = $1 AND user_id = $2
       FOR UPDATE`,
      [counterId, userId]
    );
    const counterRow = counterRes.rows[0];
    if (!counterRow) {
      throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
    }

    const latestRes = await tx.query<EventLogRow>(
      `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
       FROM event_logs
       WHERE counter_id = $1 AND user_id = $2
       ORDER BY occurred_at DESC, seq DESC
       LIMIT 1`,
      [counterId, userId]
    );
    const latest = latestRes.rows[0];
    if (!latest) {
      return {
        counter: mapCounterRow(counterRow),
        undoneLog: null
      };
    }

    await tx.query(`DELETE FROM event_logs WHERE id = $1 AND user_id = $2`, [latest.id, userId]);

    const { counter } = await recalculateCounterLogs(tx, counterId, userId);
    return {
      counter,
      undoneLog: mapEventLogRow(latest)
    };
  });
}

export async function listCounterLogs(
  db: DbClient,
  userId: string,
  counterId: string
): Promise<EventLogDto[]> {
  const existsRes = await db.query<{ id: string }>(
    `SELECT id FROM counters WHERE id = $1 AND user_id = $2`,
    [counterId, userId]
  );
  if (!existsRes.rows[0]) {
    throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
  }

  const res = await db.query<EventLogRow>(
    `SELECT id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at
     FROM event_logs
     WHERE counter_id = $1 AND user_id = $2
     ORDER BY occurred_at DESC, seq DESC`,
    [counterId, userId]
  );

  return res.rows.map(mapEventLogRow);
}

export async function updateCounterLog(
  db: DbClient,
  userId: string,
  counterId: string,
  logId: string,
  input: UpdateEventLogRequest
): Promise<{ counter: CounterDto; log: EventLogDto }> {
  return db.transaction(async (tx) => {
    const counterRes = await tx.query<{ id: string }>(
      `SELECT id FROM counters WHERE id = $1 AND user_id = $2 FOR UPDATE`,
      [counterId, userId]
    );
    if (!counterRes.rows[0]) {
      throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
    }

    const updatedRes = await tx.query<EventLogRow>(
      `UPDATE event_logs
       SET amount_changed = COALESCE($4, amount_changed),
           occurred_at = COALESCE($5::timestamptz, occurred_at)
       WHERE id = $1 AND counter_id = $2 AND user_id = $3
       RETURNING id, counter_id, seq, occurred_at, amount_changed, resulting_count, created_at`,
      [
        logId,
        counterId,
        userId,
        input.amountChanged ?? null,
        input.timestampMs !== undefined ? new Date(input.timestampMs).toISOString() : null
      ]
    );

    if (!updatedRes.rows[0]) {
      throw new AppError(404, 'LOG_NOT_FOUND', 'Event log not found');
    }

    const { counter, logsById } = await recalculateCounterLogs(tx, counterId, userId);
    const updatedLog = logsById.get(logId);
    if (!updatedLog) {
      throw new AppError(404, 'LOG_NOT_FOUND', 'Event log not found after recalculation');
    }

    return { counter, log: updatedLog };
  });
}

export async function deleteCounterLog(
  db: DbClient,
  userId: string,
  counterId: string,
  logId: string
): Promise<{ counter: CounterDto; deletedLogId: string }> {
  return db.transaction(async (tx) => {
    const counterRes = await tx.query<{ id: string }>(
      `SELECT id FROM counters WHERE id = $1 AND user_id = $2 FOR UPDATE`,
      [counterId, userId]
    );
    if (!counterRes.rows[0]) {
      throw new AppError(404, 'COUNTER_NOT_FOUND', 'Counter not found');
    }

    const deletedRes = await tx.query<{ id: string }>(
      `DELETE FROM event_logs
       WHERE id = $1 AND counter_id = $2 AND user_id = $3
       RETURNING id`,
      [logId, counterId, userId]
    );

    if (!deletedRes.rows[0]) {
      throw new AppError(404, 'LOG_NOT_FOUND', 'Event log not found');
    }

    const { counter } = await recalculateCounterLogs(tx, counterId, userId);
    return { counter, deletedLogId: logId };
  });
}
