import crypto from 'node:crypto';
import type { FastifyInstance } from 'fastify';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { buildApp } from '../src/app.js';
import { loadConfig } from '../src/config.js';
import { createDbClient, type DbClient } from '../src/db/client.js';
import { runMigrations } from '../src/db/migrate.js';

const ADMIN_EMAIL = 'admin@counterapp.local';
const USER_A_EMAIL = 'alice@counterapp.local';
const USER_B_EMAIL = 'bob@counterapp.local';

describe('Count It! API Integration Suite (PGlite)', () => {
  let db: DbClient;
  let app: FastifyInstance;
  let userAId: string;
  let userBId: string;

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
      INITIAL_ADMIN_NAME: 'Counter Admin',
      LOG_LEVEL: 'silent'
    });

    const built = await buildApp({ config, db });
    app = built.app;
    await app.ready();
  });

  afterAll(async () => {
    await app.close();
    await db.close();
  });

  describe('Security & Config Guardrails', () => {
    it('rejects AUTH_MODE=dev when APP_ENV=prod', () => {
      expect(() =>
        loadConfig({
          APP_ENV: 'prod',
          NODE_ENV: 'production',
          AUTH_MODE: 'dev'
        })
      ).toThrow(/AUTH_MODE=dev is strictly forbidden when APP_ENV=prod/);
    });

    it('enforces Firebase token verification and email_verified check in firebase mode', async () => {
      const fbConfig = loadConfig({
        APP_ENV: 'prod',
        NODE_ENV: 'test',
        AUTH_MODE: 'firebase',
        LOG_LEVEL: 'silent'
      });

      const { app: fbApp } = await buildApp({
        config: fbConfig,
        db,
        tokenVerifier: async (token) => {
          if (token === 'valid-admin-token') {
            return {
              email: ADMIN_EMAIL,
              emailVerified: true,
              uid: 'fb-uid-admin-1',
              name: 'Admin'
            };
          }
          if (token === 'unverified-token') {
            return {
              email: ADMIN_EMAIL,
              emailVerified: false,
              uid: 'fb-uid-unverified'
            };
          }
          throw new Error('bad token');
        }
      });
      await fbApp.ready();

      try {
        // X-Dev-User-Email is ignored in firebase/prod mode
        const devAttempt = await fbApp.inject({
          method: 'GET',
          url: '/api/v1/me',
          headers: { 'x-dev-user-email': ADMIN_EMAIL }
        });
        expect(devAttempt.statusCode).toBe(401);

        // Unverified email gets 403
        const unverified = await fbApp.inject({
          method: 'GET',
          url: '/api/v1/me',
          headers: { authorization: 'Bearer unverified-token' }
        });
        expect(unverified.statusCode).toBe(403);
        expect(unverified.json().error.code).toBe('EMAIL_NOT_VERIFIED');

        // Valid verified token succeeds
        const ok = await fbApp.inject({
          method: 'GET',
          url: '/api/v1/me',
          headers: { authorization: 'Bearer valid-admin-token' }
        });
        expect(ok.statusCode).toBe(200);
        expect(ok.json().user.email).toBe(ADMIN_EMAIL);
        expect(ok.json().authMode).toBe('firebase');
      } finally {
        await fbApp.close();
      }
    });
  });

  describe('Health, Observability & Docs', () => {
    it('serves /health, /ready, /metrics, /docs, and /api/v1/admin/metrics', async () => {
      const health = await app.inject({ method: 'GET', url: '/health' });
      expect(health.statusCode).toBe(200);
      expect(health.json().status).toBe('ok');
      expect(health.json().dbDriver).toBe('pglite');

      const ready = await app.inject({ method: 'GET', url: '/ready' });
      expect(ready.statusCode).toBe(200);
      expect(ready.json().status).toBe('ready');

      const metrics = await app.inject({ method: 'GET', url: '/metrics' });
      expect(metrics.statusCode).toBe(200);
      expect(metrics.body).toContain('counter_app_http_requests_total');

      const docsHtml = await app.inject({ method: 'GET', url: '/docs/' });
      expect(docsHtml.statusCode).toBe(200);
      expect(docsHtml.headers['content-type']).toContain('text/html');

      const docs = await app.inject({ method: 'GET', url: '/docs/openapi.json' });
      expect(docs.statusCode).toBe(200);
      expect(docs.json().info.title).toBe('Count It! API');

      const adminMetrics = await app.inject({
        method: 'GET',
        url: '/api/v1/admin/metrics',
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(adminMetrics.statusCode).toBe(200);
      expect(adminMetrics.json().totals.requests).toBeGreaterThanOrEqual(3);
    });
  });

  describe('Auth Allowlist & Admin User Management', () => {
    it('rejects unauthenticated requests with 401 and non-allowlisted users with 403', async () => {
      const unauth = await app.inject({ method: 'GET', url: '/api/v1/me' });
      expect(unauth.statusCode).toBe(401);

      const unknown = await app.inject({
        method: 'GET',
        url: '/api/v1/me',
        headers: { 'x-dev-user-email': 'stranger@example.com' }
      });
      expect(unknown.statusCode).toBe(403);
      expect(unknown.json().error.code).toBe('ACCESS_DENIED');
    });

    it('allows admin to invite, list, and update users, while blocking non-admins with 403', async () => {
      const me = await app.inject({
        method: 'GET',
        url: '/api/v1/me',
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(me.statusCode).toBe(200);
      expect(me.json().user.isAdmin).toBe(true);

      // Invite User A and User B (both non-admin)
      const invA = await app.inject({
        method: 'POST',
        url: '/api/v1/users',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { email: USER_A_EMAIL, displayName: 'Alice', isAdmin: false }
      });
      expect(invA.statusCode).toBe(201);
      userAId = invA.json().id;
      expect(invA.json().isAdmin).toBe(false);

      const invB = await app.inject({
        method: 'POST',
        url: '/api/v1/users',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { email: USER_B_EMAIL, displayName: 'Bob', isAdmin: false }
      });
      expect(invB.statusCode).toBe(201);
      userBId = invB.json().id;

      // Non-admin cannot access /api/v1/users endpoints
      const nonAdminList = await app.inject({
        method: 'GET',
        url: '/api/v1/users',
        headers: { 'x-dev-user-email': USER_A_EMAIL }
      });
      expect(nonAdminList.statusCode).toBe(403);
      expect(nonAdminList.json().error.code).toBe('ADMIN_REQUIRED');

      const nonAdminInvite = await app.inject({
        method: 'POST',
        url: '/api/v1/users',
        headers: { 'x-dev-user-email': USER_A_EMAIL },
        payload: { email: 'charlie@counterapp.local' }
      });
      expect(nonAdminInvite.statusCode).toBe(403);

      const nonAdminPatch = await app.inject({
        method: 'PATCH',
        url: `/api/v1/users/${userBId}`,
        headers: { 'x-dev-user-email': USER_A_EMAIL },
        payload: { isAdmin: true }
      });
      expect(nonAdminPatch.statusCode).toBe(403);

      // Admin lists users
      const list = await app.inject({
        method: 'GET',
        url: '/api/v1/users',
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(list.statusCode).toBe(200);
      expect(list.json().users).toHaveLength(3);

      // Admin can deactivate and reactivate a user
      const deactivate = await app.inject({
        method: 'PATCH',
        url: `/api/v1/users/${userBId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { isActive: false }
      });
      expect(deactivate.statusCode).toBe(200);
      expect(deactivate.json().isActive).toBe(false);

      const blockedB = await app.inject({
        method: 'GET',
        url: '/api/v1/me',
        headers: { 'x-dev-user-email': USER_B_EMAIL }
      });
      expect(blockedB.statusCode).toBe(403);

      const reactivate = await app.inject({
        method: 'PATCH',
        url: `/api/v1/users/${userBId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { isActive: true }
      });
      expect(reactivate.statusCode).toBe(200);
      expect(reactivate.json().isActive).toBe(true);
    });
  });

  describe('Strict Per-User Isolation', () => {
    it('prevents User B from accessing or mutating User A counters and logs', async () => {
      const created = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': USER_A_EMAIL },
        payload: { name: 'Alice Private Counter', lastIncrementAmount: 5 }
      });
      expect(created.statusCode).toBe(201);
      const counterId = created.json().id;

      const inc = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': USER_A_EMAIL },
        payload: { amount: 5 }
      });
      expect(inc.statusCode).toBe(200);
      const logId = inc.json().log.id;

      // User B list does not include User A's counter
      const bList = await app.inject({
        method: 'GET',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': USER_B_EMAIL }
      });
      expect(bList.statusCode).toBe(200);
      expect(bList.json().counters).toHaveLength(0);

      // Every single counter/log route returns 404 for User B
      const checks = [
        app.inject({ method: 'GET', url: `/api/v1/counters/${counterId}`, headers: { 'x-dev-user-email': USER_B_EMAIL } }),
        app.inject({ method: 'PATCH', url: `/api/v1/counters/${counterId}`, headers: { 'x-dev-user-email': USER_B_EMAIL }, payload: { name: 'Hacked' } }),
        app.inject({ method: 'DELETE', url: `/api/v1/counters/${counterId}`, headers: { 'x-dev-user-email': USER_B_EMAIL } }),
        app.inject({ method: 'POST', url: `/api/v1/counters/${counterId}/increment`, headers: { 'x-dev-user-email': USER_B_EMAIL }, payload: { amount: 100 } }),
        app.inject({ method: 'POST', url: `/api/v1/counters/${counterId}/undo`, headers: { 'x-dev-user-email': USER_B_EMAIL } }),
        app.inject({ method: 'GET', url: `/api/v1/counters/${counterId}/logs`, headers: { 'x-dev-user-email': USER_B_EMAIL } }),
        app.inject({ method: 'PATCH', url: `/api/v1/counters/${counterId}/logs/${logId}`, headers: { 'x-dev-user-email': USER_B_EMAIL }, payload: { amountChanged: 999 } }),
        app.inject({ method: 'DELETE', url: `/api/v1/counters/${counterId}/logs/${logId}`, headers: { 'x-dev-user-email': USER_B_EMAIL } })
      ];

      const results = await Promise.all(checks);
      for (const r of results) {
        expect(r.statusCode).toBe(404);
      }

      // User A's counter is untouched
      const aGet = await app.inject({
        method: 'GET',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': USER_A_EMAIL }
      });
      expect(aGet.statusCode).toBe(200);
      expect(aGet.json().currentCount).toBe(5);
      expect(aGet.json().name).toBe('Alice Private Counter');

      // Cleanup
      const del = await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': USER_A_EMAIL }
      });
      expect(del.statusCode).toBe(204);
    });
  });

  describe('Counter CRUD, addedToday, Increment Idempotency, Undo & Ripple Recalculation', () => {
    it('handles full lifecycle, addedToday via dayStartMs, idempotency replay, undo, and log edit/delete ripple', async () => {
      // Create counter
      const cRes = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Pull-ups', lastIncrementAmount: 10, isExpanded: true }
      });
      expect(cRes.statusCode).toBe(201);
      const counterId = cRes.json().id;
      expect(cRes.json().currentCount).toBe(0);
      expect(cRes.json().incrementStep).toBe(1);

      // Update counter metadata including incrementStep
      const patchRes = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: {
          name: 'Daily Pull-ups',
          isExpanded: false,
          lastIncrementAmount: 15,
          incrementStep: 5
        }
      });
      expect(patchRes.statusCode).toBe(200);
      expect(patchRes.json().name).toBe('Daily Pull-ups');
      expect(patchRes.json().isExpanded).toBe(false);
      expect(patchRes.json().lastIncrementAmount).toBe(15);
      expect(patchRes.json().incrementStep).toBe(5);

      const dayStartMs = Date.UTC(2026, 4, 10, 0, 0, 0);
      const yesterdayMs = dayStartMs - 3_600_000;
      const today1Ms = dayStartMs + 3_600_000;
      const today2Ms = dayStartMs + 7_200_000;

      // Increment yesterday (+10)
      const inc1 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 10, timestampMs: yesterdayMs }
      });
      expect(inc1.statusCode).toBe(200);
      expect(inc1.json().counter.currentCount).toBe(10);
      expect(inc1.json().counter.incrementStep).toBe(5);
      expect(inc1.json().log.resultingCount).toBe(10);
      expect(inc1.json().log.timestampMs).toBe(yesterdayMs);

      // Increment today (+20) with Idempotency-Key header
      const idemKey = `evt-${crypto.randomUUID()}`;
      const inc2 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: {
          'x-dev-user-email': ADMIN_EMAIL,
          'idempotency-key': idemKey
        },
        payload: { amount: 20, timestampMs: today1Ms }
      });
      expect(inc2.statusCode).toBe(200);
      expect(inc2.json().idempotentReplay).toBe(false);
      expect(inc2.json().counter.currentCount).toBe(30);
      const log2Id = inc2.json().log.id;

      // Replay with same Idempotency-Key -> no double-counting!
      const inc2Replay = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: {
          'x-dev-user-email': ADMIN_EMAIL,
          'idempotency-key': idemKey
        },
        payload: { amount: 20, timestampMs: today1Ms }
      });
      expect(inc2Replay.statusCode).toBe(200);
      expect(inc2Replay.json().idempotentReplay).toBe(true);
      expect(inc2Replay.json().log.id).toBe(log2Id);
      expect(inc2Replay.json().counter.currentCount).toBe(30);

      // Increment today (+15) with clientEventId in body + replay check
      const clientEvtId = `body-evt-${crypto.randomUUID()}`;
      const inc3 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 15, timestampMs: today2Ms, clientEventId: clientEvtId }
      });
      expect(inc3.statusCode).toBe(200);
      expect(inc3.json().counter.currentCount).toBe(45);

      const inc3Replay = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 15, timestampMs: today2Ms, clientEventId: clientEvtId }
      });
      expect(inc3Replay.statusCode).toBe(200);
      expect(inc3Replay.json().idempotentReplay).toBe(true);
      expect(inc3Replay.json().counter.currentCount).toBe(45);

      // GET /api/v1/counters?dayStartMs=... checks addedToday (20 + 15 = 35) and latestLog
      const listRes = await app.inject({
        method: 'GET',
        url: `/api/v1/counters?dayStartMs=${dayStartMs}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(listRes.statusCode).toBe(200);
      const summary = listRes.json().counters.find((c: { id: string }) => c.id === counterId);
      expect(summary.currentCount).toBe(45);
      expect(summary.incrementStep).toBe(5);
      expect(summary.addedToday).toBe(35);
      expect(summary.latestLog.id).toBe(inc3.json().log.id);
      expect(summary.latestLog.resultingCount).toBe(45);

      // Edit middle log (log2: 20 -> 50) -> ripples to log3 (45 -> 75) and currentCount (75)
      const editRes = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}/logs/${log2Id}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amountChanged: 50 }
      });
      expect(editRes.statusCode).toBe(200);
      expect(editRes.json().counter.currentCount).toBe(75);
      expect(editRes.json().log.resultingCount).toBe(60);

      // Verify all logs ordered DESC
      const logsAfterEdit = await app.inject({
        method: 'GET',
        url: `/api/v1/counters/${counterId}/logs`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(logsAfterEdit.statusCode).toBe(200);
      expect(logsAfterEdit.json().logs.map((l: { resultingCount: number }) => l.resultingCount)).toEqual([
        75, 60, 10
      ]);

      // Delete first log (inc1: +10) -> ripples to log2 (50) and log3 (65)
      const delLogRes = await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}/logs/${inc1.json().log.id}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(delLogRes.statusCode).toBe(200);
      expect(delLogRes.json().counter.currentCount).toBe(65);

      // Undo latest log (inc3: +15) -> currentCount becomes 50
      const undoRes = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/undo`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(undoRes.statusCode).toBe(200);
      expect(undoRes.json().undoneLog.id).toBe(inc3.json().log.id);
      expect(undoRes.json().counter.currentCount).toBe(50);
      expect(undoRes.json().counter.incrementStep).toBe(5);

      // Cleanup
      await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
    });

    it('validates incrementStep > 0 and preserves incrementStep across normal and backdated increments', async () => {
      // Reject non-positive incrementStep on create
      const zeroCreate = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Bad Step Zero', incrementStep: 0 }
      });
      expect(zeroCreate.statusCode).toBe(400);

      const negCreate = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Bad Step Negative', incrementStep: -3 }
      });
      expect(negCreate.statusCode).toBe(400);

      // Create with explicit incrementStep = 5 and lastIncrementAmount = 25
      const created = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Step Persistence', lastIncrementAmount: 25, incrementStep: 5 }
      });
      expect(created.statusCode).toBe(201);
      expect(created.json().lastIncrementAmount).toBe(25);
      expect(created.json().incrementStep).toBe(5);
      const counterId = created.json().id as string;

      // Reject non-positive incrementStep on update
      const zeroPatch = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { incrementStep: 0 }
      });
      expect(zeroPatch.statusCode).toBe(400);

      const negPatch = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { incrementStep: -2 }
      });
      expect(negPatch.statusCode).toBe(400);

      // Normal increment updates lastIncrementAmount but NEVER overwrites incrementStep
      const incNormal = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 30, timestampMs: 1_760_000_010_000 }
      });
      expect(incNormal.statusCode).toBe(200);
      expect(incNormal.json().counter.lastIncrementAmount).toBe(30);
      expect(incNormal.json().counter.incrementStep).toBe(5);

      // Backdated increment also preserves incrementStep
      const incBackdated = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 12, timestampMs: 1_760_000_005_000 }
      });
      expect(incBackdated.statusCode).toBe(200);
      expect(incBackdated.json().counter.lastIncrementAmount).toBe(12);
      expect(incBackdated.json().counter.incrementStep).toBe(5);

      // GET single counter returns preserved incrementStep
      const single = await app.inject({
        method: 'GET',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(single.statusCode).toBe(200);
      expect(single.json().incrementStep).toBe(5);

      // Cleanup
      await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
    });

    it('breaks ties deterministically via seq on identical-millisecond timestamps', async () => {
      const cRes = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Same-Ms Tie Test' }
      });
      const counterId = cRes.json().id;
      const sameTs = 1760000000123;

      const r1 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 10, timestampMs: sameTs }
      });
      const r2 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 25, timestampMs: sameTs }
      });
      const r3 = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 5, timestampMs: sameTs }
      });

      expect(r1.json().log.seq).toBeLessThan(r2.json().log.seq);
      expect(r2.json().log.seq).toBeLessThan(r3.json().log.seq);

      const logsRes = await app.inject({
        method: 'GET',
        url: `/api/v1/counters/${counterId}/logs`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      // Ordered DESC by (occurred_at, seq) -> r3, r2, r1
      expect(logsRes.json().logs.map((l: { amountChanged: number }) => l.amountChanged)).toEqual([
        5, 25, 10
      ]);
      expect(logsRes.json().logs.map((l: { resultingCount: number }) => l.resultingCount)).toEqual([
        40, 35, 10
      ]);

      // Undo removes r3 (+5), leaving 35
      const undo = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/undo`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(undo.json().undoneLog.id).toBe(r3.json().log.id);
      expect(undo.json().counter.currentCount).toBe(35);

      await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
    });

    it('supports creating, partially updating, explicitly clearing, and validating counter goals', async () => {
      // Reject <= 0 goals on create with HTTP 400 VALIDATION_ERROR
      for (const badPayload of [
        { name: 'Bad Daily 0', dailyGoal: 0 },
        { name: 'Bad Weekly Neg', weeklyGoal: -5 },
        { name: 'Bad Monthly 0', monthlyGoal: 0 },
        { name: 'Bad Yearly Neg', yearlyGoal: -100 }
      ]) {
        const res = await app.inject({
          method: 'POST',
          url: '/api/v1/counters',
          headers: { 'x-dev-user-email': ADMIN_EMAIL },
          payload: badPayload
        });
        expect(res.statusCode).toBe(400);
        expect(res.json().error.code).toBe('VALIDATION_ERROR');
      }

      // Create counter with goals
      const created = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: {
          name: 'Reading Pages',
          lastIncrementAmount: 10,
          dailyGoal: 30,
          weeklyGoal: 200,
          monthlyGoal: 800,
          yearlyGoal: 9000
        }
      });
      expect(created.statusCode).toBe(201);
      const counterId = created.json().id as string;
      expect(created.json().dailyGoal).toBe(30);
      expect(created.json().weeklyGoal).toBe(200);
      expect(created.json().monthlyGoal).toBe(800);
      expect(created.json().yearlyGoal).toBe(9000);

      // Updating an unrelated field (isExpanded) preserves all 4 goals
      const toggleExpand = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { isExpanded: false }
      });
      expect(toggleExpand.statusCode).toBe(200);
      expect(toggleExpand.json().dailyGoal).toBe(30);
      expect(toggleExpand.json().weeklyGoal).toBe(200);
      expect(toggleExpand.json().monthlyGoal).toBe(800);
      expect(toggleExpand.json().yearlyGoal).toBe(9000);

      // Update one goal without clobbering others, and explicitly clear another with null
      const patchGoals = await app.inject({
        method: 'PATCH',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: {
          dailyGoal: 40,
          weeklyGoal: null
        }
      });
      expect(patchGoals.statusCode).toBe(200);
      expect(patchGoals.json().dailyGoal).toBe(40);
      expect(patchGoals.json().weeklyGoal).toBeNull();
      expect(patchGoals.json().monthlyGoal).toBe(800);
      expect(patchGoals.json().yearlyGoal).toBe(9000);

      // Reject <= 0 goals on PATCH with HTTP 400 VALIDATION_ERROR
      for (const badPatch of [{ dailyGoal: 0 }, { monthlyGoal: -1 }, { yearlyGoal: 0 }]) {
        const res = await app.inject({
          method: 'PATCH',
          url: `/api/v1/counters/${counterId}`,
          headers: { 'x-dev-user-email': ADMIN_EMAIL },
          payload: badPatch
        });
        expect(res.statusCode).toBe(400);
        expect(res.json().error.code).toBe('VALIDATION_ERROR');
      }

      // Goals persist across increment and undo
      const inc = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/increment`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { amount: 15 }
      });
      expect(inc.statusCode).toBe(200);
      expect(inc.json().counter.dailyGoal).toBe(40);
      expect(inc.json().counter.weeklyGoal).toBeNull();
      expect(inc.json().counter.monthlyGoal).toBe(800);
      expect(inc.json().counter.yearlyGoal).toBe(9000);

      const undo = await app.inject({
        method: 'POST',
        url: `/api/v1/counters/${counterId}/undo`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(undo.statusCode).toBe(200);
      expect(undo.json().counter.dailyGoal).toBe(40);
      expect(undo.json().counter.weeklyGoal).toBeNull();
      expect(undo.json().counter.monthlyGoal).toBe(800);
      expect(undo.json().counter.yearlyGoal).toBe(9000);

      await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
    });

    it('computes addedToday, addedThisWeek, addedThisMonth, and addedThisYear accurately including early-January weekStartMs < yearStartMs', async () => {
      const created = await app.inject({
        method: 'POST',
        url: '/api/v1/counters',
        headers: { 'x-dev-user-email': ADMIN_EMAIL },
        payload: { name: 'Early Jan Goals', dailyGoal: 20, weeklyGoal: 100, monthlyGoal: 200, yearlyGoal: 1000 }
      });
      expect(created.statusCode).toBe(201);
      const counterId = created.json().id as string;

      // Simulate Jan 3, 2026 in UTC-5 (America/New_York = UTC - 5h -> local midnight = 05:00Z)
      const dayStartMs = Date.UTC(2026, 0, 3, 5, 0, 0); // Jan 3 00:00 EST
      const weekStartMs = Date.UTC(2025, 11, 28, 5, 0, 0); // Dec 28, 2025 00:00 EST (7-day rolling window, BEFORE yearStartMs!)
      const monthStartMs = Date.UTC(2026, 0, 1, 5, 0, 0); // Jan 1, 2026 00:00 EST
      const yearStartMs = Date.UTC(2026, 0, 1, 5, 0, 0); // Jan 1, 2026 00:00 EST

      expect(weekStartMs).toBeLessThan(yearStartMs);

      const events = [
        // Dec 27, 2025 23:00 EST -> outside all 4 periods
        { amount: 50, timestampMs: Date.UTC(2025, 11, 28, 4, 0, 0) },
        // Dec 29, 2025 12:00 EST -> inside week only (NOT month, NOT year, NOT today)
        { amount: 11, timestampMs: Date.UTC(2025, 11, 29, 17, 0, 0) },
        // Jan 1, 2026 00:30 EST -> inside week, month, year (NOT today)
        { amount: 22, timestampMs: Date.UTC(2026, 0, 1, 5, 30, 0) },
        // Jan 3, 2026 00:00 EST -> exactly at dayStartMs (inside all 4 periods)
        { amount: 7, timestampMs: dayStartMs },
        // Jan 3, 2026 10:00 EST -> inside all 4 periods
        { amount: 13, timestampMs: Date.UTC(2026, 0, 3, 15, 0, 0) }
      ];

      for (const ev of events) {
        const res = await app.inject({
          method: 'POST',
          url: `/api/v1/counters/${counterId}/increment`,
          headers: { 'x-dev-user-email': ADMIN_EMAIL },
          payload: ev
        });
        expect(res.statusCode).toBe(200);
      }

      const qs = `dayStartMs=${dayStartMs}&weekStartMs=${weekStartMs}&monthStartMs=${monthStartMs}&yearStartMs=${yearStartMs}`;

      // Verify list endpoint
      const listRes = await app.inject({
        method: 'GET',
        url: `/api/v1/counters?${qs}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(listRes.statusCode).toBe(200);
      const fromList = listRes.json().counters.find((c: { id: string }) => c.id === counterId);
      expect(fromList.currentCount).toBe(103);
      expect(fromList.addedToday).toBe(20); // 7 + 13
      expect(fromList.addedThisWeek).toBe(53); // 11 + 22 + 7 + 13
      expect(fromList.addedThisMonth).toBe(42); // 22 + 7 + 13
      expect(fromList.addedThisYear).toBe(42); // 22 + 7 + 13

      // Verify single-counter endpoint matches identically
      const singleRes = await app.inject({
        method: 'GET',
        url: `/api/v1/counters/${counterId}?${qs}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
      expect(singleRes.statusCode).toBe(200);
      expect(singleRes.json().addedToday).toBe(20);
      expect(singleRes.json().addedThisWeek).toBe(53);
      expect(singleRes.json().addedThisMonth).toBe(42);
      expect(singleRes.json().addedThisYear).toBe(42);

      await app.inject({
        method: 'DELETE',
        url: `/api/v1/counters/${counterId}`,
        headers: { 'x-dev-user-email': ADMIN_EMAIL }
      });
    });
  });
});
