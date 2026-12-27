/**
 * End-to-End Live Smoke Test Runner — works against localhost, Cloud Run dev, or Cloud Run prod!
 *
 * Usage:
 *   Local (AUTH_MODE=dev):
 *     npm run test:e2e -- --base-url=http://localhost:8080 --dev-email=admin@counterapp.local
 *
 *   Cloud dev/prod (AUTH_MODE=firebase):
 *     E2E_AUTH_TOKEN="<firebase_id_token>" npm run test:e2e -- --base-url=https://counter-api-dev-xxxx.a.run.app
 */
import assert from 'node:assert/strict';
import crypto from 'node:crypto';

function getArg(name: string, fallback?: string): string | undefined {
  const prefix = `--${name}=`;
  const found = process.argv.find((a) => a.startsWith(prefix));
  return found ? found.slice(prefix.length) : fallback;
}

const baseUrl = (getArg('base-url', process.env.E2E_BASE_URL) ?? 'http://localhost:8080').replace(
  /\/+$/,
  ''
);
const devEmail = getArg('dev-email', process.env.E2E_DEV_EMAIL);
const bearerToken = getArg('token', process.env.E2E_AUTH_TOKEN);

const authHeaders: Record<string, string> = {};
if (bearerToken) {
  authHeaders['Authorization'] = `Bearer ${bearerToken}`;
} else if (devEmail) {
  authHeaders['X-Dev-User-Email'] = devEmail;
} else {
  authHeaders['X-Dev-User-Email'] = 'admin@counterapp.local';
}

async function req<T = any>(
  method: string,
  path: string,
  body?: unknown,
  extraHeaders: Record<string, string> = {}
): Promise<{ status: number; data: T }> {
  const res = await fetch(`${baseUrl}${path}`, {
    method,
    headers: {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...authHeaders,
      ...extraHeaders
    },
    body: body !== undefined ? JSON.stringify(body) : undefined
  });
  const text = await res.text();
  let data: any = text;
  try {
    data = text ? JSON.parse(text) : null;
  } catch {
    // plain text (e.g., Prometheus metrics)
  }
  return { status: res.status, data };
}

async function run() {
  const runId = crypto.randomUUID().slice(0, 8);
  let createdCounterId: string | null = null;

  console.log(`\nRunning Count It! E2E Smoke Suite against ${baseUrl} (run=${runId})...`);

  try {
    // 1. Health & Readiness
    const health = await req('GET', '/health');
    assert.equal(health.status, 200, 'GET /health must return 200');
    assert.equal(health.data.status, 'ok');
    console.log(`  [PASS] GET /health (env=${health.data.env}, db=${health.data.dbDriver})`);

    const ready = await req('GET', '/ready');
    assert.equal(ready.status, 200, 'GET /ready must return 200');
    console.log('  [PASS] GET /ready');

    // 2. Auth enforcement (unauthenticated rejected)
    const unauthRes = await fetch(`${baseUrl}/api/v1/counters`);
    assert.equal(unauthRes.status, 401, 'Unauthenticated GET /api/v1/counters must return 401');
    console.log('  [PASS] Auth enforcement (401 without credentials)');

    // 3. Profile (/api/v1/me)
    const me = await req('GET', '/api/v1/me');
    assert.equal(me.status, 200, `GET /api/v1/me failed: ${JSON.stringify(me.data)}`);
    assert.ok(me.data.user.email, 'Expected authenticated user email');
    console.log(`  [PASS] GET /api/v1/me (user=${me.data.user.email})`);

    // 4. Create Counter
    const created = await req('POST', '/api/v1/counters', {
      name: `E2E Counter ${runId}`,
      lastIncrementAmount: 10
    });
    assert.equal(created.status, 201);
    createdCounterId = created.data.id;
    assert.equal(created.data.currentCount, 0);
    console.log('  [PASS] Counter creation');

    // 5. Increment + Idempotency-Key replay
    const idemKey = `e2e-${crypto.randomUUID()}`;
    const inc1 = await req(
      'POST',
      `/api/v1/counters/${createdCounterId}/increment`,
      { amount: 10 },
      { 'Idempotency-Key': idemKey }
    );
    assert.equal(inc1.status, 200);
    assert.equal(inc1.data.counter.currentCount, 10);
    assert.equal(inc1.data.idempotentReplay, false);

    const inc1Replay = await req(
      'POST',
      `/api/v1/counters/${createdCounterId}/increment`,
      { amount: 10 },
      { 'Idempotency-Key': idemKey }
    );
    assert.equal(inc1Replay.status, 200);
    assert.equal(inc1Replay.data.idempotentReplay, true);
    assert.equal(inc1Replay.data.counter.currentCount, 10);
    console.log('  [PASS] Increment (+10) + Idempotency-Key replay');

    // 6. Second increment + Edit log ripple + Undo
    const inc2 = await req('POST', `/api/v1/counters/${createdCounterId}/increment`, {
      amount: 15
    });
    assert.equal(inc2.status, 200);
    assert.equal(inc2.data.counter.currentCount, 25);

    const edited = await req(
      'PATCH',
      `/api/v1/counters/${createdCounterId}/logs/${inc1.data.log.id}`,
      { amountChanged: 20 }
    );
    assert.equal(edited.status, 200);
    assert.equal(edited.data.counter.currentCount, 35);

    const undone = await req('POST', `/api/v1/counters/${createdCounterId}/undo`);
    assert.equal(undone.status, 200);
    assert.equal(undone.data.counter.currentCount, 20);
    console.log('  [PASS] Log edit ripple recalculation & Undo');

    // 7. Lossless JSON & Legacy Text Export
    const jsonExp = await req('GET', '/api/v1/export/json');
    assert.equal(jsonExp.status, 200);
    assert.equal(jsonExp.data.schemaVersion, 1);

    const textExp = await req('GET', '/api/v1/export/text');
    assert.equal(textExp.status, 200);
    assert.ok(textExp.data.text.includes(`E2E Counter ${runId}`));
    console.log('  [PASS] Lossless JSON & Legacy Text export');

    // 8. Observability metrics
    const metricsRes = await req('GET', '/api/v1/admin/metrics');
    assert.equal(metricsRes.status, 200);
    assert.ok(metricsRes.data.totals.requests >= 8, 'Expected metrics to track E2E requests');
    console.log(
      `  [PASS] Observability Metrics (${metricsRes.data.totals.requests} tracked requests across ${metricsRes.data.endpoints.length} endpoints)`
    );

    console.log('\nAll E2E smoke checks PASSED!\n');
  } finally {
    if (createdCounterId) {
      await req('DELETE', `/api/v1/counters/${createdCounterId}`).catch(() => {});
    }
  }
}

run().catch((err) => {
  console.error('\nE2E smoke suite FAILED:', err);
  process.exit(1);
});
