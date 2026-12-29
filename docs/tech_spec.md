# Count It! — Technical Specification

This document specifies the cloud architecture, PostgreSQL 16 schema, REST API contract, authentication & per-user isolation model, and web app integration for **Count It!**.

---

## 1. System Architecture

```mermaid
flowchart LR
  subgraph Clients
    AND["Native Android App<br/>(Kotlin + Compose)<br/>com.example.counterapp"]
    WEB["Web App<br/>(apps/web · React + Vite)"]
  end

  subgraph Auth["Firebase Auth (counter-app-202612)"]
    FB["Google Sign-In<br/>Firebase ID Tokens (JWT)"]
  end

  subgraph GCP["Google Cloud Platform (us-east1)"]
    CR_PROD["Cloud Run: counter-app-api-prod<br/>Fastify 5 + TypeScript"]
    CR_DEV["Cloud Run: counter-app-api-dev<br/>Fastify 5 + TypeScript"]
    SM["Secret Manager<br/>Pooled & Unpooled DB URLs"]
    OBS["Cloud Logging & Monitoring<br/>counter_app_request_count<br/>counter_app_request_latency_ms"]
  end

  subgraph Neon["Neon PostgreSQL 16 (dry-mouse-39911182)"]
    NEON_PROD[("production branch<br/>br-late-cloud-bmq9gbwx")]
    NEON_DEV[("dev branch<br/>br-steep-boat-bm1pdr7t")]
  end

  AND -->|"Credential Manager"| FB
  WEB -->|"Firebase JS SDK"| FB
  AND -->|"HTTPS + Bearer JWT"| CR_PROD
  AND -.->|"Hidden Dev Mode"| CR_DEV
  WEB -->|"Firebase Hosting /api/** rewrite"| CR_PROD
  WEB -.->|"Firebase Hosting dev /api/** rewrite"| CR_DEV

  CR_PROD -->|"Verify JWT"| FB
  CR_DEV -->|"Verify JWT"| FB
  SM --> CR_PROD
  SM --> CR_DEV
  CR_PROD -->|"Pooled runtime / Unpooled migrate"| NEON_PROD
  CR_DEV -->|"Pooled runtime / Unpooled migrate"| NEON_DEV
  CR_PROD --> OBS
  CR_DEV --> OBS
```

### Runtime & Deployment Topology
- **API Runtime**: Node.js 22 + Fastify 5 (`apps/api`), sharing Zod schemas and TypeScript types from `@counter-app/shared` (`packages/shared`).
- **Web Client (`apps/web`)**: React 19 + Vite + Tailwind CSS v4 (Material 3) SPA (`@counter-app/web`), deployed to Firebase Hosting (`dev` and `prod` targets) with same-origin `/api/**` and `/health` rewrites to Cloud Run and a scoped `localStorage` optimistic increment outbox. See [docs/web_app_tech_spec.md](./web_app_tech_spec.md).
- **Database Drivers**:
  - **Cloud / Neon**: `pg.Pool` over pooled `DATABASE_URL` (`-pooler` hostname) for runtime queries, and direct `DATABASE_URL_UNPOOLED` for startup/CLI SQL migrations.
  - **Local / Test**: Embedded PostgreSQL 16 via `@electric-sql/pglite` when `FORCE_PGLITE=true` or in Vitest (`NODE_ENV=test`), requiring zero local Docker containers.
- **Scale-to-Zero**: Cloud Run services run with `min-instances=0`, `max-instances=2`, `1 vCPU`, `512Mi` memory. Startup runs SQL migrations idempotently before listening.
- **Android Optimistic Outbox & Sync (`apps/android/.../data/sync/`)**:
  - Counter increments update UI state (`currentCount`, daily/weekly/monthly/yearly totals, and `latestLog`) immediately on tap and persist durably to `filesDir/pending_increments.json` via atomic temp-file-and-rename (`FilePendingIncrementStore`) before dispatching HTTP.
  - `IncrementSyncCoordinator` drains queued items per active `(normalizedBaseUrl, authScope)` in single-flight FIFO order, sending each tap's exact `timestampMs` and stable `Idempotency-Key` (`clientEventId`), with bounded exponential backoff (`2s` → `4s` → `8s` → `16s` → `30s`) on transient errors and eviction + server reconciliation on permanent `400`/`403`/`404`/`409`/`422` errors.
  - Strict scope isolation ensures `DEV`/Local queued writes never flush into `PROD` or another signed-in account, and `HomeScreen` surfaces sync state (`Saved`, `Syncing`, `PendingRetry`) via a top-bar cloud icon and status/retry dialog.

---

## 2. PostgreSQL 16 Schema

Defined in [apps/api/sql/0001_initial_schema.sql](../apps/api/sql/0001_initial_schema.sql), [apps/api/sql/0002_drop_client_migrations.sql](../apps/api/sql/0002_drop_client_migrations.sql), [apps/api/sql/0003_add_increment_step.sql](../apps/api/sql/0003_add_increment_step.sql), and [apps/api/sql/0004_add_counter_goals.sql](../apps/api/sql/0004_add_counter_goals.sql).

### `users`
Stores the invite-only Google Sign-In allowlist and admin flag.

| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY DEFAULT gen_random_uuid()` | Internal user identifier |
| `email` | `TEXT` | `NOT NULL UNIQUE` | Normalized lowercase email |
| `firebase_uid` | `TEXT` | `UNIQUE` | Hydrated automatically on first Firebase login |
| `display_name` | `TEXT` | `NOT NULL` | Display name |
| `avatar_url` | `TEXT` | Nullable | Hydrated from Google profile picture |
| `is_admin` | `BOOLEAN` | `NOT NULL DEFAULT FALSE` | Required for `/api/v1/users` management |
| `is_active` | `BOOLEAN` | `NOT NULL DEFAULT TRUE` | Set `FALSE` to revoke access without deleting data |
| `last_seen_at` | `TIMESTAMPTZ` | Nullable | Updated on each authenticated request |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT NOW()` | |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT NOW()` | |

### `counters`
Stores each user's counters. Strictly owned by `user_id`.

| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY DEFAULT gen_random_uuid()` | |
| `user_id` | `UUID` | `NOT NULL REFERENCES users(id) ON DELETE CASCADE` | Strict ownership key |
| `name` | `TEXT` | `NOT NULL` | Counter title (1–160 chars) |
| `current_count` | `INT` | `NOT NULL DEFAULT 0` | Cached total, transactionally synchronized with `event_logs` |
| `last_increment_amount` | `INT` | `NOT NULL DEFAULT 10 CHECK (last_increment_amount > 0)` | Current/default increment amount applied by the main increment button |
| `increment_step` | `INT` | `NOT NULL DEFAULT 1 CHECK (increment_step > 0)` | Step amount used by the `Step -` / `Step +` controls to adjust `last_increment_amount` |
| `daily_goal` | `INT` | `CHECK (daily_goal IS NULL OR daily_goal > 0)` | Optional positive daily target |
| `weekly_goal` | `INT` | `CHECK (weekly_goal IS NULL OR weekly_goal > 0)` | Optional positive rolling 7-day target |
| `monthly_goal` | `INT` | `CHECK (monthly_goal IS NULL OR monthly_goal > 0)` | Optional positive calendar-month target |
| `yearly_goal` | `INT` | `CHECK (yearly_goal IS NULL OR yearly_goal > 0)` | Optional positive calendar-year target |
| `is_expanded` | `BOOLEAN` | `NOT NULL DEFAULT TRUE` | UI card expand/collapse state |
| `sort_order` | `INT` | `NOT NULL DEFAULT 0` | Display ordering |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT NOW()` | |
| `updated_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT NOW()` | |

- **Index**: `idx_counters_user_sort ON counters (user_id, sort_order ASC, created_at ASC)`

### `event_logs`
Immutable-order audit trail of every increment, adjustment, or imported historical event.

| Column | Type | Constraints | Notes |
| :--- | :--- | :--- | :--- |
| `id` | `UUID` | `PRIMARY KEY DEFAULT gen_random_uuid()` | |
| `counter_id` | `UUID` | `NOT NULL REFERENCES counters(id) ON DELETE CASCADE` | |
| `user_id` | `UUID` | `NOT NULL REFERENCES users(id) ON DELETE CASCADE` | Redundant ownership key for fast isolation & indexing |
| `seq` | `BIGINT` | `GENERATED ALWAYS AS IDENTITY NOT NULL` | Deterministic tie-breaker when two events share the same `occurred_at` millisecond |
| `occurred_at` | `TIMESTAMPTZ` | `NOT NULL` | Event timestamp (exposed as both ISO-8601 `occurredAt` and `timestampMs`) |
| `amount_changed` | `INT` | `NOT NULL` | Signed delta for this event |
| `resulting_count` | `INT` | `NOT NULL` | Cumulative running total at `(occurred_at, seq)` |
| `client_event_id` | `TEXT` | Nullable | Optional client-supplied idempotency key for `/increment` |
| `created_at` | `TIMESTAMPTZ` | `NOT NULL DEFAULT NOW()` | |

- **Indexes**:
  - `idx_event_logs_counter_order ON event_logs (counter_id, occurred_at ASC, seq ASC)`
  - `idx_event_logs_user_occurred ON event_logs (user_id, occurred_at DESC)`
  - `uq_event_logs_user_client_event UNIQUE ON event_logs (user_id, client_event_id) WHERE client_event_id IS NOT NULL`

> **Transactional Consistency**: Whenever an event log is edited (`PATCH .../logs/:logId`), deleted (`DELETE .../logs/:logId`), or undone (`POST .../undo`), the API locks the parent counter row in a PostgreSQL transaction, recomputes `resulting_count` across the counter's ordered `(occurred_at ASC, seq ASC)` log timeline, and updates `counters.current_count` atomically.

> **Schema History**: `0001_initial_schema.sql` originally created a `client_migrations` table to support the one-time `v2.0.0` Room-to-Cloud migration bridge from `v1.0` Room SQLite. `0002_drop_client_migrations.sql` drops `client_migrations` now that the migration bridge has been retired.

---

## 3. REST API Contract

All `/api/v1/*` endpoints return JSON and use the standard error envelope:
```json
{
  "error": {
    "code": "ERROR_CODE",
    "message": "Human-readable description",
    "details": {},
    "requestId": "req-uuid"
  }
}
```
Interactive OpenAPI documentation (Scalar API Reference) is served at `GET /docs`, with the raw OpenAPI spec at `GET /docs/openapi.json` and `GET /docs/openapi.yaml`.

### Health & Observability

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/health` | Public | Liveness probe (`status`, `service`, `env`, `dbDriver`, `timestamp`). |
| `GET` | `/ready` | Public | Readiness probe; pings PostgreSQL (`200 ready` or `503 not_ready`). |
| `GET` | `/metrics` | Local/Public or Bearer/Auth | Prometheus text-format metrics. |
| `GET` | `/api/v1/admin/metrics` | Authenticated | JSON summary of request counts by route/status and p50/p95/p99 latencies. |

### Users & Allowlist

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/me` | Authenticated | Returns the signed-in `user` profile and active `authMode`. |
| `GET` | `/api/v1/users` | Admin (`is_admin=true`) | Lists all allowlisted users ordered by `created_at ASC`. |
| `POST` | `/api/v1/users` | Admin (`is_admin=true`) | Invites a new user (`email`, optional `displayName`, `isAdmin`). Returns `201`. |
| `PATCH` | `/api/v1/users/:userId` | Admin (`is_admin=true`) | Updates `displayName`, `isAdmin`, or `isActive` (soft-disable). |

### Counters & Event Logs

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/counters?dayStartMs=<ms>&weekStartMs=<ms>&monthStartMs=<ms>&yearStartMs=<ms>` | Authenticated | Lists caller's counters with `addedToday`, `addedThisWeek`, `addedThisMonth`, `addedThisYear`, and `latestLog` (all 4 boundary query parameters are optional and default to UTC day/7-day/month/year starts). |
| `POST` | `/api/v1/counters` | Authenticated | Creates a counter (`name`, `lastIncrementAmount`, `incrementStep`, optional `dailyGoal`, `weeklyGoal`, `monthlyGoal`, `yearlyGoal`, `isExpanded`, `sortOrder`). Returns `201`. |
| `GET` | `/api/v1/counters/:id?dayStartMs=<ms>&weekStartMs=<ms>&monthStartMs=<ms>&yearStartMs=<ms>` | Authenticated | Returns a single counter summary owned by caller (`404` otherwise), including period totals and configured goals. |
| `PATCH` | `/api/v1/counters/:id` | Authenticated | Updates `name`, `lastIncrementAmount`, `incrementStep`, `dailyGoal`, `weeklyGoal`, `monthlyGoal`, `yearlyGoal`, `isExpanded`, or `sortOrder`. Omitting a goal leaves it unchanged; passing explicit `null` clears it; values `<= 0` fail with `400 VALIDATION_ERROR`. |
| `DELETE` | `/api/v1/counters/:id` | Authenticated | Deletes counter and cascades its `event_logs`. Returns `204`. |
| `POST` | `/api/v1/counters/:id/increment` | Authenticated | Atomically adds an event log (`amount`, optional `timestampMs`, optional `Idempotency-Key` / `idempotencyKey` / `clientEventId`) and updates `current_count`. |
| `POST` | `/api/v1/counters/:id/undo` | Authenticated | Removes the latest event log by `(occurred_at DESC, seq DESC)` and recalculates `current_count`. |
| `GET` | `/api/v1/counters/:id/logs` | Authenticated | Lists full event log history ordered by `(occurred_at ASC, seq ASC)`. |
| `PATCH` | `/api/v1/counters/:id/logs/:logId` | Authenticated | Edits `amountChanged` and/or `timestampMs` and recomputes all subsequent `resulting_count` values and `current_count`. |
| `DELETE` | `/api/v1/counters/:id/logs/:logId` | Authenticated | Deletes a specific log entry and recomputes all subsequent `resulting_count` values and `current_count`. |

### Lossless Backup & Import / Export

| Method | Path | Auth | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/export/json` | Authenticated | Exports all caller's counters and ordered event logs in lossless `schemaVersion: 1` JSON format. |
| `POST` | `/api/v1/import/json` | Authenticated | Imports counters and event logs from a `schemaVersion: 1` lossless JSON backup. Returns `201`. |

> **Note**: Legacy date-only (`MM/DD/YY`) lossy text import/export and the one-time `v2.0.0` Room bulk migration endpoint (`POST /api/v1/migrations/import`) have been removed; richer export features will be provided in the future sibling web app (`apps/web`).

---

## 4. Per-User Isolation & Auth Security Model

1. **Authentication Modes (`apps/api/src/plugins/auth.ts`)**:
   - **Production & Cloud Dev (`AUTH_MODE=firebase`)**: Extracts `Authorization: Bearer <firebase_id_token>`, verifies signature, expiry, audience (`FIREBASE_PROJECT_ID=counter-app-202612`), and revocation via `firebase-admin/auth` (`verifyIdToken(token, true)`). Rejects tokens without a verified email (`403 EMAIL_NOT_VERIFIED`).
   - **Local Dev Only (`AUTH_MODE=dev`)**: Accepts `X-Dev-User-Email: <email>` or `Authorization: Bearer dev:<email>`. **Hard fail-safe**: `apps/api/src/config.ts` throws a fatal startup error if `APP_ENV=prod && AUTH_MODE=dev`.
2. **Allowlist Gate**:
   - Verified email is looked up case-insensitively in `users`. Missing or `is_active = FALSE` accounts are rejected with `403 ACCESS_DENIED`.
   - On successful login, `last_seen_at`, `firebase_uid`, and `avatar_url` are automatically hydrated.
3. **Strict Row-Level Ownership**:
   - Every service query in `counterService.ts` and `migrationAndIoService.ts` filters by `user_id = request.user.id`.
   - Attempting to read, mutate, or delete a counter or log UUID belonging to another user returns `404` (never leaking whether the UUID exists).
4. **Admin Separation**:
   - Allowlist administration (`/api/v1/users*`) is guarded by `requireAdmin`, requiring `request.user.isAdmin === true` (`403 ADMIN_REQUIRED` otherwise).

---

## 5. Web Application (`apps/web`) & Firebase Hosting

The sibling React 19 + Vite web application under `apps/web/` (`@counter-app/web`) is implemented and documented in full in [docs/web_app_tech_spec.md](./web_app_tech_spec.md):
1. **Workspace Package**: `apps/web/package.json` (`@counter-app/web`) imports Zod schemas and TypeScript DTOs directly from `@counter-app/shared`.
2. **Firebase Web Auth**: `apps/web/src/lib/firebase.ts` initializes the Firebase JS SDK against project `counter-app-202612` (`Count It! Web`), attaching `Authorization: Bearer <idToken>` on API requests (or `X-Dev-User-Email` synchronously when `VITE_AUTH_MODE=dev` locally).
3. **Dev Proxy & Firebase Hosting**:
   - `apps/web/vite.config.ts` proxies `/api` and `/health` → `http://localhost:8080` (or `VITE_DEV_PROXY_TARGET`).
   - Root `firebase.json` and `.firebaserc` define `dev` (`counter-app-202612-dev`) and `prod` (`counter-app-202612`) hosting targets rewriting `/api/**` and `/health` to Cloud Run `counter-app-api-dev` and `counter-app-api-prod` in `us-east1` for same-origin API calls without CORS overhead.
   - All Firebase Hosting domains (`counter-app-202612-dev.web.app`, `counter-app-202612.web.app`, and `localhost`) must be authorized under **Firebase Console → Authentication → Settings → Authorized domains**.
