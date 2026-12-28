-- Count It! Initial Cloud Schema (PostgreSQL 16 / Neon / PGlite)

CREATE TABLE IF NOT EXISTS users (
  id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  email         TEXT NOT NULL UNIQUE,
  firebase_uid  TEXT UNIQUE,
  display_name  TEXT NOT NULL,
  avatar_url    TEXT,
  is_admin      BOOLEAN NOT NULL DEFAULT FALSE,
  is_active     BOOLEAN NOT NULL DEFAULT TRUE,
  last_seen_at  TIMESTAMPTZ,
  created_at    TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS counters (
  id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id               UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  name                  TEXT NOT NULL,
  current_count         INT NOT NULL DEFAULT 0,
  last_increment_amount INT NOT NULL DEFAULT 10 CHECK (last_increment_amount > 0),
  is_expanded           BOOLEAN NOT NULL DEFAULT TRUE,
  sort_order            INT NOT NULL DEFAULT 0,
  created_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  updated_at            TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_counters_user_sort
  ON counters (user_id, sort_order ASC, created_at ASC);

CREATE TABLE IF NOT EXISTS event_logs (
  id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  counter_id      UUID NOT NULL REFERENCES counters(id) ON DELETE CASCADE,
  user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  seq             BIGINT GENERATED ALWAYS AS IDENTITY NOT NULL,
  occurred_at     TIMESTAMPTZ NOT NULL,
  amount_changed  INT NOT NULL,
  resulting_count INT NOT NULL,
  client_event_id TEXT,
  created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_event_logs_counter_order
  ON event_logs (counter_id, occurred_at ASC, seq ASC);

CREATE INDEX IF NOT EXISTS idx_event_logs_user_occurred
  ON event_logs (user_id, occurred_at DESC);

CREATE UNIQUE INDEX IF NOT EXISTS uq_event_logs_user_client_event
  ON event_logs (user_id, client_event_id)
  WHERE client_event_id IS NOT NULL;

CREATE TABLE IF NOT EXISTS client_migrations (
  id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  client_migration_id TEXT NOT NULL,
  source_app_version  TEXT,
  counters_imported   INT NOT NULL,
  events_imported     INT NOT NULL,
  payload_sha256      TEXT NOT NULL,
  created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
  UNIQUE (user_id, client_migration_id)
);
