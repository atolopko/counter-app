import type { FastifyError, FastifyInstance } from 'fastify';
import { ZodError } from 'zod';

export class AppError extends Error {
  constructor(
    public readonly statusCode: number,
    public readonly code: string,
    message: string,
    public readonly details?: unknown
  ) {
    super(message);
    this.name = 'AppError';
  }
}

interface PgLikeError {
  code?: string;
  detail?: string;
  constraint?: string;
}

interface ZodLikeError {
  name?: string;
  issues?: Array<{ path: Array<string | number>; message: string }>;
}

function isZodError(err: unknown): err is ZodError {
  if (err instanceof ZodError) return true;
  const candidate = err as ZodLikeError | null | undefined;
  return candidate?.name === 'ZodError' && Array.isArray(candidate.issues);
}

export function registerErrorHandler(app: FastifyInstance): void {
  app.setErrorHandler((err: FastifyError | Error, request, reply) => {
    if (err instanceof AppError) {
      return reply.status(err.statusCode).send({
        error: {
          code: err.code,
          message: err.message,
          details: err.details,
          requestId: request.id
        }
      });
    }

    if (isZodError(err)) {
      return reply.status(400).send({
        error: {
          code: 'VALIDATION_ERROR',
          message: 'Request validation failed',
          details: err.issues.map((i) => ({
            path: i.path.join('.'),
            message: i.message
          })),
          requestId: request.id
        }
      });
    }

    const pgErr = err as PgLikeError;
    if (pgErr.code === '23505') {
      return reply.status(409).send({
        error: {
          code: 'CONFLICT',
          message: 'A record with this unique value already exists',
          details: { constraint: pgErr.constraint, detail: pgErr.detail },
          requestId: request.id
        }
      });
    }
    if (pgErr.code === '23503') {
      return reply.status(400).send({
        error: {
          code: 'INVALID_REFERENCE',
          message: 'Referenced resource does not exist or cannot be deleted while in use',
          details: { constraint: pgErr.constraint },
          requestId: request.id
        }
      });
    }
    if (pgErr.code === '22P02') {
      return reply.status(400).send({
        error: {
          code: 'INVALID_INPUT',
          message: 'Malformed identifier or input value',
          requestId: request.id
        }
      });
    }
    if (pgErr.code === '23514') {
      return reply.status(400).send({
        error: {
          code: 'CONSTRAINT_VIOLATION',
          message: 'Operation violates a data constraint (e.g., lastIncrementAmount and incrementStep must be positive)',
          details: { constraint: pgErr.constraint },
          requestId: request.id
        }
      });
    }

    if ('statusCode' in err && typeof err.statusCode === 'number' && err.statusCode < 500) {
      return reply.status(err.statusCode).send({
        error: {
          code: err.code ?? 'BAD_REQUEST',
          message: err.message,
          requestId: request.id
        }
      });
    }

    request.log.error({ err, requestId: request.id }, 'Unhandled server error');
    return reply.status(500).send({
      error: {
        code: 'INTERNAL_ERROR',
        message: 'An unexpected internal error occurred',
        requestId: request.id
      }
    });
  });
}
