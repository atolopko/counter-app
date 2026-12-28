import type { FastifyRequest } from 'fastify';
import { getApps, initializeApp } from 'firebase-admin/app';
import { getAuth } from 'firebase-admin/auth';
import type { AppConfig } from '../config.js';
import type { DbClient } from '../db/client.js';
import { AppError } from './errorHandler.js';

export interface AuthenticatedUser {
  id: string;
  email: string;
  displayName: string;
  avatarUrl: string | null;
  firebaseUid: string | null;
  isAdmin: boolean;
  isActive: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface VerifiedIdentity {
  email: string;
  emailVerified: boolean;
  uid?: string;
  name?: string;
  picture?: string;
}

export type TokenVerifier = (idToken: string) => Promise<VerifiedIdentity>;

function toIso(val: string | Date): string {
  return val instanceof Date ? val.toISOString() : new Date(val).toISOString();
}

function createFirebaseTokenVerifier(projectId?: string): TokenVerifier {
  if (getApps().length === 0) {
    initializeApp(projectId ? { projectId } : undefined);
  }
  const auth = getAuth();

  return async (idToken: string): Promise<VerifiedIdentity> => {
    try {
      const decoded = await auth.verifyIdToken(idToken, true);
      if (!decoded.email) {
        throw new AppError(401, 'INVALID_TOKEN', 'Google token is missing an email claim');
      }
      return {
        email: decoded.email.toLowerCase(),
        emailVerified: Boolean(decoded.email_verified),
        uid: decoded.uid,
        name: decoded.name,
        picture: decoded.picture
      };
    } catch (err) {
      if (err instanceof AppError) throw err;
      throw new AppError(401, 'INVALID_TOKEN', 'Invalid or expired Firebase ID token');
    }
  };
}

export function createAuthPreHandler(params: {
  config: AppConfig;
  db: DbClient;
  tokenVerifier?: TokenVerifier;
}) {
  const { config, db } = params;
  const verifier =
    params.tokenVerifier ??
    (config.AUTH_MODE === 'firebase' ? createFirebaseTokenVerifier(config.FIREBASE_PROJECT_ID) : undefined);

  return async function authenticate(request: FastifyRequest): Promise<void> {
    let identity: VerifiedIdentity | null = null;
    const authHeader = request.headers.authorization;
    const devEmailHeader = request.headers['x-dev-user-email'];

    if (config.AUTH_MODE === 'dev' && config.APP_ENV !== 'prod') {
      if (typeof devEmailHeader === 'string' && devEmailHeader.trim().length > 0) {
        identity = {
          email: devEmailHeader.trim().toLowerCase(),
          emailVerified: true
        };
      } else if (typeof authHeader === 'string' && authHeader.startsWith('Bearer dev:')) {
        identity = {
          email: authHeader.slice('Bearer dev:'.length).trim().toLowerCase(),
          emailVerified: true
        };
      } else if (typeof authHeader === 'string' && authHeader.startsWith('Bearer ') && verifier) {
        identity = await verifier(authHeader.slice('Bearer '.length).trim());
      }
    } else {
      if (typeof authHeader === 'string' && authHeader.startsWith('Bearer ') && verifier) {
        identity = await verifier(authHeader.slice('Bearer '.length).trim());
      }
    }

    if (!identity) {
      throw new AppError(
        401,
        'UNAUTHORIZED',
        config.AUTH_MODE === 'dev'
          ? 'Missing authentication. Provide X-Dev-User-Email header or Authorization: Bearer <token>.'
          : 'Missing or malformed Authorization: Bearer <firebase_id_token> header.'
      );
    }

    if (!identity.emailVerified) {
      throw new AppError(403, 'EMAIL_NOT_VERIFIED', 'Google account email must be verified');
    }

    const userRes = await db.query<{
      id: string;
      email: string;
      display_name: string;
      avatar_url: string | null;
      firebase_uid: string | null;
      is_admin: boolean;
      is_active: boolean;
      created_at: string | Date;
      updated_at: string | Date;
    }>(
      `SELECT id, email, display_name, avatar_url, firebase_uid, is_admin, is_active, created_at, updated_at
       FROM users
       WHERE LOWER(email) = $1`,
      [identity.email]
    );

    const user = userRes.rows[0];
    if (!user || !user.is_active) {
      throw new AppError(
        403,
        'ACCESS_DENIED',
        `Account ${identity.email} is not on the authorized allowlist.`
      );
    }

    // Update last_seen_at and hydrate profile fields from Google token
    await db.query(
      `UPDATE users
       SET last_seen_at = NOW(),
           firebase_uid = COALESCE(firebase_uid, $2),
           avatar_url = COALESCE($3, avatar_url)
       WHERE id = $1`,
      [user.id, identity.uid ?? null, identity.picture ?? null]
    );

    request.user = {
      id: user.id,
      email: user.email,
      displayName: user.display_name,
      avatarUrl: identity.picture ?? user.avatar_url,
      firebaseUid: user.firebase_uid ?? identity.uid ?? null,
      isAdmin: user.is_admin,
      isActive: user.is_active,
      createdAt: toIso(user.created_at),
      updatedAt: toIso(user.updated_at)
    };
  };
}

export async function requireAdmin(request: FastifyRequest): Promise<void> {
  if (!request.user?.isAdmin) {
    throw new AppError(403, 'ADMIN_REQUIRED', 'Admin privileges are required for this operation.');
  }
}

declare module 'fastify' {
  interface FastifyRequest {
    user?: AuthenticatedUser;
    startTimeHr?: bigint;
  }
}
