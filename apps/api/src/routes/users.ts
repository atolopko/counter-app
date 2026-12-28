import type { FastifyInstance, preHandlerHookHandler } from 'fastify';
import {
  InviteUserRequestSchema,
  UpdateUserRequestSchema,
  UuidSchema,
  type UserDto
} from '@counter-app/shared';
import type { AppConfig } from '../config.js';
import type { DbClient } from '../db/client.js';
import { requireAdmin } from '../plugins/auth.js';
import { AppError } from '../plugins/errorHandler.js';
import { toIso } from '../services/counterService.js';

interface UserRow extends Record<string, unknown> {
  id: string;
  email: string;
  display_name: string;
  avatar_url: string | null;
  firebase_uid: string | null;
  is_admin: boolean;
  is_active: boolean;
  last_seen_at: string | Date | null;
  created_at: string | Date;
  updated_at: string | Date;
}

function mapUserRow(row: UserRow): UserDto & { avatarUrl: string | null; lastSeenAt: string | null } {
  return {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    avatarUrl: row.avatar_url,
    firebaseUid: row.firebase_uid,
    isAdmin: Boolean(row.is_admin),
    isActive: Boolean(row.is_active),
    lastSeenAt: row.last_seen_at ? toIso(row.last_seen_at) : null,
    createdAt: toIso(row.created_at),
    updatedAt: toIso(row.updated_at)
  };
}

export function registerUserRoutes(
  app: FastifyInstance,
  deps: { config: AppConfig; db: DbClient; authenticate: preHandlerHookHandler }
): void {
  const { config, db, authenticate } = deps;

  // Current authenticated user profile
  app.get('/api/v1/me', { preHandler: authenticate }, async (request) => {
    const user = request.user!;
    return {
      user: {
        id: user.id,
        email: user.email,
        displayName: user.displayName,
        avatarUrl: user.avatarUrl,
        firebaseUid: user.firebaseUid,
        isAdmin: user.isAdmin,
        isActive: user.isActive,
        createdAt: user.createdAt,
        updatedAt: user.updatedAt
      },
      authMode: config.AUTH_MODE
    };
  });

  // Admin: list allowlisted users
  app.get('/api/v1/users', { preHandler: [authenticate, requireAdmin] }, async () => {
    const res = await db.query<UserRow>(
      `SELECT id, email, display_name, avatar_url, firebase_uid, is_admin, is_active, last_seen_at, created_at, updated_at
       FROM users
       ORDER BY created_at ASC`
    );
    return { users: res.rows.map(mapUserRow) };
  });

  // Admin: invite / add allowlisted user
  app.post('/api/v1/users', { preHandler: [authenticate, requireAdmin] }, async (request, reply) => {
    const body = InviteUserRequestSchema.parse(request.body);
    const displayName = body.displayName?.trim() || body.email.split('@')[0];

    const res = await db.query<UserRow>(
      `INSERT INTO users (email, display_name, is_admin, is_active)
       VALUES ($1, $2, $3, TRUE)
       RETURNING id, email, display_name, avatar_url, firebase_uid, is_admin, is_active, last_seen_at, created_at, updated_at`,
      [body.email, displayName, body.isAdmin]
    );
    return reply.status(201).send(mapUserRow(res.rows[0]));
  });

  // Admin: update allowlisted user (displayName, isAdmin, isActive)
  app.patch('/api/v1/users/:userId', { preHandler: [authenticate, requireAdmin] }, async (request) => {
    const userId = UuidSchema.parse((request.params as { userId: string }).userId);
    const body = UpdateUserRequestSchema.parse(request.body);

    const res = await db.query<UserRow>(
      `UPDATE users
       SET display_name = COALESCE($2, display_name),
           is_admin = COALESCE($3, is_admin),
           is_active = COALESCE($4, is_active),
           updated_at = NOW()
       WHERE id = $1
       RETURNING id, email, display_name, avatar_url, firebase_uid, is_admin, is_active, last_seen_at, created_at, updated_at`,
      [userId, body.displayName ?? null, body.isAdmin ?? null, body.isActive ?? null]
    );

    if (!res.rows[0]) {
      throw new AppError(404, 'USER_NOT_FOUND', 'User not found');
    }
    return mapUserRow(res.rows[0]);
  });
}
