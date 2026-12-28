import type { CounterDto, LosslessExportPayload } from '@counter-app/shared';
import type { DbClient } from '../db/client.js';
import {
  type CounterRow,
  type EventLogRow,
  mapCounterRow,
  toEpochMs
} from './counterService.js';

export async function exportJson(
  db: DbClient,
  userId: string
): Promise<LosslessExportPayload> {
  const nowMs = Date.now();
  const [countersRes, logsRes] = await Promise.all([
    db.query<CounterRow>(
      `SELECT id, user_id, name, current_count, last_increment_amount, increment_step, daily_goal, weekly_goal, monthly_goal, yearly_goal, is_expanded, sort_order, created_at, updated_at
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
      incrementStep: Number(c.increment_step),
      dailyGoal: c.daily_goal === null || c.daily_goal === undefined ? null : Number(c.daily_goal),
      weeklyGoal: c.weekly_goal === null || c.weekly_goal === undefined ? null : Number(c.weekly_goal),
      monthlyGoal: c.monthly_goal === null || c.monthly_goal === undefined ? null : Number(c.monthly_goal),
      yearlyGoal: c.yearly_goal === null || c.yearly_goal === undefined ? null : Number(c.yearly_goal),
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
      const incStep =
        cInput.incrementStep !== undefined && cInput.incrementStep > 0 ? cInput.incrementStep : 1;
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
        `INSERT INTO counters (user_id, name, current_count, last_increment_amount, increment_step, daily_goal, weekly_goal, monthly_goal, yearly_goal, is_expanded, sort_order)
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11)
         RETURNING id, user_id, name, current_count, last_increment_amount, increment_step, daily_goal, weekly_goal, monthly_goal, yearly_goal, is_expanded, sort_order, created_at, updated_at`,
        [
          userId,
          cInput.name,
          finalCount,
          lastInc,
          incStep,
          cInput.dailyGoal ?? null,
          cInput.weeklyGoal ?? null,
          cInput.monthlyGoal ?? null,
          cInput.yearlyGoal ?? null,
          cInput.isExpanded,
          cInput.sortOrder
        ]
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
