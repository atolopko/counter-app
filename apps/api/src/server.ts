import { loadConfig } from './config.js';
import { createDbClient } from './db/client.js';
import { runMigrations } from './db/migrate.js';
import { buildApp } from './app.js';

async function start() {
  const config = loadConfig();

  // Neon best practice: run schema migrations over the direct (unpooled) URL when provided,
  // while serving runtime application queries over the pooled DATABASE_URL.
  let migrationResult: { applied: string[] };
  const db = createDbClient({
    databaseUrl: config.DATABASE_URL,
    pgliteDataDir: config.PGLITE_DATA_DIR
  });

  if (config.DATABASE_URL_UNPOOLED && config.DATABASE_URL_UNPOOLED !== config.DATABASE_URL) {
    const migrationDb = createDbClient({ databaseUrl: config.DATABASE_URL_UNPOOLED });
    try {
      migrationResult = await runMigrations(migrationDb, {
        initialAdminEmail: config.INITIAL_ADMIN_EMAIL,
        initialAdminName: config.INITIAL_ADMIN_NAME
      });
    } finally {
      await migrationDb.close();
    }
  } else {
    migrationResult = await runMigrations(db, {
      initialAdminEmail: config.INITIAL_ADMIN_EMAIL,
      initialAdminName: config.INITIAL_ADMIN_NAME
    });
  }

  const { app } = await buildApp({ config, db });

  app.log.info(
    {
      env: config.APP_ENV,
      authMode: config.AUTH_MODE,
      dbDriver: db.driver,
      usedDirectMigrationUrl: Boolean(config.DATABASE_URL_UNPOOLED),
      appliedMigrations: migrationResult.applied
    },
    'Database initialized and migrations verified'
  );

  const shutdown = async (signal: string) => {
    app.log.info({ signal }, 'Shutting down Count It! API');
    await app.close();
    await db.close();
    process.exit(0);
  };

  process.on('SIGINT', () => void shutdown('SIGINT'));
  process.on('SIGTERM', () => void shutdown('SIGTERM'));

  await app.listen({ host: config.HOST, port: config.PORT });
  app.log.info(
    { host: config.HOST, port: config.PORT, docsUrl: `http://localhost:${config.PORT}/docs` },
    'Count It! API listening'
  );
}

start().catch((err) => {
  console.error(err);
  process.exit(1);
});
