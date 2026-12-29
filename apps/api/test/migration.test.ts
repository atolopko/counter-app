import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { createDbClient, type DbClient } from '../src/db/client.js';
import { runMigrations } from '../src/db/migrate.js';

const ADMIN_EMAIL = 'admin@counterapp.local';
const OTHER_EMAIL = 'other@counterapp.local';

describe('Lossless JSON Export & Import (PGlite)', () => {
  let db: DbClient;
  let app: FastifyInstance;

  beforeAll(async () => {
    db = createDbClient({ pgliteDataDir: ':memory:' });
    await runMigrations(db, {
      initialAdminEmail: ADMIN_EMAIL,
      initialAdminName: 'Counter Admin'
    });

    const config = loadConfig({
      APP_ENV: 'local',
      NODE_ENV: 'test',
      AUTH_MODE: 'dev',
      INITIAL_ADMIN_EMAIL: ADMIN_EMAIL,
      LOG_LEVEL: 'silent'
    });

    const built = await buildApp({ config, db });
    app = built.app;
    await app.ready();

    // Invite a second user to test cross-account JSON export/import
    await app.inject({
      method: 'POST',
      url: '/api/v1/users',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload: { email: OTHER_EMAIL, displayName: 'Other User' }
    });
  });

  afterAll(async () => {
    await app.close();
    await db.close();
  });

  it('drops legacy client_migrations table and does not expose /api/v1/migrations/import', async () => {
    const tableCheck = await db.query<{ reg: string | null }>(
      "SELECT to_regclass('public.client_migrations') AS reg"
    );
    expect(tableCheck.rows[0]?.reg).toBeNull();

    const res = await app.inject({
      method: 'POST',
      url: '/api/v1/migrations/import',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload: { counters: [] }
    });
    expect(res.statusCode).toBe(404);
  });

  it('round-trips lossless JSON export and import into another user account', async () => {
    const ts1 = 1735689600123; // 2025-01-01T00:00:00.123Z
    const ts2 = 1735776000456; // 2025-01-02T00:00:00.456Z
    const tsSame = 1735862400789; // 2025-01-03T00:00:00.789Z (two events at identical ms)

    // Seed counters and logs for ADMIN_EMAIL via standard API
    const pushupsRes = await app.inject({
      method: 'POST',
      url: '/api/v1/counters',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload: {
        name: 'Push-ups',
        lastIncrementAmount: 20,
        incrementStep: 5,
        dailyGoal: 50,
        weeklyGoal: 300,
        monthlyGoal: 1200,
        yearlyGoal: 15000,
        isExpanded: true,
        sortOrder: 0
      }
    });
    expect(pushupsRes.statusCode).toBe(201);
    const pushupsId = pushupsRes.json().id as string;

    for (const entry of [
      { amount: 15, timestampMs: ts1 },
      { amount: 20, timestampMs: ts2 },
      { amount: 10, timestampMs: tsSame },
      { amount: 5, timestampMs: tsSame }
    ]) {
      const incRes = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${pushupsId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: entry
      });
      expect(incRes.statusCode).toBe(200);
    }

    const meditationRes = await app.inject({
      method: 'POST',
      url: '/api/v1/counters',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload: {
        name: 'Meditation Minutes',
        lastIncrementAmount: 5,
        isExpanded: false,
        sortOrder: 1
      }
    });
    expect(meditationRes.statusCode).toBe(201);
    const meditationId = meditationRes.json().id as string;

    const medIncRes = await app.inject({
      method: 'POST',
      url: `/api/v1/counters/${meditationId}/increment`,
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload: { amount: 12, timestampMs: ts2 }
    });
    expect(medIncRes.statusCode).toBe(200);

    const exported = await app.inject({
      method: 'GET',
      url: '/api/v1/export/json',
      headers: { 'x-dev-user-email': ADMIN_EMAIL }
    });
    expect(exported.statusCode).toBe(200);
    const jsonBackup = exported.json();
    expect(jsonBackup.schemaVersion).toBe(1);
    expect(jsonBackup.counters).toHaveLength(2);
    expect(jsonBackup.counters[0].incrementStep).toBe(5);
    expect(jsonBackup.counters[0].dailyGoal).toBe(50);
    expect(jsonBackup.counters[0].weeklyGoal).toBe(300);
    expect(jsonBackup.counters[0].monthlyGoal).toBe(1200);
    expect(jsonBackup.counters[0].yearlyGoal).toBe(15000);
    expect(jsonBackup.counters[1].incrementStep).toBe(1);
    expect(jsonBackup.counters[1].dailyGoal).toBeNull();
    expect(jsonBackup.counters[1].weeklyGoal).toBeNull();
    expect(jsonBackup.counters[1].monthlyGoal).toBeNull();
    expect(jsonBackup.counters[1].yearlyGoal).toBeNull();
    expect(jsonBackup.counters[0].logs[0].timestampMs).toBe(ts1);

    // Import into OTHER_EMAIL
    const imported = await app.inject({
      method: 'POST',
      url: '/api/v1/import/json',
      headers: { 'x-dev-user-email': OTHER_EMAIL },
      payload: jsonBackup
    });
    expect(imported.statusCode).toBe(201);
    expect(imported.json().countersImported).toBe(2);
    expect(imported.json().eventsImported).toBe(5);

    // Re-export from OTHER_EMAIL and verify exact fidelity
    const reExported = await app.inject({
      method: 'GET',
      url: '/api/v1/export/json',
      headers: { 'x-dev-user-email': OTHER_EMAIL }
    });
    expect(reExported.statusCode).toBe(200);
    const otherBackup = reExported.json();
    expect(otherBackup.counters).toHaveLength(2);
    expect(otherBackup.counters[0].name).toBe('Push-ups');
    expect(otherBackup.counters[0].currentCount).toBe(50);
    expect(otherBackup.counters[0].lastIncrementAmount).toBe(5);
    expect(otherBackup.counters[0].incrementStep).toBe(5);
    expect(otherBackup.counters[0].dailyGoal).toBe(50);
    expect(otherBackup.counters[0].weeklyGoal).toBe(300);
    expect(otherBackup.counters[0].monthlyGoal).toBe(1200);
    expect(otherBackup.counters[0].yearlyGoal).toBe(15000);
    expect(otherBackup.counters[0].isExpanded).toBe(true);
    expect(otherBackup.counters[0].sortOrder).toBe(0);
    expect(otherBackup.counters[1].incrementStep).toBe(1);
    expect(otherBackup.counters[1].dailyGoal).toBeNull();
    expect(otherBackup.counters[1].weeklyGoal).toBeNull();
    expect(otherBackup.counters[1].monthlyGoal).toBeNull();
    expect(otherBackup.counters[1].yearlyGoal).toBeNull();
    expect(otherBackup.counters[0].logs.map((l: { timestampMs: number }) => l.timestampMs)).toEqual(
      jsonBackup.counters[0].logs.map((l: { timestampMs: number }) => l.timestampMs)
    );
    expect(
      otherBackup.counters[0].logs.map((l: { resultingCount: number }) => l.resultingCount)
    ).toEqual([15, 35, 45, 50]);
  });

  it('imports legacy v1 JSON payloads without incrementStep and defaults incrementStep to 1', async () => {
    const legacyPayload = {
      schemaVersion: 1,
      exportedAt: '2025-01-01T00:00:00.000Z',
      exportedAtMs: 1735689600000,
      counters: [
        {
          name: 'Legacy Counter',
          currentCount: 10,
          lastIncrementAmount: 10,
          isExpanded: true,
          sortOrder: 0,
          logs: [
            {
              seq: 1,
              timestampMs: 1735689600000,
              amountChanged: 10,
              resultingCount: 10
            }
          ]
        }
      ]
    };

    const imported = await app.inject({
      method: 'POST',
      url: '/api/v1/import/json',
      headers: { 'x-dev-user-email': OTHER_EMAIL },
      payload: legacyPayload
    });
    expect(imported.statusCode).toBe(201);
    expect(imported.json().countersImported).toBe(1);
    expect(imported.json().counters[0].name).toBe('Legacy Counter');
    expect(imported.json().counters[0].incrementStep).toBe(1);
    expect(imported.json().counters[0].dailyGoal).toBeNull();
    expect(imported.json().counters[0].weeklyGoal).toBeNull();
    expect(imported.json().counters[0].monthlyGoal).toBeNull();
    expect(imported.json().counters[0].yearlyGoal).toBeNull();
  });
});
