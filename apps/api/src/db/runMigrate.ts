import { loadConfig } from '../config.js';
import { createDbClient } from './client.js';
import { runMigrations } from './migrate.js';

async function main() {
  const config = loadConfig();
  // Prefer direct (unpooled) connection for schema migrations per Neon best practices
  const db = createDbClient({
    databaseUrl: config.DATABASE_URL_UNPOOLED ?? config.DATABASE_URL,
    pgliteDataDir: config.PGLITE_DATA_DIR
  });

  try {
    const result = await runMigrations(db, {
      initialAdminEmail: config.INITIAL_ADMIN_EMAIL,
      initialAdminName: config.INITIAL_ADMIN_NAME
    });
    console.log(
      JSON.stringify({
        severity: 'INFO',
        message: 'Migrations complete',
        driver: db.driver,
        usedDirectUrl: Boolean(config.DATABASE_URL_UNPOOLED),
        applied: result.applied
      })
    );
  } finally {
    await db.close();
  }
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
