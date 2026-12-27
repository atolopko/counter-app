import type { FastifyInstance, preHandlerHookHandler } from 'fastify';
import type { AppConfig } from '../config.js';
import type { DbClient } from '../db/client.js';
import type { MetricsService } from '../observability/metrics.js';
import { AppError } from '../plugins/errorHandler.js';

export function registerHealthRoutes(
  app: FastifyInstance,
  deps: { config: AppConfig; db: DbClient; metrics: MetricsService; authenticate: preHandlerHookHandler }
): void {
  const { config, db, metrics, authenticate } = deps;

  // Public liveness probe (Cloud Run)
  app.get('/health', async () => ({
    status: 'ok',
    service: 'counter-app-api',
    env: config.APP_ENV,
    dbDriver: db.driver,
    timestamp: new Date().toISOString()
  }));

  // Readiness probe (checks DB connectivity)
  app.get('/ready', async (_req, reply) => {
    const ok = await db.ping().catch(() => false);
    if (!ok) {
      return reply.status(503).send({ status: 'not_ready', db: 'unreachable' });
    }
    return { status: 'ready', db: db.driver, env: config.APP_ENV };
  });

  // Prometheus text metrics endpoint
  app.get('/metrics', async (request, reply) => {
    const isAllowedPublic = config.METRICS_PUBLIC || config.APP_ENV === 'local';
    if (!isAllowedPublic) {
      const authHeader = request.headers.authorization;
      if (config.METRICS_TOKEN && authHeader === `Bearer ${config.METRICS_TOKEN}`) {
        // Allowed via scrape token
      } else {
        await authenticate.call(app, request, reply, () => {});
        if (!request.user) {
          throw new AppError(401, 'UNAUTHORIZED', 'Authentication required for /metrics');
        }
      }
    }

    const text = await metrics.getPrometheusMetrics();
    reply.header('Content-Type', metrics.registry.contentType);
    return reply.send(text);
  });

  // Human-readable JSON request metrics summary (counts by route+status + p50/p95/p99 latency)
  app.get('/api/v1/admin/metrics', { preHandler: authenticate }, async () => {
    return metrics.getJsonSummary();
  });
}
