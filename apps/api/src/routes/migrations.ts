import type { FastifyInstance, preHandlerHookHandler } from 'fastify';
import {
  BulkMigrationRequestSchema,
  LosslessExportPayloadSchema,
  TextImportRequestSchema
} from '@counter-app/shared';
import { z } from 'zod';
import type { DbClient } from '../db/client.js';
import type { MetricsService } from '../observability/metrics.js';
import {
  exportJson,
  exportText,
  importBulkMigration,
  importJson,
  importText
} from '../services/migrationAndIoService.js';

const TextExportQuerySchema = z.object({
  timezoneOffsetMinutes: z.coerce.number().int().min(-840).max(840).optional()
});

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

  app.get('/api/v1/export/text', { preHandler: authenticate }, async (request) => {
    const query = TextExportQuerySchema.parse(request.query);
    return exportText(db, request.user!.id, query.timezoneOffsetMinutes ?? 0);
  });

  app.post('/api/v1/import/text', { preHandler: authenticate }, async (request) => {
    const body = TextImportRequestSchema.parse(request.body);
    const result = await importText(db, request.user!.id, body);
    metrics.recordCounterEvent('text_import');
    return result;
  });
}
