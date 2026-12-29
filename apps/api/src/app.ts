import crypto from 'node:crypto';
import cors from '@fastify/cors';
import swagger from '@fastify/swagger';
import scalarApiReference from '@scalar/fastify-api-reference';
import Fastify, { type FastifyInstance } from 'fastify';
import type { AppConfig } from './config.js';
import type { DbClient } from './db/client.js';
import { createLoggerOptions } from './observability/logger.js';
import { MetricsService } from './observability/metrics.js';
import { createAuthPreHandler, type TokenVerifier } from './plugins/auth.js';
import { registerErrorHandler } from './plugins/errorHandler.js';
import { registerCounterRoutes } from './routes/counters.js';
import { registerHealthRoutes } from './routes/health.js';
import { registerMigrationAndIoRoutes } from './routes/migrations.js';
import { registerUserRoutes } from './routes/users.js';

export interface BuildAppOptions {
  config: AppConfig;
  db: DbClient;
  tokenVerifier?: TokenVerifier;
}

export async function buildApp(options: BuildAppOptions): Promise<{
  app: FastifyInstance;
  metrics: MetricsService;
}> {
  const { config, db, tokenVerifier } = options;
  const metrics = new MetricsService(config.APP_ENV);

  const app = Fastify({
    logger: createLoggerOptions(config),
    disableRequestLogging: true, // Emit one Cloud Logging–compatible structured line per request in onResponse
    genReqId: (req) => {
      const existing = req.headers['x-request-id'];
      return typeof existing === 'string' && existing.trim() ? existing.trim() : crypto.randomUUID();
    }
  });

  // CORS for Web SPA / local Vite
  const origins = config.CORS_ORIGINS.split(',')
    .map((o) => o.trim())
    .filter(Boolean);
  await app.register(cors, {
    origin: origins.length > 0 ? origins : true,
    credentials: true
  });

  // Interactive OpenAPI / Scalar API Reference at /docs
  await app.register(swagger, {
    openapi: {
      info: {
        title: 'Count It! API',
        description:
          'Cloud-synced multi-user counter tracking, event log history, and lossless JSON backup/restore API',
        version: '0.1.0'
      },
      components: {
        securitySchemes: {
          bearerAuth: {
            type: 'http',
            scheme: 'bearer',
            bearerFormat: 'JWT'
          },
          devEmail: {
            type: 'apiKey',
            in: 'header',
            name: 'X-Dev-User-Email'
          }
        }
      }
    }
  });

  await app.register(scalarApiReference, {
    routePrefix: '/docs'
  });

  // Request timing + structured Cloud Logging + Prometheus/JSON metrics hooks
  app.addHook('onRequest', async (request) => {
    request.startTimeHr = process.hrtime.bigint();
  });

  app.addHook('onResponse', async (request, reply) => {
    const startHr = request.startTimeHr ?? process.hrtime.bigint();
    const durationMs = Number(process.hrtime.bigint() - startHr) / 1_000_000;
    const normalizedRoute = request.routeOptions?.url ?? 'UNMATCHED';
    const statusCode = reply.statusCode;

    if (normalizedRoute !== '/metrics') {
      metrics.recordHttpRequest({
        method: request.method,
        route: normalizedRoute,
        statusCode,
        durationMs
      });
    }

    const logPayload = {
      logType: 'http_request',
      requestId: request.id,
      method: request.method,
      route: normalizedRoute,
      url: request.url,
      statusCode,
      durationMs: Number(durationMs.toFixed(2)),
      userId: request.user?.id ?? null,
      userEmail: request.user?.email ?? null,
      httpRequest: {
        requestMethod: request.method,
        requestUrl: request.url,
        status: statusCode,
        latency: `${(durationMs / 1000).toFixed(4)}s`,
        userAgent: request.headers['user-agent'] ?? ''
      }
    };

    if (statusCode >= 500) {
      request.log.error(logPayload, `${request.method} ${normalizedRoute} ${statusCode}`);
    } else if (statusCode >= 400) {
      request.log.warn(logPayload, `${request.method} ${normalizedRoute} ${statusCode}`);
    } else {
      request.log.info(logPayload, `${request.method} ${normalizedRoute} ${statusCode}`);
    }
  });

  registerErrorHandler(app);

  const authenticate = createAuthPreHandler({ config, db, tokenVerifier });

  // Register all route modules
  registerHealthRoutes(app, { config, db, metrics, authenticate });
  registerUserRoutes(app, { config, db, authenticate });
  registerCounterRoutes(app, { db, metrics, authenticate });
  registerMigrationAndIoRoutes(app, { db, metrics, authenticate });

  return { app, metrics };
}
