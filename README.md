# Count It! — Cloud-Synced Event & Counter Tracker

Cloud-ready full-stack personal counter and event history tracker (**TypeScript Fastify 5 REST API**, **Native Kotlin Jetpack Compose Android App**, and shared **Zod/TypeScript contract package**) backed by **Neon PostgreSQL 16** and **Google Cloud Run**. Supports strict per-user data isolation, invite-only Firebase Google Sign-In, transactional event history with undo/edit/delete recomputation, lossless JSON backup/restore (with richer export planned for the future web app), and full request observability.

### Monorepo Architecture
- `apps/api/` — `@counter-app/api`: Fastify 5 + TypeScript REST API, SQL migrations (`apps/api/sql/`), Neon/PGlite DB layer, Scalar OpenAPI docs `/docs`, Prometheus `/metrics`, and Cloud Logging structured request logs.
- `apps/android/` — Native Kotlin + Jetpack Compose (Material 3) + Vico charting Android app (`com.example.counterapp`), using Credential Manager + Firebase Auth and Hidden Dev Mode.
- `packages/shared/` — `@counter-app/shared`: Shared Zod schemas and TypeScript DTOs used by the API and ready for future web clients.
- `infra/` — Cloud Build (`cloudbuild.yaml`), Cloud Run deployment (`deploy-cloud-run.sh`), Cloud Logging metrics (`setup-observability.sh`), and PostgreSQL backup/restore scripts (`db-dump.sh`, `db-restore.sh`).
- `apps/web/` — `@counter-app/web`: React 19 + Vite + Tailwind CSS v4 (Material 3) web client sharing `@counter-app/shared`, with optimistic `localStorage` outbox sync and Firebase Auth/Hosting (see [§9](#9-web-application-appsweb--local-dev--firebase-hosting)).

---

## 1. Environments & Service Directory

### Live Cloud Services (`us-east1` · Free Tier Scale-to-Zero)

| Environment | Web App URL (Firebase Hosting) | API Base URL (Cloud Run) | Cloud Run Service | Neon Branch | Auth Mode |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **`local`** | `http://localhost:5173` (`npm run dev:web`) | `http://localhost:8080` (`npm run dev:api`) | Local Fastify server | Neon `dev` (`.env.local`) or offline `PGlite` | `AUTH_MODE=dev` (`X-Dev-User-Email`) |
| **`dev`** | https://counter-app-202612-dev.web.app | https://counter-app-api-dev-vvcbu74mca-ue.a.run.app | `counter-app-api-dev` | `dev` (`br-steep-boat-bm1pdr7t`) | Firebase Google OAuth + Allowlist |
| **`prod`** | https://counter-app-202612.web.app | https://counter-app-api-prod-vvcbu74mca-ue.a.run.app | `counter-app-api-prod` | `production` (`br-late-cloud-bmq9gbwx`) | Firebase Google OAuth + Allowlist |

### Consoles & Identifiers
- **GCP Project**: `counter-app-202612` (Project Number `327148059325`, Region `us-east1`)
  - Cloud Run Services: https://console.cloud.google.com/run?project=counter-app-202612
  - Cloud Build History: https://console.cloud.google.com/cloud-build/builds?project=counter-app-202612
  - Artifact Registry (`us-east1/counter-app`): https://console.cloud.google.com/artifacts/docker/counter-app-202612/us-east1/counter-app?project=counter-app-202612
  - Secret Manager: https://console.cloud.google.com/security/secret-manager?project=counter-app-202612
  - Cloud Logging: https://console.cloud.google.com/logs/query?project=counter-app-202612
  - Cloud Monitoring (Metrics Explorer): https://console.cloud.google.com/monitoring/metrics-explorer?project=counter-app-202612
- **Firebase Console** (Google Sign-In Auth & Android App):
  - Project Overview: https://console.firebase.google.com/project/counter-app-202612/overview
  - Auth Providers: https://console.firebase.google.com/project/counter-app-202612/authentication/providers
  - Auth Settings (Authorized Domains): https://console.firebase.google.com/project/counter-app-202612/authentication/settings
  - Users: https://console.firebase.google.com/project/counter-app-202612/authentication/users
  - Android App ID: `1:327148059325:android:939533460b0fb2d70fd5d4` (`com.example.counterapp`)
  - Registered Local Debug Keystore SHA-1: `86:A1:CC:EC:95:DC:A0:F8:DC:5B:8C:70:72:3D:67:67:85:94:E9:42`
  - Initial Admin Email: `atolopko@gmail.com`
- **Neon PostgreSQL 16** (Org `org-red-pine-66734080` · Project `dry-mouse-39911182` · `counter-app` · `aws-us-east-1`):
  - Neon Console: https://console.neon.tech/app/projects/dry-mouse-39911182
  - `production` Branch: `br-late-cloud-bmq9gbwx` (default, never auto-expires)
  - `dev` Branch: `br-steep-boat-bm1pdr7t` (persistent child of `production`, never auto-expires)
  - Branch Policy: Configured in [neon.ts](./neon.ts) (`production` and `dev` never auto-expire; ad-hoc feature branches default to `7d` TTL).

---

## 2. Local Development (Zero Docker Required)

### Prerequisites
- **Node.js 22+** & `npm`
- **Neon CLI** (`npm i -g neon@latest`, signed in via `neon login`) — only needed for Neon branch management / `.env.local` sync
- **Google Cloud CLI (`gcloud`)** — only needed for deploying or inspecting cloud logs/secrets (on macOS Homebrew, ensure `/opt/homebrew/share/google-cloud-sdk/bin` is on your `PATH`)

### Running Locally
```bash
npm install

# Option A: Run 100% offline with embedded PostgreSQL 16 (PGlite stored in apps/api/.data/pglite)
FORCE_PGLITE=true INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run seed       # optional sample counters
FORCE_PGLITE=true INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run dev:api

# Option B: Run locally against your linked Neon `dev` branch (via gitignored .env.local)
neon checkout dev && neon env pull   # refreshes .env.local if needed
INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run dev:api
```

### Local Endpoints & Quick `curl` Examples
- **Scalar API Reference (Interactive OpenAPI Docs)**: `http://localhost:8080/docs` (spec at `/docs/openapi.json` and `/docs/openapi.yaml`)
- **Liveness / Readiness**: `http://localhost:8080/health` · `http://localhost:8080/ready`
- **Prometheus Metrics**: `http://localhost:8080/metrics`
- **JSON Request Metrics Summary**: `http://localhost:8080/api/v1/admin/metrics`

```bash
# Quick authenticated local calls (when AUTH_MODE=dev)
curl -H "X-Dev-User-Email: atolopko@gmail.com" http://localhost:8080/api/v1/me
curl -H "X-Dev-User-Email: atolopko@gmail.com" http://localhost:8080/api/v1/counters

# Create a counter and increment it
curl -X POST http://localhost:8080/api/v1/counters \
  -H "X-Dev-User-Email: atolopko@gmail.com" \
  -H "Content-Type: application/json" \
  -d '{"name": "Pushups", "lastIncrementAmount": 10}'

# Inspect live counts by endpoint+status and p50/p95/p99 latencies
curl -H "X-Dev-User-Email: atolopko@gmail.com" http://localhost:8080/api/v1/admin/metrics
```

> **Security Note**: `AUTH_MODE=dev` (`X-Dev-User-Email` or `Bearer dev:<email>`) is strictly forbidden at startup whenever `APP_ENV=prod` (`apps/api/src/config.ts` throws `SECURITY ERROR`). Both Cloud Run `dev` and `prod` run with `AUTH_MODE=firebase` and require a verified Google Firebase ID token matched against the `users` allowlist table.

---

## 3. Database Access, Neon Branching, Migrations & Backup/Restore

Count It! follows Neon's pooled vs. direct connection best practices:
- **`DATABASE_URL`** (pooled `-pooler` hostname): Used for all runtime application queries via `pg.Pool`.
- **`DATABASE_URL_UNPOOLED`** (direct hostname): Used automatically for schema migrations on startup and in `npm run migrate`.
- **Branch Policy (`neon.ts`)**: `production` (`br-late-cloud-bmq9gbwx`) and `dev` (`br-steep-boat-bm1pdr7t`) never auto-expire; ad-hoc feature branches created via `neon checkout <branch>` default to a `7d` TTL.

### Common Database Commands
```bash
# List Neon branches
neon branches list

# Open interactive psql against Neon dev or production
psql "$(neon connection-string dev)"
psql "$(neon connection-string production)"

# Run SQL migrations explicitly against the currently linked branch (.env.local)
npm run migrate

# Seed demo counter data (safe/idempotent; recommended for local/dev only)
INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run seed
```

### Adding a New Schema Migration
1. Add a sequentially numbered SQL file under `apps/api/sql/` (e.g., `0003_add_feature.sql`).
2. Test locally with `npm test` (runs every migration cleanly on fresh PGlite) and against a Neon branch (`neon checkout dev && npm run migrate`).
3. Deploy `dev` first, verify, then deploy `prod` (migrations run idempotently on server boot via `DATABASE_URL_UNPOOLED`).

### Backup, Restore & Cross-Environment Data Migration

Two wrapper scripts in `infra/` automate `pg_dump` and `pg_restore` using Count It!'s **direct (unpooled)** connection strings (`counter-app-db-url-unpooled-{dev,prod}` in GCP Secret Manager, with automatic fallback to `neon connection-string <branch>` if `gcloud` isn't active, or `.env.local` for `local`):

```bash
# Prerequisites on macOS (Homebrew installs libpq keg-only; the scripts add it to PATH automatically)
brew install libpq

# 1. Dump an environment to backups/counter-app-<env>-<timestamp>.dump (gitignored)
./infra/db-dump.sh prod
./infra/db-dump.sh dev --output backups/dev-snapshot.dump
./infra/db-dump.sh local

# Or via npm scripts (note the `--` separator for flags):
npm run db:dump -- prod

# 2. Restore (drops & recreates public schema inside a single transaction)
#    - Validates the archive first
#    - Prints current destination row counts
#    - Offers to back up the destination database first [Y/n]
#    - Requires typing the target name (or 'restore-prod' for prod)
./infra/db-restore.sh dev backups/counter-app-prod-20261227-170000.dump
npm run db:restore -- dev backups/counter-app-prod-20261227-170000.dump
```

#### Direct `pg_dump` / `pg_restore` Commands (Without Wrappers)

If you prefer running PostgreSQL's native tools directly, always pass the **unpooled** connection string (without `-pooler` in the hostname):

```bash
export PATH="/opt/homebrew/opt/libpq/bin:$PATH"
SRC_URL="$(gcloud secrets versions access latest --secret=counter-app-db-url-unpooled-prod --project=counter-app-202612)"
DST_URL="$(gcloud secrets versions access latest --secret=counter-app-db-url-unpooled-dev  --project=counter-app-202612)"

# Dump custom compressed archive
pg_dump --dbname="$SRC_URL" --format=custom --schema=public --no-owner --no-privileges --file=prod.dump

# Clean target public schema and restore atomically
psql "$DST_URL" -v ON_ERROR_STOP=1 -c "SET lock_timeout = '10s'; DROP SCHEMA IF EXISTS public CASCADE; CREATE SCHEMA public;"
pg_restore --dbname="$DST_URL" --single-transaction --exit-on-error --no-owner --no-privileges --schema=public prod.dump
psql "$DST_URL" -v ON_ERROR_STOP=1 -c "ANALYZE;"
```

#### Instant Copy-on-Write `prod` → `dev` Reset & Neon Notes
- **Instant branch reset**: Because `dev` (`br-steep-boat-bm1pdr7t`) is a child branch of `production` (`br-late-cloud-bmq9gbwx`) in Neon, you can refresh `dev` instantly via copy-on-write:
  ```bash
  neon branches reset dev --parent --preserve-under-name dev-backup-$(date +%Y%m%d)
  ```
  Use `infra/db-dump.sh` / `infra/db-restore.sh` when you want portable `.dump` archives, pre-deploy `prod` backups, or `dev` → `prod` / cross-project restores.
- **User allowlist (`users`)**: Both `dev` and `prod` share Firebase project `counter-app-202612`, so `users` rows and `firebase_uid` values remain valid across restores.
- **Schema versions**: If you restore an older dump onto an environment running newer API code, run `npm run migrate` (or restart the Cloud Run service) so newer SQL files in `apps/api/sql/` are applied.

---

## 4. Testing Guide (Local & Cloud)

| Test Suite | Command | What It Verifies |
| :--- | :--- | :--- |
| **Build & Typecheck** | `npm run build && npm run typecheck` | Compiles `@counter-app/shared` + `@counter-app/api` with strict TypeScript. |
| **API Integration Suite** | `npm test` | Runs Vitest (`apps/api/test/api.integration.test.ts` & `migration.test.ts`) against real in-memory PostgreSQL 16 (PGlite): auth/allowlist, strict per-user isolation, counter CRUD, transactional increment/undo/edit/delete recomputation, lossless JSON backup/restore, and metrics. |
| **Live Local E2E Smoke** | `E2E_BASE_URL=http://localhost:8080 E2E_DEV_EMAIL=atolopko@gmail.com npm run test:e2e` | Exercises a running local server (PGlite or Neon `dev`) end-to-end and auto-cleans temporary test records. |
| **Live Cloud E2E Smoke** | `E2E_BASE_URL=https://counter-app-api-dev-vvcbu74mca-ue.a.run.app E2E_AUTH_TOKEN="<firebase_id_token>" npm run test:e2e` | Exercises live Cloud Run `dev` or `prod` with a real Firebase Google ID token and auto-cleans test records. |
| **Android Unit Tests & APK** | `(cd apps/android && JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home" ANDROID_HOME="$HOME/Library/Android/sdk" ./gradlew testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin)` | Runs JVM unit tests (ViewModels, API client, repository, Dev Mode config), compiles instrumented tests, and builds the debug APK. |

### Obtain a Firebase ID Token for Developer CLI / `curl` / E2E Testing
End-user apps manage and refresh Firebase ID tokens automatically via Google Sign-In. For manual `curl` requests, Scalar API docs (`/docs`), or cloud E2E smoke runs, use the local CLI token helper (`apps/api/scripts/token-server.mjs`):
```bash
FIREBASE_API_KEY="<your_firebase_web_api_key>" npm run auth:token
# Open http://localhost:5179 -> Sign in with Google -> click "Copy Token"
# (Also prints ready-to-run curl and npm run test:e2e commands)
```

### Quick Cloud Health & Auth Check (No Token Needed)
```bash
for URL in \
  "https://counter-app-api-dev-vvcbu74mca-ue.a.run.app" \
  "https://counter-app-api-prod-vvcbu74mca-ue.a.run.app"; do
  echo "=== $URL ==="
  curl -sS "$URL/health" && echo ""
  curl -sS "$URL/ready"  && echo ""
  curl -sS -o /dev/null -w "Unauth /api/v1/counters -> HTTP %{http_code} (expect 401)\n" "$URL/api/v1/counters"
done
```

---

## 5. Deploying `dev` & `prod` to Google Cloud Run

No local Docker install is required — [infra/deploy-cloud-run.sh](./infra/deploy-cloud-run.sh) builds remotely via **Google Cloud Build** (using [infra/cloudbuild.yaml](./infra/cloudbuild.yaml) and [.gcloudignore](./.gcloudignore)) and deploys to Cloud Run in `us-east1` (`min-instances=0`, `max-instances=2`, `512Mi` RAM).

```bash
# Deploy dev (binds Neon dev secrets)
./infra/deploy-cloud-run.sh dev  counter-app-202612 counter-app-202612 atolopko@gmail.com us-east1

# Deploy prod (binds Neon production secrets)
./infra/deploy-cloud-run.sh prod counter-app-202612 counter-app-202612 atolopko@gmail.com us-east1
```

### Rotating Neon Secrets in GCP Secret Manager
Cloud Run reads these 4 secrets via `327148059325-compute@developer.gserviceaccount.com` (`roles/secretmanager.secretAccessor`):
- `counter-app-db-url-dev` (Neon `dev` pooled)
- `counter-app-db-url-unpooled-dev` (Neon `dev` direct)
- `counter-app-db-url-prod` (Neon `production` pooled)
- `counter-app-db-url-unpooled-prod` (Neon `production` direct)

To rotate secrets after changing a Neon password:
```bash
export PATH="/opt/homebrew/share/google-cloud-sdk/bin:$PATH"
neon connection-string dev --pooled | tr -d '\n' | gcloud secrets versions add counter-app-db-url-dev --data-file=- --project=counter-app-202612
neon connection-string dev          | tr -d '\n' | gcloud secrets versions add counter-app-db-url-unpooled-dev --data-file=- --project=counter-app-202612

# For production:
neon connection-string production --pooled | tr -d '\n' | gcloud secrets versions add counter-app-db-url-prod --data-file=- --project=counter-app-202612
neon connection-string production          | tr -d '\n' | gcloud secrets versions add counter-app-db-url-unpooled-prod --data-file=- --project=counter-app-202612
```

---

## 6. Observability: Logs & Request Metrics

### Structured Request Logs (Google Cloud Logging)
Every HTTP request emits a single structured JSON log line (`severity`, `service: "counter-app-api"`, `env`, `logType: "http_request"`, `method`, `route`, `statusCode`, `durationMs`, `userId`, `userEmail`, `requestId`, `httpRequest`).

```bash
export PATH="/opt/homebrew/share/google-cloud-sdk/bin:$PATH"

# Tail recent structured HTTP request logs for dev or prod
gcloud logging read \
  'resource.type="cloud_run_revision" AND jsonPayload.service="counter-app-api" AND jsonPayload.env="dev" AND jsonPayload.logType="http_request"' \
  --project=counter-app-202612 \
  --limit=25 \
  --format="table(timestamp,jsonPayload.method,jsonPayload.route,jsonPayload.statusCode,jsonPayload.durationMs,jsonPayload.userEmail)"
```

### Durable Request Metrics (Google Cloud Monitoring)
Provisioned via [infra/setup-observability.sh](./infra/setup-observability.sh) (survives Cloud Run scale-to-zero):
- **`logging.googleapis.com/user/counter_app_request_count`** — Request count labeled by `env`, `method`, `route`, `status_code`.
- **`logging.googleapis.com/user/counter_app_request_latency_ms`** — Latency distribution (ms) labeled by `env`, `method`, `route` (graph p50 / p95 / p99 in Cloud Monitoring Metrics Explorer).

To re-apply or update metric definitions:
```bash
./infra/setup-observability.sh counter-app-202612
```

---

## 7. Managing Authorized Users (Invite-Only Google Sign-In + Per-User Isolation)

Count It! is **invite-only** and **strictly per-user isolated**:
- **Invite-Only Allowlist**: Every user signs in with their Google account via Firebase Auth, and the backend verifies that their verified Google email exists in the PostgreSQL `users` table with `is_active = TRUE`. Uninvited accounts receive `403 ACCESS_DENIED`.
- **Strict Per-User Isolation**: Every counter, event log, export, and import is scoped by `WHERE user_id = request.user.id`. Users can never read or modify another user's counters or history—even an admin cannot access another user's private counters via the standard counter endpoints.
- **Admin Role (`is_admin`)**: Only users with `is_admin = TRUE` can call `GET/POST/PATCH /api/v1/users` to manage the allowlist (non-admins receive `403 ADMIN_REQUIRED`).
- **Initial Admin Bootstrap**: On startup, the API ensures `INITIAL_ADMIN_EMAIL` (`atolopko@gmail.com`) exists in `users` with `is_admin = TRUE, is_active = TRUE`.
- **Per-Environment Allowlists**: `dev` and `prod` use separate Neon PostgreSQL branches, so inviting a user in `prod` does not automatically add them to `dev` (and vice versa).

### Option A: Invite or Disable Users via the REST API (`curl`)
```bash
# List current allowlisted users (admin only)
curl -H "Authorization: Bearer $FIREBASE_ID_TOKEN" \
  https://counter-app-api-prod-vvcbu74mca-ue.a.run.app/api/v1/users

# Invite a new Google account (email is normalized to lowercase)
curl -X POST https://counter-app-api-prod-vvcbu74mca-ue.a.run.app/api/v1/users \
  -H "Authorization: Bearer $FIREBASE_ID_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"email": "friend@gmail.com", "displayName": "Alex", "isAdmin": false}'

# Revoke access (set isActive to false; preserves historical data)
curl -X PATCH https://counter-app-api-prod-vvcbu74mca-ue.a.run.app/api/v1/users/<USER_UUID> \
  -H "Authorization: Bearer $FIREBASE_ID_TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"isActive": false}'
```
*(Obtain `$FIREBASE_ID_TOKEN` via `npm run auth:token` as shown in §4. For local `AUTH_MODE=dev`, replace `-H "Authorization: Bearer $FIREBASE_ID_TOKEN"` with `-H "X-Dev-User-Email: atolopko@gmail.com"` and use `http://localhost:8080`.)*

### Option B: Add or Disable Users Directly in Neon PostgreSQL (`psql`)
```bash
# Add (or re-enable) a user on Neon production (swap 'production' for 'dev' if needed)
psql "$(neon connection-string production)" -c \
  "INSERT INTO users (email, display_name, is_admin, is_active)
   VALUES (LOWER('friend@gmail.com'), 'Alex', FALSE, TRUE)
   ON CONFLICT (email) DO UPDATE SET display_name = EXCLUDED.display_name, is_active = TRUE;"

# Disable a user
psql "$(neon connection-string production)" -c \
  "UPDATE users SET is_active = FALSE WHERE LOWER(email) = LOWER('friend@gmail.com');"
```

---

## 8. Native Android App (`apps/android`)

Built in native **Kotlin + Jetpack Compose (Material 3)** with **Vico** trend charts and **Android Credential Manager + Firebase Auth**, backed directly by the cloud REST API.

### Build & Run Unit Tests
```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
export ANDROID_HOME="$HOME/Library/Android/sdk"
cd apps/android

# Run JVM unit tests, assemble debug APK, and verify instrumented test compilation
./gradlew testDebugUnitTest assembleDebug compileDebugAndroidTestKotlin
```
Built debug APK path: `apps/android/app/build/outputs/apk/debug/app-debug.apk`.

### Run Locally on Android Emulator (`10.0.2.2:8080`)
```bash
# Terminal 1: Start local API (listens on 0.0.0.0:8080 -> reachable from emulator at http://10.0.2.2:8080)
FORCE_PGLITE=true INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run dev:api

# Terminal 2: Boot emulator, install APK, and launch
export PATH="$HOME/.local/bin:$HOME/Library/Android/sdk/platform-tools:$PATH"
adb install -r apps/android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.counterapp/.MainActivity
```
Then open **Hidden Dev Mode** (see below), choose **Local** (`http://10.0.2.2:8080`), verify the dev email (`atolopko@gmail.com`), and tap **Save**.

### Install on a Physical Android Device

1. **Build the debug APK** (gitignored; must be built locally first):
   ```bash
   export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
   export ANDROID_HOME="$HOME/Library/Android/sdk"
   (cd apps/android && ./gradlew assembleDebug)
   ```
2. **Enable Developer Options on your phone** (one-time):
   - Open **Settings → About phone** (on Samsung: **About phone → Software information**).
   - Tap **Build number** **7 times** and enter your PIN/passcode.
3. **Install the APK** via **USB**, **Wireless ADB**, or **Direct Sideload**:

**Option A — USB Cable**
```bash
export PATH="$HOME/Library/Android/sdk/platform-tools:$PATH"
adb devices
adb install -r apps/android/app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.counterapp/.MainActivity
```

**Option B — Wi-Fi (Android 11+ Wireless Debugging, No Cable)**
1. Connect your Mac and phone to the same Wi-Fi network.
2. Enable **Developer options → Wireless debugging**, tap **Pair device with pairing code**, then run:
   ```bash
   export PATH="$HOME/Library/Android/sdk/platform-tools:$PATH"
   adb pair <PHONE_IP>:<PAIRING_PORT>
   adb connect <PHONE_IP>:<CONNECT_PORT>
   adb install -r apps/android/app/build/outputs/apk/debug/app-debug.apk
   adb shell am start -n com.example.counterapp/.MainActivity
   ```

**Option C — Direct APK Sideload (No ADB)**
Copy `apps/android/app/build/outputs/apk/debug/app-debug.apk` to your phone (e.g., via Google Drive), tap it, and allow **Install unknown apps** when prompted.

#### Connect a Physical Phone to a Local Server (`adb reverse`)
`10.0.2.2` only works on the Android Emulator, and `apps/android/app/src/main/res/xml/network_security_config.xml` only permits cleartext HTTP to `10.0.2.2`, `localhost`, and `127.0.0.1` (all other hosts require HTTPS).
1. Start the local API:
   ```bash
   FORCE_PGLITE=true INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run dev:api
   ```
2. Forward port `8080` over USB:
   ```bash
   export PATH="$HOME/Library/Android/sdk/platform-tools:$PATH"
   adb -d reverse tcp:8080 tcp:8080
   ```
3. In the app, open **Hidden Dev Mode** (long-press `"Count It!"`), select **Local**, set the Server URL to `http://127.0.0.1:8080`, and tap **Save**.

### Hidden Dev Mode (Zero Visible Dev UI by Default)
- **Production Default**: Fresh installs and normal users connect directly to **Cloud Run PROD** (`https://counter-app-api-prod-vvcbu74mca-ue.a.run.app`) using native Firebase Google Sign-In, with **no visible developer buttons or server pickers** anywhere in the UI.
- **How to Open**: **Long-press the `"Count It!"` title** in the top app bar (or the `"Count It!"` header on the Sign-In screen) to open the **Developer Mode / Server Settings** dialog.
- **Switch Environments**: Pick between **Cloud PROD**, **Cloud DEV** (`https://counter-app-api-dev-vvcbu74mca-ue.a.run.app`), and **Local** (`http://10.0.2.2:8080` or `http://127.0.0.1:8080` with `X-Dev-User-Email`), persisted in `counterapp_server_prefs`.
- **Visual Guardrail**: Whenever any non-production server or `DEV` auth mode is active, a colored **DEV MODE** banner is pinned at the top of the app showing the active target so you never mistake `dev`/`local` data for `prod`.

### Release APK Signing & Distribution Workflow

Release builds are signed via `apps/android/app/build.gradle.kts`, which reads signing credentials from environment variables (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`) first and falls back to the gitignored `apps/android/keystore.properties` file (see [apps/android/keystore.properties.example](./apps/android/keystore.properties.example)). When neither is configured (or the keystore file does not exist), `assembleRelease` produces an unsigned APK so CI/unit-test jobs without secrets still succeed. Release builds enforce HTTPS-only traffic (`src/main/res/xml/network_security_config.xml`), while debug builds allow cleartext HTTP to `10.0.2.2`, `localhost`, and `127.0.0.1` (`src/debug/res/xml/network_security_config.xml`).

#### One-Time Setup (Per Release Machine)
1. **Generate the release keystore** outside the repository (and back up both the `.jks` file and `apps/android/keystore.properties` in **1Password** — losing them prevents in-place upgrades):
   ```bash
   keytool -genkeypair -v \
     -keystore ~/.android/countit-release.jks \
     -alias countit \
     -keyalg RSA -keysize 2048 -validity 10000
   ```
2. **Create `apps/android/keystore.properties`** (gitignored):
   ```bash
   cp apps/android/keystore.properties.example apps/android/keystore.properties
   # Edit apps/android/keystore.properties with the absolute path to countit-release.jks and its passwords
   ```
3. **Register the release certificate SHA-1 and SHA-256 with Firebase** (required for Google Sign-In on Firebase Android App `1:327148059325:android:939533460b0fb2d70fd5d4`), then refresh `google-services.json`:
   ```bash
   keytool -list -v -keystore ~/.android/countit-release.jks -alias countit | grep -E "SHA1:|SHA256:"
   firebase apps:android:sha:create 1:327148059325:android:939533460b0fb2d70fd5d4 <RELEASE_SHA1> --project counter-app-202612
   firebase apps:android:sha:create 1:327148059325:android:939533460b0fb2d70fd5d4 <RELEASE_SHA256> --project counter-app-202612
   firebase apps:sdkconfig android 1:327148059325:android:939533460b0fb2d70fd5d4 --project counter-app-202612 -o /tmp/google-services.json && mv /tmp/google-services.json apps/android/app/google-services.json
   ```

#### Per-Release Checklist
1. **Bump shared version** (`X.Y.Z`) in lockstep across `apps/android/app/build.gradle.kts` (`versionName` + increment `versionCode`) and `apps/web/package.json` (`version`).
2. **Build and verify the signed release APK**:
   ```bash
   export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
   export ANDROID_HOME="$HOME/Library/Android/sdk"
   (cd apps/android && ./gradlew testDebugUnitTest assembleRelease)

   # Verify APK signature
   APKSIGNER="$(ls "$ANDROID_HOME"/build-tools/*/apksigner | tail -n 1)"
   "$APKSIGNER" verify --print-certs apps/android/app/build/outputs/apk/release/app-release.apk
   ```
3. **Upload to Google Drive (`My Drive/CountIt!`)** as a versioned filename (`CountIt-vX.Y.Z.apk`) for sideloading/distribution (for example, via `gdrive mutate upload`).
4. **Tag the release** (`git tag -a vX.Y.Z -m "Count It! vX.Y.Z"`) together with the matching Web/API release.

> **Debug → Release Upgrade Note**: Switching an existing device from a debug APK to the signed release APK requires a **one-time uninstall** first (`adb uninstall com.example.counterapp`) because the signing keys differ. Subsequent release APKs signed with the same keystore upgrade in place.

### Signing Keystore & Legacy v1.0 Migration Note
- **Signing Keystore & SHA-1 Requirement**:
  - Android requires an in-place upgrade (`adb install -r`) to be signed with the **same keystore** as the installed app (otherwise Android rejects the update with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`).
  - Firebase Google Sign-In validates the signing certificate SHA-1 registered on Firebase Android App `1:327148059325:android:939533460b0fb2d70fd5d4`. The local debug keystore SHA-1 (`86:A1:CC:EC:95:DC:A0:F8:DC:5B:8C:70:72:3D:67:67:85:94:E9:42`) is already registered. If building on a new machine or with a release keystore, register its SHA-1 and refresh `apps/android/app/google-services.json`:
    ```bash
    keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android
    firebase apps:android:sha:create 1:327148059325:android:939533460b0fb2d70fd5d4 <SHA1> --project counter-app-202612
    ```
- **Legacy v1.0 Room Migration History**: Release `v2.0.0` served as the one-time migration bridge from the legacy `v1.0` local Room SQLite database (`counter_database`) to Cloud PostgreSQL. That bridge code has since been removed; current builds clean up any orphaned `counter_database` file and legacy migration preferences on startup.

---

## 9. Web Application (`apps/web`) — Local Dev & Firebase Hosting

The React 19 + Vite + Tailwind CSS v4 (Material 3) web client (`@counter-app/web`) shares Zod schemas and TypeScript DTOs from `@counter-app/shared` and supports both local dev mode and same-origin Firebase Hosting in `dev` and `prod`. Its Counter Logs view includes responsive SVG History graphs (`Added` bar chart anchored at `minY = 0`, `Total` line/area chart anchored at `minY = openingCount`, and goal threshold lines/pills/legend) matching Android `v2.1`.

### Local Development
```bash
# Terminal 1: Start local API (offline PGlite or Neon dev)
FORCE_PGLITE=true INITIAL_ADMIN_EMAIL=atolopko@gmail.com npm run dev:api

# Terminal 2: Start Vite dev server at http://localhost:5173 with Dev Email quick sign-in
VITE_AUTH_MODE=dev VITE_APP_ENV=local npm run dev:web
```

To test the local Vite app against the **live Cloud Run `dev` API** with real Firebase Google Sign-In (requires `http://localhost:5173` / `localhost` in Firebase Authorized Domains):
```bash
VITE_DEV_PROXY_TARGET=https://counter-app-api-dev-vvcbu74mca-ue.a.run.app VITE_APP_ENV=dev npm run dev:web
```

### Firebase Hosting Deployment (`dev` & `prod`)
Root `firebase.json` and `.firebaserc` configure two hosting targets (`dev` → `counter-app-202612-dev`, `prod` → `counter-app-202612`), rewriting `/api/**` and `/health` to `counter-app-api-dev` / `counter-app-api-prod` in `us-east1`:

```bash
# Deploy to DEV (https://counter-app-202612-dev.web.app)
VITE_APP_ENV=dev \
VITE_APP_GIT_BRANCH="$(git rev-parse --abbrev-ref HEAD)" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/shared && \
VITE_APP_ENV=dev \
VITE_APP_GIT_BRANCH="$(git rev-parse --abbrev-ref HEAD)" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/web && \
firebase deploy --only hosting:dev

# Deploy to PROD (https://counter-app-202612.web.app)
VITE_APP_ENV=prod \
VITE_APP_GIT_BRANCH="v2.2" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/shared && \
VITE_APP_ENV=prod \
VITE_APP_GIT_BRANCH="v2.2" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/web && \
firebase deploy --only hosting:prod
```

> **Authorized Domains Note**: Firebase Google Sign-In requires every hosting origin (`counter-app-202612-dev.web.app`, `counter-app-202612-dev.firebaseapp.com`, `counter-app-202612.web.app`, `counter-app-202612.firebaseapp.com`, and `localhost`) to be listed under **Firebase Console → Authentication → Settings → Authorized domains**.

---

## 10. Documentation & Key Source Paths
- Technical Specification: [docs/tech_spec.md](./docs/tech_spec.md)
- Web App Technical Specification: [docs/web_app_tech_spec.md](./docs/web_app_tech_spec.md)
- Neon Branch Policy: [neon.ts](./neon.ts)
- Shared DTO & Zod validation package: `packages/shared/src/index.ts`
- API source & SQL migrations: `apps/api/src/` · `apps/api/sql/`
- Web App source: `apps/web/src/`
- Infrastructure scripts: `infra/deploy-cloud-run.sh` · `infra/setup-observability.sh` · `infra/db-dump.sh` · `infra/db-restore.sh`
- Android App source: `apps/android/app/src/main/kotlin/com/example/counterapp/`
