import type { FastifyInstance, preHandlerHookHandler } from 'fastify';
import {
  CreateCounterRequestSchema,
  IncrementCounterRequestSchema,
  UpdateCounterRequestSchema,
  UpdateEventLogRequestSchema,
  UuidSchema
} from '@counter-app/shared';
import { z } from 'zod';
import type { DbClient } from '../db/client.js';
import type { MetricsService } from '../observability/metrics.js';
import {
  createCounter,
  deleteCounter,
  deleteCounterLog,
  getCounterSummary,
  incrementCounter,
  listCounterLogs,
  listCounters,
  resolvePeriodBoundaries,
  undoLastIncrement,
  updateCounter,
  updateCounterLog
} from '../services/counterService.js';

const DayStartQuerySchema = z.object({
  dayStartMs: z.coerce.number().int().nonnegative().optional(),
  weekStartMs: z.coerce.number().int().nonnegative().optional(),
  monthStartMs: z.coerce.number().int().nonnegative().optional(),
  yearStartMs: z.coerce.number().int().nonnegative().optional()
});

export function registerCounterRoutes(
  app: FastifyInstance,
  deps: { db: DbClient; metrics: MetricsService; authenticate: preHandlerHookHandler }
): void {
  const { db, metrics, authenticate } = deps;

  app.get('/api/v1/counters', { preHandler: authenticate }, async (request) => {
    const query = DayStartQuerySchema.parse(request.query);
    const periods = resolvePeriodBoundaries(query);
    const counters = await listCounters(db, request.user!.id, periods);
    return { counters };
  });

  app.post('/api/v1/counters', { preHandler: authenticate }, async (request, reply) => {
    const body = CreateCounterRequestSchema.parse(request.body);
    const counter = await createCounter(db, request.user!.id, body);
    return reply.status(201).send(counter);
  });

  app.get('/api/v1/counters/:id', { preHandler: authenticate }, async (request) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    const query = DayStartQuerySchema.parse(request.query);
    const periods = resolvePeriodBoundaries(query);
    return getCounterSummary(db, request.user!.id, id, periods);
  });

  app.patch('/api/v1/counters/:id', { preHandler: authenticate }, async (request) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    const body = UpdateCounterRequestSchema.parse(request.body);
    return updateCounter(db, request.user!.id, id, body);
  });

  app.delete('/api/v1/counters/:id', { preHandler: authenticate }, async (request, reply) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    await deleteCounter(db, request.user!.id, id);
    return reply.status(204).send();
  });

  app.post('/api/v1/counters/:id/increment', { preHandler: authenticate }, async (request) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    const body = IncrementCounterRequestSchema.parse(request.body);
    const idempotencyHeader =
      typeof request.headers['idempotency-key'] === 'string'
        ? request.headers['idempotency-key']
        : undefined;

    const result = await incrementCounter(db, request.user!.id, id, body, idempotencyHeader);
    if (!result.idempotentReplay) {
      metrics.recordCounterEvent('increment');
    }
    return result;
  });

  app.post('/api/v1/counters/:id/undo', { preHandler: authenticate }, async (request) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    const result = await undoLastIncrement(db, request.user!.id, id);
    if (result.undoneLog) {
      metrics.recordCounterEvent('undo');
    }
    return result;
  });

  app.get('/api/v1/counters/:id/logs', { preHandler: authenticate }, async (request) => {
    const id = UuidSchema.parse((request.params as { id: string }).id);
    const logs = await listCounterLogs(db, request.user!.id, id);
    return { logs };
  });

  app.patch('/api/v1/counters/:id/logs/:logId', { preHandler: authenticate }, async (request) => {
    const params = request.params as { id: string; logId: string };
    const id = UuidSchema.parse(params.id);
    const logId = UuidSchema.parse(params.logId);
    const body = UpdateEventLogRequestSchema.parse(request.body);
    const result = await updateCounterLog(db, request.user!.id, id, logId, body);
    metrics.recordCounterEvent('log_edit');
    return result;
  });

  app.delete('/api/v1/counters/:id/logs/:logId', { preHandler: authenticate }, async (request) => {
    const params = request.params as { id: string; logId: string };
    const id = UuidSchema.parse(params.id);
    const logId = UuidSchema.parse(params.logId);
    const result = await deleteCounterLog(db, request.user!.id, id, logId);
    metrics.recordCounterEvent('log_delete');
    return result;
  });
}
