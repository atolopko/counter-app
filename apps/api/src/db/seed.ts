import { loadConfig } from '../config.js';
import { createDbClient } from './client.js';
import { runMigrations } from './migrate.js';

async function main() {
  const config = loadConfig();
  const db = createDbClient({
    databaseUrl: config.DATABASE_URL,
    pgliteDataDir: config.PGLITE_DATA_DIR
  });

  try {
    await runMigrations(db, {
      initialAdminEmail: config.INITIAL_ADMIN_EMAIL,
      initialAdminName: config.INITIAL_ADMIN_NAME
    });

    const userRes = await db.query<{ id: string }>(
      'SELECT id FROM users ORDER BY created_at ASC LIMIT 1'
    );
    const userId = userRes.rows[0].id;

    const existing = await db.query<{ count: string }>(
      'SELECT COUNT(*)::text AS count FROM counters WHERE user_id = $1',
      [userId]
    );

    if (Number(existing.rows[0].count) === 0) {
      const now = Date.now();
      const dayMs = 24 * 60 * 60 * 1000;

      const pushups = (
        await db.query<{ id: string }>(
          `INSERT INTO counters (user_id, name, current_count, last_increment_amount, is_expanded, sort_order)
           VALUES ($1, 'Push-ups', 65, 25, TRUE, 0)
           RETURNING id`,
          [userId]
        )
      ).rows[0].id;

      const pushupEvents = [
        { offsetMs: -2 * dayMs, amount: 20, resulting: 20 },
        { offsetMs: -1 * dayMs, amount: 20, resulting: 40 },
        { offsetMs: -60_000, amount: 25, resulting: 65 }
      ];
      for (const evt of pushupEvents) {
        await db.query(
          `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count)
           VALUES ($1, $2, $3, $4, $5)`,
          [pushups, userId, new Date(now + evt.offsetMs).toISOString(), evt.amount, evt.resulting]
        );
      }

      const water = (
        await db.query<{ id: string }>(
          `INSERT INTO counters (user_id, name, current_count, last_increment_amount, is_expanded, sort_order)
           VALUES ($1, 'Glasses of Water', 6, 1, TRUE, 1)
           RETURNING id`,
          [userId]
        )
      ).rows[0].id;

      const waterEvents = [
        { offsetMs: -1 * dayMs, amount: 4, resulting: 4 },
        { offsetMs: -3_600_000, amount: 1, resulting: 5 },
        { offsetMs: -30_000, amount: 1, resulting: 6 }
      ];
      for (const evt of waterEvents) {
        await db.query(
          `INSERT INTO event_logs (counter_id, user_id, occurred_at, amount_changed, resulting_count)
           VALUES ($1, $2, $3, $4, $5)`,
          [water, userId, new Date(now + evt.offsetMs).toISOString(), evt.amount, evt.resulting]
        );
      }
    }

    console.log('Demo seed complete (Push-ups, Glasses of Water).');
  } finally {
    await db.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
