import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { DbClient } from './client.js';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

function resolveSqlDir(): string {
  // Works both from src/db (tsx) and dist/db (compiled JS)
  const candidates = [
    path.resolve(__dirname, '../../sql'),
    path.resolve(process.cwd(), 'sql'),
    path.resolve(process.cwd(), 'apps/api/sql')
  ];
  for (const dir of candidates) {
    if (fs.existsSync(dir)) return dir;
  }
  throw new Error(`Could not locate SQL migrations directory. Checked: ${candidates.join(', ')}`);
}

export async function runMigrations(
  db: DbClient,
  options?: { initialAdminEmail?: string; initialAdminName?: string }
): Promise<{ applied: string[] }> {
  await db.exec(`
    CREATE TABLE IF NOT EXISTS schema_migrations (
      filename   TEXT PRIMARY KEY,
      applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
    );
  `);

  const sqlDir = resolveSqlDir();
  const files = fs
    .readdirSync(sqlDir)
    .filter((f) => f.endsWith('.sql'))
    .sort();

  const existing = await db.query<{ filename: string }>('SELECT filename FROM schema_migrations');
  const appliedSet = new Set(existing.rows.map((r) => r.filename));
  const applied: string[] = [];

  for (const file of files) {
    if (appliedSet.has(file)) continue;
    const sql = fs.readFileSync(path.join(sqlDir, file), 'utf8');
    await db.exec(sql);
    await db.query('INSERT INTO schema_migrations (filename) VALUES ($1) ON CONFLICT DO NOTHING', [
      file
    ]);
    applied.push(file);
  }

  // Bootstrap initial admin user idempotently (with is_admin = TRUE, is_active = TRUE)
  if (options?.initialAdminEmail) {
    await db.query(
      `INSERT INTO users (email, display_name, is_admin, is_active)
       VALUES ($1, $2, TRUE, TRUE)
       ON CONFLICT (email) DO NOTHING`,
      [options.initialAdminEmail.toLowerCase(), options.initialAdminName ?? 'Counter Admin']
    );
  }

  return { applied };
}
