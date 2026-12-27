import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { createDbClient, type DbClient } from '../src/db/client.js';
import { runMigrations } from '../src/db/migrate.js';

const ADMIN_EMAIL = 'admin@counterapp.local';
const OTHER_EMAIL = 'other@counterapp.local';

describe('Bulk Room Migration, Lossless JSON & Legacy Text IO (PGlite)', () => {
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

    // Invite a second user to test migration scoping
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

  it('imports Room DB bulk migration with exact millisecond timestamps, seq order, and idempotent replay', async () => {
    const ts1 = 1735689600123; // 2025-01-01T00:00:00.123Z
    const ts2 = 1735776000456; // 2025-01-02T00:00:00.456Z
    const tsSame = 1735862400789; // 2025-01-03T00:00:00.789Z (two events at identical ms)

    const payload = {
      clientMigrationId: 'android-room-migration-v1',
      sourceAppVersion: '1.4.2',
      counters: [
        {
          legacyCounterId: 1,
          name: 'Push-ups',
          currentCount: 999, // intentionally stale — server must recompute!
          lastIncrementAmount: 20,
          isExpanded: true,
          sortOrder: 0,
          logs: [
            { legacyLogId: 101, timestampMs: ts1, amountChanged: 15 },
            { legacyLogId: 102, timestampMs: ts2, amountChanged: 20 },
            { legacyLogId: 103, timestampMs: tsSame, amountChanged: 10 },
            { legacyLogId: 104, timestampMs: tsSame, amountChanged: 5 }
          ]
        },
        {
          legacyCounterId: 2,
          name: 'Meditation Minutes',
          lastIncrementAmount: 5,
          isExpanded: false,
          sortOrder: 1,
          logs: [{ legacyLogId: 201, timestampMs: ts2, amountChanged: 12 }]
        }
      ]
    };

    // First import -> 201
    const first = await app.inject({
      method: 'POST',
      url: '/api/v1/migrations/import',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload
    });
    expect(first.statusCode).toBe(201);
    const firstBody = first.json();
    expect(firstBody.idempotentReplay).toBe(false);
    expect(firstBody.countersImported).toBe(2);
    expect(firstBody.eventsImported).toBe(5);
    expect(firstBody.payloadSha256).toMatch(/^[0-9a-f]{64}$/);
    expect(firstBody.counters).toHaveLength(2);

    const pushups = firstBody.counters.find((c: { name: string }) => c.name === 'Push-ups');
    expect(pushups.currentCount).toBe(50); // 15 + 20 + 10 + 5 = 50 (recomputed!)
    expect(pushups.lastIncrementAmount).toBe(20);

    // Verify exact millisecond timestamps and seq tie-breaking order
    const logsRes = await app.inject({
      method: 'GET',
      url: `/api/v1/counters/${pushups.id}/logs`,
      headers: { 'x-dev-user-email': ADMIN_EMAIL }
    });
    expect(logsRes.statusCode).toBe(200);
    const logs = logsRes.json().logs; // DESC order
    expect(logs.map((l: { timestampMs: number }) => l.timestampMs)).toEqual([
      tsSame,
      tsSame,
      ts2,
      ts1
    ]);
    expect(logs.map((l: { amountChanged: number }) => l.amountChanged)).toEqual([5, 10, 20, 15]);
    expect(logs.map((l: { resultingCount: number }) => l.resultingCount)).toEqual([50, 45, 35, 15]);
    expect(logs[0].seq).toBeGreaterThan(logs[1].seq);

    // Replay same clientMigrationId -> 200 idempotentReplay without duplicating data
    const replay = await app.inject({
      method: 'POST',
      url: '/api/v1/migrations/import',
      headers: { 'x-dev-user-email': ADMIN_EMAIL },
      payload
    });
    expect(replay.statusCode).toBe(200);
    expect(replay.json().idempotentReplay).toBe(true);
    expect(replay.json().countersImported).toBe(2);
    expect(replay.json().eventsImported).toBe(5);
    expect(replay.json().payloadSha256).toBe(firstBody.payloadSha256);

    // Confirm no duplicate counters were created
    const listAfterReplay = await app.inject({
      method: 'GET',
      url: '/api/v1/counters',
      headers: { 'x-dev-user-email': ADMIN_EMAIL }
    });
    expect(listAfterReplay.json().counters).toHaveLength(2);
  });

  it('round-trips lossless JSON export and import into another user account', async () => {
    const exported = await app.inject({
      method: 'GET',
      url: '/api/v1/export/json',
      headers: { 'x-dev-user-email': ADMIN_EMAIL }
    });
    expect(exported.statusCode).toBe(200);
    const jsonBackup = exported.json();
    expect(jsonBackup.schemaVersion).toBe(1);
    expect(jsonBackup.counters).toHaveLength(2);
    expect(jsonBackup.counters[0].logs[0].timestampMs).toBe(1735689600123);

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
    expect(otherBackup.counters[0].lastIncrementAmount).toBe(20);
    expect(otherBackup.counters[0].isExpanded).toBe(true);
    expect(otherBackup.counters[0].sortOrder).toBe(0);
    expect(otherBackup.counters[0].logs.map((l: { timestampMs: number }) => l.timestampMs)).toEqual(
      jsonBackup.counters[0].logs.map((l: { timestampMs: number }) => l.timestampMs)
    );
    expect(
      otherBackup.counters[0].logs.map((l: { resultingCount: number }) => l.resultingCount)
    ).toEqual([15, 35, 45, 50]);
  });

  it('supports backwards-compatible legacy MM/DD/YY text export and import', async () => {
    const exportedText = await app.inject({
      method: 'GET',
      url: '/api/v1/export/text',
      headers: { 'x-dev-user-email': ADMIN_EMAIL }
    });
    expect(exportedText.statusCode).toBe(200);
    const text: string = exportedText.json().text;
    expect(text).toContain('Push-ups\n01/01/25 15\n01/02/25 20\n01/03/25 10 5');
    expect(text).toContain('Meditation Minutes\n01/02/25 12');

    // Import legacy text into OTHER_EMAIL (adds a brand new counter and merges into existing)
    const legacyText = `
Squats
02/14/25 30 20
02/15/25 25

Meditation Minutes
02/16/25 18
`.trim();

    const importRes = await app.inject({
      method: 'POST',
      url: '/api/v1/import/text',
      headers: { 'x-dev-user-email': OTHER_EMAIL },
      payload: { text: legacyText }
    });
    expect(importRes.statusCode).toBe(200);
    expect(importRes.json()).toEqual({
      importedByCounter: {
        Squats: 3,
        'Meditation Minutes': 1
      },
      totalLogsImported: 4
    });

    const otherCounters = await app.inject({
      method: 'GET',
      url: '/api/v1/counters',
      headers: { 'x-dev-user-email': OTHER_EMAIL }
    });
    const squats = otherCounters.json().counters.find((c: { name: string }) => c.name === 'Squats');
    const med = otherCounters
      .json()
      .counters.find((c: { name: string }) => c.name === 'Meditation Minutes');
    expect(squats.currentCount).toBe(75); // 30 + 20 + 25
    expect(med.currentCount).toBe(30); // 12 existing + 18 imported

    // Rejects invalid text with no data lines
    const invalidRes = await app.inject({
      method: 'POST',
      url: '/api/v1/import/text',
      headers: { 'x-dev-user-email': OTHER_EMAIL },
      payload: { text: 'Just a counter name with no dates' }
    });
    expect(invalidRes.statusCode).toBe(400);
  });
});
