import type { FastifyInstance, preHandlerHookHandler } from 'fastify';
import {
  BulkMigrationRequestSchema,
  LosslessExportPayloadSchema
} from '@counter-app/shared';
import type { DbClient } from '../db/client.js';
import type { MetricsService } from '../observability/metrics.js';
import {
  exportJson,
  importBulkMigration,
  importJson
} from '../services/migrationAndIoService.js';

export function registerMigrationAndIoRoutes(
  app: FastifyInstance,
  deps: { db: DbClient; metrics: MetricsService; authenticate: preHandlerHookHandler }
): void {
  const { db, metrics, authenticate } = deps;

  app.post('/api/v1/migrations/import', { preHandler: authenticate }, async (request, reply) => {
    const body = BulkMigrationRequestSchema.parse(request.body);
    const idempotencyHeader =
      typeof request.headers['idempotency-key'] === 'string'
        ? request.headers['idempotency-key']
        : undefined;

    const result = await importBulkMigration(db, request.user!.id, body, idempotencyHeader);
    if (!result.body.idempotentReplay) {
      metrics.recordCounterEvent('migration_import');
    }
    return reply.status(result.statusCode).send(result.body);
  });

  app.get('/api/v1/export/json', { preHandler: authenticate }, async (request) => {
    return exportJson(db, request.user!.id);
  });

  app.post('/api/v1/import/json', { preHandler: authenticate }, async (request, reply) => {
    const payload = LosslessExportPayloadSchema.parse(request.body);
    const result = await importJson(db, request.user!.id, payload);
    metrics.recordCounterEvent('json_import');
    return reply.status(201).send(result);
  });
}
