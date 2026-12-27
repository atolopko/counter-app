import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { z } from 'zod';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

/**
 * Loads `.env.local` / `.env` files from apps/api or monorepo root without overriding
 * already-set process.env variables (skipped in NODE_ENV=test).
 */
export function loadLocalEnvFiles(env: NodeJS.ProcessEnv = process.env): void {
  if (env.NODE_ENV === 'test') return;
  const repoRoot = path.resolve(__dirname, '../../..');
  const apiRoot = path.resolve(__dirname, '..');
  const candidates = [
    path.join(apiRoot, '.env.local'),
    path.join(apiRoot, '.env'),
    path.join(repoRoot, '.env.local'),
    path.join(repoRoot, '.env')
  ];

  for (const file of candidates) {
    if (!fs.existsSync(file)) continue;
    const raw = fs.readFileSync(file, 'utf8');
    for (const line of raw.split(/\r?\n/)) {
      const trimmed = line.trim();
      if (!trimmed || trimmed.startsWith('#')) continue;
      const eq = trimmed.indexOf('=');
      if (eq <= 0) continue;
      const key = trimmed.slice(0, eq).trim();
      let val = trimmed.slice(eq + 1).trim();
      if (
        (val.startsWith('"') && val.endsWith('"')) ||
        (val.startsWith("'") && val.endsWith("'"))
      ) {
        val = val.slice(1, -1);
      }
      if (env[key] === undefined) {
        env[key] = val;
      }
    }
  }
}

const EnvSchema = z.object({
  APP_ENV: z.enum(['local', 'dev', 'prod']).default('local'),
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  PORT: z.coerce.number().int().min(1).max(65535).default(8080),
  HOST: z.string().default('0.0.0.0'),
  DATABASE_URL: z.string().optional(),
  DATABASE_URL_UNPOOLED: z.string().optional(),
  FORCE_PGLITE: z
    .string()
    .optional()
    .transform((v) => v === 'true'),
  PGLITE_DATA_DIR: z.string().default('.data/pglite'),
  AUTH_MODE: z.enum(['dev', 'firebase']).default('dev'),
  INITIAL_ADMIN_EMAIL: z.string().email().default('admin@counterapp.local'),
  INITIAL_ADMIN_NAME: z.string().default('Counter Admin'),
  FIREBASE_PROJECT_ID: z.string().optional(),
  METRICS_PUBLIC: z
    .string()
    .optional()
    .transform((v) => v === 'true'),
  METRICS_TOKEN: z.string().optional(),
  CORS_ORIGINS: z.string().default('http://localhost:5173,http://localhost:3000'),
  LOG_LEVEL: z.enum(['fatal', 'error', 'warn', 'info', 'debug', 'trace', 'silent']).default('info')
});

export type AppConfig = z.infer<typeof EnvSchema>;

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  if (env === process.env) {
    loadLocalEnvFiles(env);
  }
  const parsed = EnvSchema.parse(env);

  if (parsed.APP_ENV === 'prod' && parsed.AUTH_MODE === 'dev') {
    throw new Error('SECURITY ERROR: AUTH_MODE=dev is strictly forbidden when APP_ENV=prod.');
  }

  if (parsed.FORCE_PGLITE) {
    return {
      ...parsed,
      DATABASE_URL: undefined,
      DATABASE_URL_UNPOOLED: undefined
    };
  }

  return parsed;
}
