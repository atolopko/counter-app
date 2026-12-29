# Technical Specification & Implementation Plan: Count It! v2.0 Web App (`@counter-app/web`)

> [!NOTE]
> **Reference Documents & Verified Baseline**: Built on [docs/tech_spec.md](./tech_spec.md) and [README.md](../README.md), and **fully reconciled against the completed `origin/v2.1` implementation** (Release PR #34, covering Issues **#20, #21, #22, #23, #24, #25, and #27**).
> **Audience**: Engineered to be fed directly into `/orchestrate-issues` for autonomous implementation by smaller coding models (**Hydrogen**). Every file path, dependency version, API route, query parameter, color hex, date-bucketing formula, React Query cache key, and issue boundary is verified directly against `origin/v2.1` code.

---

## 1. Executive Summary, Goals & Scope

Count It! provides a cloud-synced **Fastify 5 + Neon PostgreSQL 16 REST API** (`apps/api`), a **shared Zod/TypeScript contract package** (`packages/shared`), and a **native Kotlin Jetpack Compose Android app** (`apps/android`). This specification defines the sibling **React 19 + Vite 6 + Tailwind CSS v4 Web App** (`apps/web`) hosted on **Firebase Hosting** (`dev` and `prod` targets) using the exact same frontend stack and deployment conventions as `homestock/apps/web`.

### 1.1 In Scope (v2.0 Web App — 100% Aligned with `v2.1`)
1. **Android `v2.1` UI & Behavioral Parity (Home Screen — #20, #24, #27)**:
   - Single-column responsive counter card layout (`max-w-2xl mx-auto`) closely matching `apps/android` (`HomeScreen.kt`), styled with Count It!'s Material 3 Purple palette (`#6750A4` light / `#D0BCFF` dark) and automatic system dark mode (`prefers-color-scheme: dark`).
   - Expandable/collapsible counter cards persisted to cloud (`isExpanded`), collapsed inline quick-increment (`+<N>`), expanded hero total + `"Today: <addedToday>"`, rolling/popping count animation, and **Undo** confirmation dialog showing the exact last entry amount and timestamp.
   - **Decoupled Step & `"+ <N>"` Main Increment Button (`v2.1` #20)**:
     - Main increment button displays **`"+ <N>"`** (space after `+`, where `N = counter.lastIncrementAmount`), making the increment amount explicit.
     - Left-side **Step Control** (`45% / 55%` split with main button) edits persisted **`counter.incrementStep`** (`S`, default `1`, `CHECK > 0`). Tapping Step `+` / `-` adjusts `N` by `±S` (clamped `>= 1`) and persists both `lastIncrementAmount` and `incrementStep` cleanly; editing the Step input allows clearing to `""` cleanly (disabling `-`/`+` while blank, committing on blur/Enter, and restoring last persisted `S` if left blank).
   - **Optional Per-Counter Goals (`v2.1` #24)**:
     - Optional **Daily**, **Weekly**, **Monthly**, and **Yearly** positive-integer goals configurable (and clearable via explicit `null`) in the Add/Edit Counter modal.
     - When one or more goals are configured, the expanded counter card renders `GoalProgressSection`: for each configured goal, `<Label>: <percent>%` (bold, stable `GoalColors`), `<added> / <goal>` right-aligned, and a `6px` rounded progress bar over a `20%` tinted track. Hidden completely when no goals are configured.
   - **Optimistic Increments, Durable Local Outbox & Sync Status Icon (`v2.1` #27)**:
     - Tapping increment updates `currentCount`, period totals (`addedToday`/`addedThisWeek`/`addedThisMonth`/`addedThisYear`), goal progress bars, and `latestLog` **immediately** with zero wait on cold Neon Postgres scale-to-zero.
     - Writes each pending increment to a `(origin, userEmail)`-scoped `localStorage` outbox before dispatching `POST /api/v1/counters/:id/increment` with captured `timestampMs` and `Idempotency-Key: clientEventId`, draining FIFO with retry backoff, refresh overlay, undo/delete/logs-navigation coordination, and a TopBar **Sync Status Icon** (`CloudCheck` / `CloudUpload` / `CloudOff`) with click-to-inspect dialog & `"Retry now"`.
   - Counter creation, editing, and **typed-name permanent deletion** confirmation modal.
   - Floating Action Button (`+`) menu for **New Counter**, **Import JSON Backup**, and **Export JSON Backup**.
2. **Grouped Counter Logs, Time Window Navigation & Day-View Per-Event Editability (`v2.1` #21, #22 — No Graphing)**:
   - Dedicated Counter Logs view (`GET /api/v1/counters/:id/logs`, full counter history filtered & grouped client-side matching `HistoryBucketing.kt`) with back navigation (synced with browser history), counter title + current total summary, and refresh button.
   - **5 Bounded Time Range Selectors** (no `"All"`): **`Day`**, **`Week`**, **`4W`**, **`Qtr`**, **`Year`**.
   - **Time Window Scroll Navigation (`< Label >`)**: Page backward/forward by the active range's interval in local time; right arrow `>` disabled on the current window; switching range resets offset to `0`.
   - **Range-Appropriate Log Grouping in Local Timezone** (exact port of `HistoryBucketing.kt`):
     - **`Day`**: individual events inside `[startMs, endExclusiveMs)` newest-first, displaying `HH:mm` local time + **Edit & Delete controls enabled**.
     - **`Week`**: non-empty local calendar day buckets (`EEE, MMM d`), read-only, showing `+<delta> (<closingCount>)` and `"1 entry"` / `"<N> entries"`.
     - **`4W`** & **`Qtr`**: non-empty **7-day buckets** walked backward from `window.endDate` (`MMM d – MMM d`), read-only.
     - **`Year`**: non-empty local calendar month buckets (`MMM yyyy`), read-only.
   - **Per-Event Edit & Delete (`Day` View Only)**:
     - Edit modal (`PATCH /api/v1/counters/:id/logs/:logId`) for integer `amountChanged` and local date/time (`timestampMs`), plus inline two-step delete.
     - Delete confirmation (`DELETE /api/v1/counters/:id/logs/:logId`) recalculates `resultingCount` across all logs and updates `currentCount` transactionally on the server, immediately refreshing both logs and home cache.
3. **Lossless JSON Import & Export**:
   - Export (`GET /api/v1/export/json`): preview formatted `schemaVersion: 1` JSON (preserving `incrementStep` and goal fields), one-click **Copy**, and **Download `.json`**.
   - Import (`POST /api/v1/import/json`): paste JSON or pick a `.json` file, validate client-side against `LosslessExportPayloadSchema` from `@counter-app/shared` (compatible with both `v2.0.0` and `v2.1` backups), submit, and display a per-counter import summary modal.
4. **Authentication & Session Security**:
   - Firebase Google Sign-In (`signInWithPopup` + `onAuthStateChanged` against Firebase project `counter-app-202612`) attaching `Authorization: Bearer <idToken>`.
   - Local developer auth mode (`VITE_AUTH_MODE=dev`) attaching `X-Dev-User-Email` synchronously at boot so local PGlite/Neon testing requires zero OAuth setup.
   - Allowlist verification via `GET /api/v1/me`, clear error recovery (`403 ACCESS_DENIED`, `403 EMAIL_NOT_VERIFIED`, network failure), and non-prod environment banner.
5. **Admin-Only Allowlist Manager**:
   - Accessible from the Account Menu **only** when `me.user.isAdmin === true`.
   - Lists allowlisted users (`GET /api/v1/users`), invites new Google accounts (`POST /api/v1/users`), and edits display name, admin flag, or active status (`PATCH /api/v1/users/:userId`).
6. **Firebase Hosting & Workspace Integration**:
   - Root `firebase.json` and `.firebaserc` configuring `prod` (`counter-app-202612.web.app`) and `dev` (`counter-app-202612-dev.web.app`) hosting targets rewriting `/api/**` and `/health` to Cloud Run (`counter-app-api-prod` / `counter-app-api-dev` in `us-east1`).
   - Root `package.json` scripts (`dev:web`, `build`, `test`, `test:web`, `typecheck`), build version stamping (`__APP_VERSION__`), and static web icons/manifest (`apps/web/public/`).

### 1.2 Explicitly Out of Scope (v2.0 Web App)
- **All graphing / charting features (`v2.1` #23 & graph goal lines in #24)**: Do **not** install `recharts` or any charting library, and do **not** render the delta/cumulative chart or horizontal goal reference lines on the web Counter Logs page. Graphing will be designed and added for web in a subsequent milestone (reusing the exact same `historyWindow.ts` ranges, `< Label >` window state, and buckets defined here!).
- **Legacy lossy text import/export**: Dropped in PR #19 (`088f07d`); `/api/v1/export/text` and `/api/v1/import/text` do not exist on `apps/api`. Only lossless JSON (`schemaVersion: 1`) is supported.
- **Legacy Room SQLite migration**: Removed across Android, API, and shared contracts in `v2.1` PR #26 (`#25`); `/api/v1/migrations/import` and `legacyRoomId` no longer exist.
- **Android Hidden Dev Mode runtime server switcher**: Web switches environments via build/deploy targets (`dev` vs `prod` Firebase Hosting) or Vite env vars (`VITE_AUTH_MODE`, `VITE_DEV_PROXY_TARGET`, `VITE_API_BASE_URL`).
- **Counter drag-and-drop reordering (`sortOrder`)**, **PWA Service Worker background sync**, and **backend API / schema changes** (`apps/api` and `packages/shared` require **zero** modifications once `v2.1` PR #34 merges to `main`).

---

## 2. System Architecture & Hosting Topology

```mermaid
flowchart LR
  subgraph Browser["User Browser (Desktop & Mobile Web)"]
    SPA["Count It! Web SPA\n(@counter-app/web · React 19 + Vite 6)"]
    OUTBOX[("localStorage Outbox\nScoped Pending Increments")]
    FBSDK["Firebase JS SDK v11\n(Google Sign-In Popup)"]
  end

  subgraph Firebase["Firebase (Project: counter-app-202612)"]
    FAUTH["Firebase Authentication\n(Google Provider)"]
    FH_PROD["Firebase Hosting: prod\ncounter-app-202612.web.app"]
    FH_DEV["Firebase Hosting: dev\ncounter-app-202612-dev.web.app"]
  end

  subgraph GCP["Google Cloud Run (us-east1)"]
    CR_PROD["counter-app-api-prod\nFastify 5 + TS"]
    CR_DEV["counter-app-api-dev\nFastify 5 + TS"]
  end

  subgraph Neon["Neon PostgreSQL 16 (dry-mouse-39911182)"]
    DB_PROD[("production branch")]
    DB_DEV[("dev branch")]
  end

  SPA <--> OUTBOX
  SPA -->|"Static SPA assets"| FH_PROD
  SPA -.->|"Dev preview"| FH_DEV
  SPA --> FBSDK -->|"Sign-in + ID Token (JWT)"| FAUTH
  FH_PROD -->|"/api/** & /health rewrite (same-origin)"| CR_PROD
  FH_DEV -->|"/api/** & /health rewrite (same-origin)"| CR_DEV
  CR_PROD -->|"verifyIdToken + allowlist"| FAUTH
  CR_PROD --> DB_PROD
  CR_DEV --> DB_DEV
```

### 2.1 Same-Origin API Routing (Zero CORS Overhead in Cloud)
- **Production & Cloud Dev**: `VITE_API_BASE_URL` is left empty (`""`). Every `fetch('/api/v1/...')` hits the same Firebase Hosting origin (`https://counter-app-202612.web.app` or `https://counter-app-202612-dev.web.app`), and Firebase Hosting transparently proxies `/api/**` and `/health` to Cloud Run (`counter-app-api-prod` or `counter-app-api-dev` in `us-east1`).
- **Local Development**: `VITE_API_BASE_URL` is left empty (`""`). Vite's dev server on `http://localhost:5173` proxies `/api` and `/health` to `VITE_DEV_PROXY_TARGET` (default `http://localhost:8080`, or `https://counter-app-api-dev-vvcbu74mca-ue.a.run.app` when testing live Google Sign-In locally).

### 2.2 Live Service & Environment Directory

| Environment | Web URL | API Target | Auth Mode |
| :--- | :--- | :--- | :--- |
| **`local` (offline)** | `http://localhost:5173` | Vite proxy → `http://localhost:8080` (PGlite / Neon `dev`) | `VITE_AUTH_MODE=dev` (`X-Dev-User-Email`) |
| **`local` → cloud `dev`** | `http://localhost:5173` | Vite proxy → `https://counter-app-api-dev-vvcbu74mca-ue.a.run.app` | `VITE_AUTH_MODE=firebase` |
| **`dev` (hosted)** | `https://counter-app-202612-dev.web.app` | Firebase rewrite → `counter-app-api-dev` (`us-east1`) | `VITE_AUTH_MODE=firebase` |
| **`prod` (hosted)** | `https://counter-app-202612.web.app` | Firebase rewrite → `counter-app-api-prod` (`us-east1`) | `VITE_AUTH_MODE=firebase` |

---

## 3. Tech Stack, Tooling & Package Configuration

The web package mirrors `/Users/atolopko/.gemini/antigravity/scratch/homestock/apps/web` identically, excluding `recharts`.

### 3.1 `apps/web/package.json`

```json
{
  "name": "@counter-app/web",
  "version": "0.1.0",
  "private": true,
  "type": "module",
  "scripts": {
    "dev": "vite --port 5173",
    "build": "tsc -b && vite build",
    "preview": "vite preview --port 4173",
    "typecheck": "tsc -p tsconfig.json --noEmit",
    "test": "vitest run"
  },
  "dependencies": {
    "@counter-app/shared": "*",
    "@tanstack/react-query": "^5.66.0",
    "firebase": "^11.4.0",
    "lucide-react": "^0.475.0",
    "react": "^19.0.0",
    "react-dom": "^19.0.0"
  },
  "devDependencies": {
    "@tailwindcss/vite": "^4.0.9",
    "@types/react": "^19.0.10",
    "@types/react-dom": "^19.0.4",
    "@vitejs/plugin-react": "^4.3.4",
    "tailwindcss": "^4.0.9",
    "typescript": "^5.7.3",
    "vite": "^6.2.0",
    "vitest": "^3.0.7"
  }
}
```

> [!IMPORTANT]
> **Workspace Build Order**: `@counter-app/shared` exports compiled ESM from `./dist/index.js` (`packages/shared/package.json`). Always build `@counter-app/shared` before `@counter-app/web` (`npm run build --workspace=@counter-app/shared && npm run build --workspace=@counter-app/web`). Update root `package.json` scripts accordingly (see §3.7).

### 3.2 `apps/web/tsconfig.json`

```json
{
  "compilerOptions": {
    "target": "ES2022",
    "useDefineForClassFields": true,
    "lib": ["ES2022", "DOM", "DOM.Iterable"],
    "module": "ESNext",
    "skipLibCheck": true,
    "moduleResolution": "bundler",
    "allowImportingTsExtensions": true,
    "isolatedModules": true,
    "moduleDetection": "force",
    "noEmit": true,
    "jsx": "react-jsx",
    "strict": true
  },
  "include": ["src"]
}
```

### 3.3 `apps/web/vite.config.ts`

```ts
import { execSync } from 'node:child_process';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';
import { formatAppVersion } from './src/lib/version';

function runGit(cmd: string): string {
  try {
    return execSync(cmd, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'] }).trim();
  } catch {
    return '';
  }
}

const gitSha =
  process.env.VITE_APP_GIT_SHA ||
  process.env.COMMIT_SHA ||
  process.env.SHORT_SHA ||
  runGit('git rev-parse --short=8 HEAD');
const gitBranch =
  process.env.VITE_APP_GIT_BRANCH ||
  process.env.BRANCH_NAME ||
  runGit('git rev-parse --abbrev-ref HEAD');
const appVersion = formatAppVersion(gitSha, gitBranch);

export default defineConfig({
  plugins: [react(), tailwindcss()],
  define: {
    __APP_VERSION__: JSON.stringify(appVersion)
  },
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: process.env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080',
        changeOrigin: true
      },
      '/health': {
        target: process.env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080',
        changeOrigin: true
      }
    }
  }
});
```

### 3.4 `apps/web/src/vite-env.d.ts`

```ts
/// <reference types="vite/client" />

declare const __APP_VERSION__: string;
```

### 3.5 `apps/web/index.html`

```html
<!doctype html>
<html lang="en">
  <head>
    <meta charset="UTF-8" />
    <meta name="viewport" content="width=device-width, initial-scale=1.0" />
    <meta name="theme-color" content="#6750A4" />
    <title>Count It!</title>
    <link rel="icon" href="/favicon.ico" sizes="32x32" />
    <link rel="icon" href="/favicon.svg" type="image/svg+xml" />
    <link rel="apple-touch-icon" href="/apple-touch-icon.png" />
    <link rel="manifest" href="/site.webmanifest" />
  </head>
  <body class="bg-[var(--m3-bg)] text-[var(--m3-on-surface)] antialiased">
    <div id="root"></div>
    <script type="module" src="/src/main.tsx"></script>
  </body>
</html>
```

### 3.6 `apps/web/.env.example`

```dotenv
# API base URL:
# - Leave blank locally to use Vite's /api proxy -> http://localhost:8080
# - Leave blank in Firebase Hosting to use same-origin /api/** Cloud Run rewrites
VITE_API_BASE_URL=

# Auth mode: 'firebase' (Google Sign-In, default) or 'dev' (local X-Dev-User-Email quick login)
VITE_AUTH_MODE=firebase
VITE_DEV_DEFAULT_EMAIL=atolopko@gmail.com
VITE_APP_ENV=local

# Optional Firebase Web App overrides (defaults in src/lib/firebase.ts target counter-app-202612)
# VITE_FIREBASE_API_KEY=
# VITE_FIREBASE_AUTH_DOMAIN=counter-app-202612.firebaseapp.com
# VITE_FIREBASE_PROJECT_ID=counter-app-202612
# VITE_FIREBASE_STORAGE_BUCKET=counter-app-202612.firebasestorage.app
# VITE_FIREBASE_MESSAGING_SENDER_ID=327148059325
# VITE_FIREBASE_APP_ID=
```

### 3.7 Root `package.json` Script Updates
Update the existing monorepo root `package.json` to include `@counter-app/web` (preserving all existing API/DB scripts):

```json
{
  "scripts": {
    "dev:api": "npm run dev --workspace=@counter-app/api",
    "dev:web": "npm run dev --workspace=@counter-app/web",
    "build": "npm run build --workspace=@counter-app/shared && npm run build --workspace=@counter-app/api && npm run build --workspace=@counter-app/web",
    "test": "npm run test --workspace=@counter-app/api && npm run test --workspace=@counter-app/web",
    "test:api": "npm run test --workspace=@counter-app/api",
    "test:web": "npm run test --workspace=@counter-app/web",
    "test:e2e": "npm run test:e2e --workspace=@counter-app/api",
    "typecheck": "npm run typecheck --workspace=@counter-app/shared && npm run typecheck --workspace=@counter-app/api && npm run typecheck --workspace=@counter-app/web"
  }
}
```

---

## 4. Visual Design System & Android Material 3 Parity

The web app matches Count It! Android `v2.1` (`apps/android/.../ui/theme/Theme.kt`) identically — including the exact `GoalColors` constants verified from `origin/v2.1`.

### 4.1 Color Tokens & Verified `v2.1` `GoalColors` (`apps/web/src/index.css`)

```css
@import "tailwindcss";

:root {
  --m3-primary: #6750A4;
  --m3-primary-hover: #584292;
  --m3-on-primary: #FFFFFF;
  --m3-primary-container: #EADDFF;
  --m3-on-primary-container: #21005D;
  --m3-secondary: #625B71;
  --m3-tertiary: #7D5260;

  --m3-bg: #FEF7FF;
  --m3-surface: #FEF7FF;
  --m3-surface-card: #F3EDF7;
  --m3-surface-elevated: #ECE6F0;
  --m3-surface-modal: #F7F2FA;
  --m3-on-surface: #1D1B20;
  --m3-on-surface-variant: #49454F;
  --m3-outline: #79747E;
  --m3-outline-variant: #CAC4D0;

  --m3-error: #B3261E;
  --m3-error-container: #F9DEDC;
  --m3-on-error-container: #410E0B;

  /* Exact GoalColors from Android v2.1 Theme.kt (accessible on both light & dark themes) */
  --goal-daily: #0D9488;
  --goal-weekly: #1E88E5;
  --goal-monthly: #D97706;
  --goal-yearly: #A855F7;
}

@media (prefers-color-scheme: dark) {
  :root {
    --m3-primary: #D0BCFF;
    --m3-primary-hover: #DFD0FF;
    --m3-on-primary: #381E72;
    --m3-primary-container: #4F378B;
    --m3-on-primary-container: #EADDFF;
    --m3-secondary: #CCC2DC;
    --m3-tertiary: #EFB8C8;

    --m3-bg: #141218;
    --m3-surface: #141218;
    --m3-surface-card: #211F26;
    --m3-surface-elevated: #2B2930;
    --m3-surface-modal: #2B2930;
    --m3-on-surface: #E6E0E9;
    --m3-on-surface-variant: #CAC4D0;
    --m3-outline: #938F99;
    --m3-outline-variant: #49454F;

    --m3-error: #F2B8B5;
    --m3-error-container: #8C1D18;
    --m3-on-error-container: #F9DEDC;
  }
}

@layer base {
  body {
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Inter, sans-serif;
  }

  .tabular-nums {
    font-variant-numeric: tabular-nums;
  }
}

@keyframes counter-pop-up {
  0% {
    opacity: 0;
    transform: translateY(10px) scale(0.95);
  }
  55% {
    opacity: 1;
    transform: translateY(-2px) scale(1.12);
  }
  100% {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

@keyframes counter-pop-down {
  0% {
    opacity: 0;
    transform: translateY(-10px) scale(0.95);
  }
  55% {
    opacity: 1;
    transform: translateY(2px) scale(1.12);
  }
  100% {
    opacity: 1;
    transform: translateY(0) scale(1);
  }
}

.animate-counter-up {
  animation: counter-pop-up 240ms cubic-bezier(0.22, 1, 0.36, 1);
}

.animate-counter-down {
  animation: counter-pop-down 240ms cubic-bezier(0.22, 1, 0.36, 1);
}
```

### 4.2 Layout & Accessibility Rules
- **Single-Column Content Container**: `max-w-2xl mx-auto px-4` for both Home and Counter Logs screens, giving mobile browsers edge-to-edge clarity and desktop browsers clean, focused cards identical in proportion to Android.
- **Fixed-Cardinality Segmented Control vs. Vertical Lists**: Reserve segmented controls strictly for fixed small-cardinality toggles (`Day | Week | 4W | Qtr | Year` range selector on Counter Logs); use stacked vertical rows/modals for variable-length lists (counters, logs, users).
- **Modal Accessibility**: Every modal supports `Escape` to dismiss, backdrop click to dismiss (unless a mutation is in flight), visible focus rings, and `aria-label` on icon-only buttons (`Sync status`, `Refresh`, `Account`, `Undo`, `History`, `Edit`, `Delete`, `Decrease increment by step`, `Increase increment by step`, `Expand`/`Collapse`, `Previous window`, `Next window`).
- **Bottom Clearance for FAB**: Give the Home counter list `pb-24` so the bottom-right Floating Action Button never obscures the final counter card's `+ <N>` button.

---

## 5. Authentication & Session Model

### 5.1 Firebase Client (`apps/web/src/lib/firebase.ts`)
Mirror `homestock/apps/web/src/lib/firebase.ts`, targeting Firebase project `counter-app-202612`:

```ts
import { initializeApp } from 'firebase/app';
import { getAuth, GoogleAuthProvider } from 'firebase/auth';

export const FIREBASE_CONFIG = {
  apiKey: import.meta.env.VITE_FIREBASE_API_KEY || 'AIzaSyAdT7eBP2xzjo21A-dTwwLKSCvQbg0xrEk',
  authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN || 'counter-app-202612.firebaseapp.com',
  projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID || 'counter-app-202612',
  storageBucket:
    import.meta.env.VITE_FIREBASE_STORAGE_BUCKET || 'counter-app-202612.firebasestorage.app',
  messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID || '327148059325',
  appId: import.meta.env.VITE_FIREBASE_APP_ID || '' // Populated in Issue W7 after `firebase apps:create WEB`
};

export const firebaseApp = initializeApp(FIREBASE_CONFIG);
export const firebaseAuth = getAuth(firebaseApp);
export const googleProvider = new GoogleAuthProvider();
googleProvider.setCustomParameters({ prompt: 'select_account' });
```

### 5.2 `AuthContext` (`apps/web/src/context/AuthContext.tsx`)
Follow `homestock/apps/web/src/context/AuthContext.tsx` **verbatim in lifecycle semantics**:
- `mode: 'firebase' | 'dev'` derived from `import.meta.env.VITE_AUTH_MODE === 'dev' ? 'dev' : 'firebase'`.
- `DEV_EMAIL_STORAGE_KEY = 'counter_app_dev_email'`.
- **Critical race-condition safeguard**: When `mode === 'dev'`, call `setAuthHeaderProvider(...)` **synchronously during render** (not only inside `useEffect`) so initial TanStack Query requests (`GET /api/v1/me`) never fire before the auth header provider is registered.
- In `firebase` mode: subscribe to `onAuthStateChanged(firebaseAuth, (user) => { ... })`; inside the callback, register `setAuthHeaderProvider(async () => user ? { Authorization: 'Bearer ' + (await user.getIdToken()) } : {})`, then set `loading = false`.
- `logout()` clears React Query cache (`queryClient.clear()`) and calls `signOut(firebaseAuth)` (or clears `localStorage` `counter_app_dev_email` in `dev` mode).

### 5.3 Bootstrap & Allowlist Gate (`GET /api/v1/me`)
Once `isAuthenticated === true`:
1. `App.tsx` executes `useQuery({ queryKey: ['me'], queryFn: () => api.getMe(), enabled: isAuthenticated, retry: false })`.
2. While `loading || meQ.isLoading`: show centered loading state (`"Checking sign-in..."` / `"Connecting to Count It!..."`).
3. If `meQ.isError`: render `<SignInScreen apiErrorMessage={...} onSignOut={...} onDevRetry={...} />`:
   - If `err instanceof ApiError && err.code === 'ACCESS_DENIED'`: display exact server message (`Account <email> is not on the authorized allowlist.`) plus **"Sign out and switch account"**.
   - If `err instanceof ApiError && err.code === 'EMAIL_NOT_VERIFIED'`: display email verification guidance.
   - For network/5xx errors: display message + **"Retry"** + **"Sign out"**.
4. Once `meQ.isSuccess`: render the authenticated app shell (`TopBar`, optional `NonProdBanner`, active view `HomePage` or `CounterLogsPage`).

---

## 6. REST API Client & Shared Contracts (`apps/web/src/lib/api.ts`)

### 6.1 Extended Web Types (`apps/web/src/lib/types.ts`)
Verified directly against `origin/v2.1:packages/shared/src/index.ts` and `apps/api/src/routes/*.ts`:

```ts
import type {
  CounterDto,
  CounterSummaryDto,
  CreateCounterRequest,
  EventLogDto,
  IncrementCounterRequest,
  InviteUserRequest,
  LosslessExportPayload,
  UpdateCounterRequest,
  UpdateEventLogRequest,
  UpdateUserRequest,
  UserDto
} from '@counter-app/shared';

export type {
  CounterDto,
  CounterSummaryDto,
  CreateCounterRequest,
  EventLogDto,
  IncrementCounterRequest,
  InviteUserRequest,
  LosslessExportPayload,
  UpdateCounterRequest,
  UpdateEventLogRequest,
  UpdateUserRequest,
  UserDto
};

// apps/api/src/routes/users.ts returns avatarUrl (and lastSeenAt on /api/v1/users)
// in addition to the base UserDto fields in @counter-app/shared.
export interface WebUserDto extends UserDto {
  avatarUrl?: string | null;
  lastSeenAt?: string | null;
}

export interface PeriodBoundariesMs {
  dayStartMs: number;
  weekStartMs: number;
  monthStartMs: number;
  yearStartMs: number;
}

export interface MeResponse {
  user: WebUserDto;
  authMode: 'firebase' | 'dev';
}

export interface ListCountersResponse {
  counters: CounterSummaryDto[];
}

export interface IncrementCounterResponse {
  counter: CounterDto;
  log: EventLogDto;
  idempotentReplay: boolean;
}

export interface UndoCounterResponse {
  counter: CounterDto;
  undoneLog: EventLogDto | null;
}

export interface ListLogsResponse {
  logs: EventLogDto[];
}

export interface UpdateLogResponse {
  counter: CounterDto;
  log: EventLogDto;
}

export interface DeleteLogResponse {
  counter: CounterDto;
  deletedLogId: string;
}

export interface ImportJsonResponse {
  countersImported: number;
  eventsImported: number;
  counters: CounterDto[];
}

export interface ListUsersResponse {
  users: WebUserDto[];
}
```

### 6.2 Complete Endpoint Map (Verified Against `origin/v2.1`)

| Method | Client Function (`api.*`) | HTTP Route | Query / Body / Headers | Response Type |
| :--- | :--- | :--- | :--- | :--- |
| `GET` | `api.getMe()` | `/api/v1/me` | Auth header | `MeResponse` |
| `GET` | `api.listCounters(periods)` | `/api/v1/counters` | `?dayStartMs=&weekStartMs=&monthStartMs=&yearStartMs=` (local-TZ starts, §8.2) | `ListCountersResponse` |
| `POST` | `api.createCounter(body)` | `/api/v1/counters` | `{ name, lastIncrementAmount, incrementStep?, dailyGoal?, weeklyGoal?, monthlyGoal?, yearlyGoal?, isExpanded? }` | `CounterDto` (`201`) |
| `GET` | `api.getCounter(id, periods?)` | `/api/v1/counters/:id` | Optional `?dayStartMs=&weekStartMs=&monthStartMs=&yearStartMs=` | `CounterSummaryDto` |
| `PATCH` | `api.updateCounter(id, body)` | `/api/v1/counters/:id` | `{ name?, lastIncrementAmount?, incrementStep?, dailyGoal?, weeklyGoal?, monthlyGoal?, yearlyGoal?, isExpanded?, sortOrder? }` — **send explicit `null` to clear a goal, omit key to leave unchanged** | `CounterDto` |
| `DELETE` | `api.deleteCounter(id)` | `/api/v1/counters/:id` | — | `void` (`204`) |
| `POST` | `api.incrementCounter(id, body, idempotencyKey?)` | `/api/v1/counters/:id/increment` | Body `{ amount, timestampMs?, idempotencyKey?, clientEventId? }`; sets `Idempotency-Key` header (`idempotencyKey ?? crypto.randomUUID()`) | `IncrementCounterResponse` |
| `POST` | `api.undoCounter(id)` | `/api/v1/counters/:id/undo` | — | `UndoCounterResponse` |
| `GET` | `api.listCounterLogs(id)` | `/api/v1/counters/:id/logs` | No query params (returns all logs ordered `occurred_at DESC, seq DESC`; filtered/grouped client-side) | `ListLogsResponse` |
| `PATCH` | `api.updateCounterLog(id, logId, body)` | `/api/v1/counters/:id/logs/:logId` | `{ amountChanged?, timestampMs? }` | `UpdateLogResponse` |
| `DELETE` | `api.deleteCounterLog(id, logId)` | `/api/v1/counters/:id/logs/:logId` | — | `DeleteLogResponse` |
| `GET` | `api.exportJson()` | `/api/v1/export/json` | — | `LosslessExportPayload` |
| `POST` | `api.importJson(payload)` | `/api/v1/import/json` | `LosslessExportPayload` (`schemaVersion: 1`) | `ImportJsonResponse` (`201`) |
| `GET` | `api.listUsers()` | `/api/v1/users` | Admin only (`403 ADMIN_REQUIRED` otherwise) | `ListUsersResponse` |
| `POST` | `api.inviteUser(body)` | `/api/v1/users` | `{ email, displayName?, isAdmin? }` | `WebUserDto` (`201`) |
| `PATCH` | `api.updateUser(userId, body)` | `/api/v1/users/:userId` | `{ displayName?, isAdmin?, isActive? }` | `WebUserDto` |

### 6.3 Error Handling & `ApiError`
Mirror `homestock/apps/web/src/lib/api.ts`:
- `export class ApiError extends Error` with `readonly status: number`, `readonly code: string`, `readonly requestId?: string`.
- Parse `{ error: { code, message, requestId } }` envelope on non-2xx responses; fall back to `code = 'API_ERROR'` and `message = 'Request failed (<status>)'` for non-JSON responses.
- On `204 No Content`, return `undefined as T` without calling `JSON.parse`.

---

## 7. Screen-by-Screen & Component Functional Specification

### 7.1 Client-Side Routing (Zero Extra Dependencies)
Do **not** install `react-router-dom`. Implement `src/lib/route.ts` synced with `window.location.pathname` + `window.history.pushState` + `popstate` listener:
- `/` → Home view (`{ page: 'home' }`)
- `/counters/:counterId/logs` → Counter Logs view (`{ page: 'logs', counterId }`)
- Any unknown path falls back cleanly to `{ page: 'home' }`.

### 7.2 Sign-In Screen (`src/components/SignInScreen.tsx`)
- Centered card (`max-w-md w-full`) on `--m3-bg`:
  - App icon mark (`BarChart3` inside rounded `--m3-primary` container) + `"Count It!"` title + subtitle `"Cloud-synced counter & event tracker"`.
  - Error box (`--m3-error-container` / `--m3-on-error-container`) when `apiErrorMessage || error`.
  - When `mode === 'firebase'`: `"Sign in with Google"` primary button + shield note `"Restricted to allowlisted Google accounts."`
  - When `mode === 'dev'`: email input pre-filled with `VITE_DEV_DEFAULT_EMAIL || 'atolopko@gmail.com'` + `"Continue in Local Dev Mode"` submit button.
  - Recovery controls when `apiErrorMessage` is set: `"Retry"` button + `"Sign out and switch account"` button.
  - Muted monospace build stamp (`APP_VERSION`) at bottom.

### 7.3 Top App Bar, Sync Status Icon, Non-Prod Banner & Account Menu
1. **`NonProdBanner.tsx`**:
   - Pinned directly below `TopBar` whenever `mode === 'dev'` OR `(import.meta.env.VITE_APP_ENV && import.meta.env.VITE_APP_ENV !== 'prod')`.
   - Warm amber guardrail (`bg-amber-400 text-amber-950`), showing active environment (`LOCAL DEV` / `DEV`) and auth mode (`X-Dev-User-Email` vs `Firebase`).
2. **`TopBar.tsx`** (Home mode):
   - Sticky top header (`h-14`), centered `"Count It!"` title (matching Android's `CenterAlignedTopAppBar`).
   - Right action cluster (matching Android `v2.1` order):
     - **Sync Status Icon (`SyncStatusButton.tsx` — added in Issue W6)**:
       - `saved` (0 pending): `CloudCheck` (muted `--m3-on-surface-variant`, `aria-label="All changes saved"`).
       - `syncing` (flushing / pending): `CloudUpload` (tinted `--m3-primary`, subtle pulse, `aria-label="Saving changes"`).
       - `unsaved` (failed / offline): `CloudOff` (tinted `--m3-error`, `aria-label="Pending updates need retry"`).
       - Clicking opens `SyncStatusModal` showing status summary (`"All changes saved"`, `"Saving N update(s)..."`, or `"N update(s) pending locally — <lastError>"`) and a **"Retry now"** button when unsaved/pending.
     - **Refresh** icon button (`RefreshCw`, spins while fetching, disabled while loading).
     - **Account Menu** button (`AccountMenu.tsx`): avatar or initial circle → vertical dropdown showing display name, email, `Admin` badge (if `isAdmin`), optional **"Manage Users (Allowlist)"** menu item (`isAdmin === true` only), **"Sign out"**, and muted `APP_VERSION` footer.

### 7.4 Home Screen & Counter Cards (`src/pages/HomePage.tsx`, `src/components/CounterCard.tsx`)

#### States
- **Initial Loading (`isLoading && counters.length === 0`)**: Centered spinner + `"Loading counters..."`.
- **Background Refreshing (`isFetching && counters.length > 0`)**: Thin 2px primary bar at top of content area.
- **Error State (`errorMessage`)**: Dismissible `ErrorBanner` (`--m3-error-container`) with `"Retry"` and close `X` buttons.
- **Empty State (`!isLoading && counters.length === 0`)**:
  - Large `BarChart3` icon (64px, primary 60%), `"Ready to count?"`, `"Create your first counter to start tracking."`, primary `+ Create First Counter` button, secondary outlined `Import JSON Backup` button.

#### Counter Card (`CounterCard.tsx`) — Exact Android `v2.1` Parity
Material 3 filled card (`rounded-2xl bg-[var(--m3-surface-card)] px-4 py-2.5 shadow-sm border border-[var(--m3-outline-variant)]/40`):

1. **Header Row** (clicking left side toggles `isExpanded` via optimistic `PATCH /api/v1/counters/:id`):
   - **Left side**:
     - Chevron (`ChevronUp` expanded / `ChevronDown` collapsed).
     - Bold counter `name` (`text-lg font-bold truncate`).
     - When **collapsed**: `<AnimatedCounterValue prefix="Count: " count={counter.currentCount} />` in `--m3-primary` (`text-sm font-medium`).
   - **Right action cluster** (`e.stopPropagation()`):
     - When **collapsed**: compact primary pill **`+${counter.lastIncrementAmount}`** (no space after `+`, `h-9 px-3 rounded-lg font-semibold text-sm`) triggering increment.
     - **Undo** icon button (`Undo2`, `aria-label="Undo last entry"`): opens **"Undo last entry?"** modal showing exact `latestLog` signed delta and formatted local timestamp (`MMM dd, HH:mm`) before calling `onUndo()`.
     - **History / Logs** icon button (`History`, `aria-label="View logs"`): navigates to `/counters/${counter.id}/logs`.
     - **Edit** icon button (`Pencil`, `aria-label="Edit counter"`): opens `AddEditCounterModal` in Edit mode.

2. **Expanded Body** (when `counter.isExpanded === true`):
   - Centered column (`pt-2 pb-3`):
     - **Hero Count**: `<AnimatedCounterValue count={counter.currentCount} />` (`text-5xl font-bold tabular-nums text-[var(--m3-primary)]`).
     - **Added Today**: `<AnimatedCounterValue prefix="Today: " count={addedToday} />` (`text-xl font-bold tabular-nums text-[var(--m3-primary)] mt-1 mb-3`).
     - **Goal Progress Section (`GoalProgressSection.tsx` — Exact Android `v2.1` #24 Match)**:
       - Rendered **only** when at least one of `dailyGoal`, `weeklyGoal`, `monthlyGoal`, `yearlyGoal` is `> 0` (omitted completely when none are configured).
       - Stacked full-width column (`w-full space-y-1.5 mb-3`), fixed order (`Daily`, `Weekly`, `Monthly`, `Yearly`):
         - Top flex row (`justify-between items-center`):
           - Left: `<Label>: <percent>%` (`text-xs font-semibold tabular-nums`, colored with `--goal-<period>`).
           - Right: `<added> / <goal>` (`text-[11px] tabular-nums text-[var(--m3-on-surface-variant)]`).
         - Bottom progress bar: `w-full h-1.5 rounded-full overflow-hidden` with `20%`-opacity tinted track (`color-mix(in srgb, var(--goal-<period>) 20%, transparent)`) and inner fill bar width `Math.min(100, Math.max(0, (added / goal) * 100))%` in `var(--goal-<period>)`.
     - **Control Row** (`flex w-full items-center gap-2` with exact Android `v2.1` **`45% / 55%`** split: `w-[45%]` Step Control + `w-[55%]` Increment Button):
       - **Left (`w-[45%]`) — `StepControl.tsx` (`v2.1` #20)**:
         - Centered `"Step"` label (`text-xs font-medium text-[var(--m3-secondary)]`).
         - Horizontal row:
           - `-` icon button (`Minus`, `w-9 h-9`, `aria-label="Decrease increment by step"`): computes `nextAmount = adjustIncrementByStep(counter.lastIncrementAmount, parsedStep, -1)` (clamped `>= 1`) and calls `onAdjustIncrement(nextAmount, parsedStep)` (single `PATCH` updating `lastIncrementAmount` and `incrementStep` if changed). **Disabled** whenever `parsedStep === null`.
           - Editable numeric input (`inputMode="numeric"`, `w-14 text-center text-2xl font-bold tabular-nums bg-transparent focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] rounded-lg`, `aria-label="Step size"`):
             - Local `editStepText` synced from `counter.incrementStep` **only while unfocused** (`!isFocused`).
             - Filters non-digits on change (`filterDigitsOnly`), allowing `""` while typing without snapping back.
             - Commits on `blur` or `Enter`: if `parsePositiveStep(editStepText)` is valid and differs from `counter.incrementStep`, calls `onUpdateIncrementStep(parsed)`; if blank/invalid, restores `editStepText = String(counter.incrementStep)`.
           - `+` icon button (`Plus`, `w-9 h-9`, `aria-label="Increase increment by step"`): computes `nextAmount = adjustIncrementByStep(counter.lastIncrementAmount, parsedStep, +1)` and calls `onAdjustIncrement(nextAmount, parsedStep)`. **Disabled** whenever `parsedStep === null`.
       - **Right (`w-[55%]`) — Primary Increment Button (`v2.1` #20)**:
         - Full-width `h-16 rounded-xl bg-[var(--m3-primary)] hover:bg-[var(--m3-primary-hover)] text-[var(--m3-on-primary)] text-2xl sm:text-3xl font-bold tabular-nums whitespace-nowrap flex items-center justify-center shadow-sm active:scale-[0.98] transition cursor-pointer`.
         - Displays **`+ ${counter.lastIncrementAmount}`** (exact match to Android `"+ ${counter.lastIncrementAmount}"`).

3. **Floating Action Button (`FabMenu.tsx`)**:
   - Fixed bottom-right (`fixed bottom-6 right-6 z-30`), Material 3 rounded-2xl primary FAB (`w-14 h-14`) with `+` (switches to `X` when open).
   - Opens vertical floating menu above FAB with 3 items:
     - `Plus` — **New Counter** → `AddEditCounterModal` (Create mode)
     - `Upload` — **Import JSON Backup** → `ImportJsonModal`
     - `Download` — **Export JSON Backup** → `ExportJsonModal` (fetches `GET /api/v1/export/json`)

### 7.5 Add / Edit Counter & Typed-Name Delete Modals (`src/components/AddEditCounterModal.tsx`)
Matches Android `v2.1`'s `AddEditCounterDialog` (#20, #24):
- **Primary Fields**:
  - `Name` (required, trimmed non-empty, max 160 chars).
  - `Default Increment` (`lastIncrementAmount`: digits-only, positive integer `>= 1`, default `10`).
  - `Step` (`incrementStep`: digits-only, positive integer `>= 1`, default `1`).
- **Goals Section (`v2.1` #24)**:
  - Section heading `"Goals"` + 4 optional numeric inputs (`Daily Goal`, `Weekly Goal`, `Monthly Goal`, `Yearly Goal`), placeholder `"Optional"`, digits-only filter, inline error `"Must be greater than 0"` if `"0"` entered.
  - Blank = `null`. In Edit mode, explicitly send `null` on `PATCH /api/v1/counters/:id` for any cleared goal (`dailyGoal: null`, etc.).
- **Actions**: `Cancel`, `Save` (disabled while name is blank or any goal input is invalid).
- **Edit Mode Extra**: Red destructive button `Trash2` + `"Delete Counter"` → opens **Typed-Name Confirmation Modal** (`"Delete Counter?"`, `"Please type \"<initialName>\" to confirm:"`, `"Delete Permanently"` disabled until `confirmText.trim() === initialName.trim()`).

### 7.6 Counter Logs View — Ranges, `< Label >` Window Nav, History Graphs & Day-Only Editing (`src/pages/CounterLogsPage.tsx`)
Exact port of Android `v2.1` `HistoryBucketing.kt`, `HistoryViewModel.kt`, `HistoryChart.kt`, and `HistoryScreen.kt` (#21, #22, #23, #24, #31, #36, #37):

- **Top App Bar**:
  - Left: Back icon button (`ArrowLeft`, `aria-label="Back to counters"`) → navigates back to `/`.
  - Title: `counter?.name ?? 'Counter Logs'` (truncated cleanly), with compact subtitle when loaded: `Current total: <currentCount>` (`tabular-nums`).
  - Right: Refresh icon button (`RefreshCw`, refreshes counter summary and logs).
- **Sticky Filter & Window Header (`max-w-2xl mx-auto px-4 pt-3 pb-2 space-y-2.5 border-b border-[var(--m3-outline-variant)]/50`)**:
  1. **5-Range Segmented Control (`HistoryRangeSelector.tsx`)**:
     - Fixed 5 options matching Android `HistoryRange`: **`Day`** | **`Week`** | **`4W`** | **`Qtr`** | **`Year`** (NO `"All"`).
     - Default selected range on Web: **`WEEK`** (matching Android `v2.1` so the 7-day chart is immediately visible on open, while `Day` is one click left for per-event editing). Switching range resets `windowOffset = 0`.
  2. **History Graphs (`HistoryChart.tsx` & `src/lib/historyChart.ts`)**:
     - Zero-dependency responsive SVG chart with an **`Added | Total`** (`DELTA | CUMULATIVE`) segmented mode toggle.
     - **`Added` (`DELTA`)**: Rounded vertical bar chart anchored at `minY = 0` (extending below `0` only for negative deltas).
     - **`Total` (`CUMULATIVE`)**: Line + gradient area chart anchored at `minY = openingCount` (via `closingCountBefore`), with point dots when `points.length <= 16`.
     - **Goal Thresholds**: Dashed horizontal reference lines in `GoalColors` (`--goal-daily`, `--goal-weekly`, `--goal-monthly`, `--goal-yearly`) with non-overlapping right-edge label pills and a compact legend row, plus hover/focus tooltips.
  2. **Time Window Scroll Navigation Bar (`TimeWindowNav.tsx`)**:
     - Left chevron (`ChevronLeft`, `aria-label="Previous window"`), centered descriptive label (`text-sm font-semibold tabular-nums`), Right chevron (`ChevronRight`, `aria-label="Next window"`).
     - Clicking `<` decrements `windowOffset` (`offset - 1`); clicking `>` increments `windowOffset` (`Math.min(0, offset + 1)`). Right arrow `>` is **disabled** when `windowOffset === 0`.
     - Exact window math & labels (100% matching `origin/v2.1` `HistoryBucketing.kt`):

| Range (`HistoryRange`) | Button Label | Local-TZ Window Span (`stepsBack = Math.max(0, -offset)`) | Exact `< Label >` Format | Log List Grouping | Row Right Label | Edit & Delete? |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **`DAY`** | `Day` | `day = today - stepsBack` (`[day 00:00, day+1 00:00)`) | `Today · Dec 28, 2026` / `Yesterday · Dec 27, 2026` / `Sat, Dec 26, 2026` | **None** (individual events in window, newest-first) | `HH:mm` (24h local time) | **Yes** |
| **`WEEK`** | `Week` | `end = today - stepsBack*7`, `start = end - 6` | `Dec 22 – Dec 28, 2026` (cross-year: `Dec 28, 2025 – Jan 3, 2026`) | Non-empty **local day** buckets, newest-first | `EEE, MMM d` (e.g. `Mon, Dec 28`) | No |
| **`FOUR_WEEKS`** | `4W` | `end = today - stepsBack*28`, `start = end - 27` | `Dec 1 – Dec 28, 2026` | Non-empty **7-day buckets** anchored backward from `endDate`, newest-first | `MMM d – MMM d` (or `MMM d` if 1-day tail) | No |
| **`QUARTER`** | `Qtr` | `end = today - (stepsBack*3) months`, `start = today - ((stepsBack+1)*3) months + 1 day` | `Sep 29 – Dec 28, 2026` | Non-empty **7-day buckets** anchored backward from `endDate`, newest-first | `MMM d – MMM d` (or `MMM d` if 1-day tail) | No |
| **`YEAR`** | `Year` | `endMonth = thisMonth - stepsBack*12`; `start = (endMonth - 11m) day 1`; `end = stepsBack===0 ? today : endMonth last day` | `Jan – Dec 2026` (cross-year: `Feb 2025 – Jan 2026`) | Non-empty **local calendar month** buckets, newest-first | `MMM yyyy` (e.g. `Dec 2026`) | No |

- **Content Area (`max-w-2xl mx-auto`)**:
  - Loading indicator, error banner with Retry, and empty state (`"No entries for this time window."`).
  - Subtle muted helper note on grouped views (`range !== 'DAY'`): `"Switch to Day view to edit or delete individual entries."`
  - **Day View (`range === 'DAY'`) — Editable Individual Event Rows (`LogRow.tsx`)**:
    - Vertical list (`divide-y divide-[var(--m3-outline-variant)]/50`), newest-first:
    - **Left**: `+<amountChanged> (<resultingCount>)` (`-5 (15)` for negative, `0 (15)` for zero), `tabular-nums`.
    - **Right**: formatted local `HH:mm`, **Edit** button (`Pencil`), **Delete** button (`Trash2`, `--m3-error`).
  - **Grouped Views (`WEEK`, `FOUR_WEEKS`, `QUARTER`, `YEAR`) — Read-Only Aggregate Rows (`GroupedLogRow.tsx`)**:
    - Non-empty buckets (`entryCount > 0`) in reverse-chronological order:
    - **Left**: `+<delta> (<closingCount>)` headline + muted supporting line `"1 entry"` / `"<N> entries"`, `tabular-nums`.
    - **Right**: `bucket.periodLabel` (`Mon, Dec 28` / `Dec 22 – Dec 28` / `Dec 2026`), **NO Edit or Delete buttons**.

#### Per-Event Edit Modal (`EditLogModal.tsx` — Day View Only)
- Title: `"Edit Entry"`.
- Fields: `Amount Changed` (signed integer via `parseSignedInt`), `Timestamp` (`<input type="datetime-local" />` via local-TZ `toDateTimeLocalValue` / `fromDateTimeLocalValue`).
- Inline two-step `"Delete this entry"` → `"Are you sure? [No] [Yes, Delete]"` below divider.
- Row Trash icon opens `"Delete entry?"` confirmation modal (`"Are you sure you want to delete this entry? The total count will be recalculated."`).
- Save (`PATCH /api/v1/counters/:id/logs/:logId`) and Delete (`DELETE /api/v1/counters/:id/logs/:logId`) invalidate `['counter-logs', counterId]`, `['counter', counterId]`, and `['counters']`.

### 7.7 Lossless JSON Import & Export Modals (`ImportJsonModal.tsx`, `ExportJsonModal.tsx`)
1. **`ExportJsonModal.tsx`**:
   - Fetches `GET /api/v1/export/json`, previews pretty-printed `schemaVersion: 1` JSON (preserving `incrementStep` and goals) in a read-only monospace `<textarea>` (`h-56`), with **Copy** (clipboard + toast) and **Download `.json`** (`count-it-backup-YYYY-MM-DD.json`).
2. **`ImportJsonModal.tsx`**:
   - Paste JSON or pick a `.json` file (`<input type="file" accept=".json,application/json" />`), validate client-side via `LosslessExportPayloadSchema.safeParse` (`@counter-app/shared`, rejecting empty `counters`), submit `POST /api/v1/import/json`, invalidate `['counters']`, and display `ImportResultModal` (`"Imported <countersImported> counters and <eventsImported> events."` + per-counter entry counts).

### 7.8 Admin-Only Allowlist Manager Modal (`src/components/AdminUsersModal.tsx`)
Visible **only** when `me.user.isAdmin === true` (accessible from `AccountMenu`):
- Lists allowlisted users (`GET /api/v1/users`) with `displayName`, `email`, `Admin`/`Member` badge, `Active`/`Disabled` status pill, and `lastSeenAt` (or `"Never signed in"`).
- Inline rename (`PATCH /api/v1/users/:userId`), Active toggle, and Admin toggle (disabling self-deactivation and self-demotion when `u.id === currentUser.id`).
- Invite form (`POST /api/v1/users`) with email, optional display name, and `Admin` checkbox; surfaces `409 CONFLICT` cleanly via toast.

### 7.9 Optimistic Increment Outbox & Sync Coordinator (`v2.1` #27 — Issue W6)
Lightweight browser port of Android's `PendingIncrementStore.kt` + `IncrementSyncCoordinator.kt`:
- **Storage (`src/lib/pendingOutbox.ts`)**: Persists an array of `PendingIncrement` items (`clientEventId`, `scopeKey`, `counterId`, `amount`, `timestampMs`, `createdAtMs`, `retryCount`, `lastError`) in `localStorage` under key `counter_app_pending_increments_v1`.
- **Scope Isolation**: `scopeKey = `${window.location.origin}|${authMode}|${userEmail.toLowerCase()}`` so `dev` and `prod` (or different signed-in users) never flush into each other's accounts.
- **Lifecycle & Edge Cases**:
  1. **Optimistic Enqueue**: On increment click, capture `timestampMs = Date.now()` and `clientEventId = crypto.randomUUID()`, persist to `localStorage`, apply optimistic delta to `['counters']` cache immediately (`currentCount`, `addedToday`/`addedThisWeek`/`addedThisMonth`/`addedThisYear` using `computePeriodBoundaries()`, and `latestLog` with id `pending:${clientEventId}`), and trigger single-flight FIFO drain.
  2. **Idempotent Delivery**: Calls `api.incrementCounter(counterId, { amount, timestampMs, clientEventId }, clientEventId)`. On success (including `idempotentReplay: true`), removes the item from `localStorage`.
  3. **Retry & Permanent Error Handling**: Retries transient failures (network errors, `408`/`429`/`5xx`) with exponential backoff (`1s → 2s → 4s → 8s → 15s`, capped) and automatically resumes on `window` `'online'` and `'focus'` events, app mount, and manual Refresh/Retry. Permanent errors (`400`/`404`/`409`) evict the broken item, reconcile from server, and show a toast error.
  4. **Refresh Overlay**: When `GET /api/v1/counters` completes while pending items exist for `scopeKey`, overlay still-pending deltas onto the returned summaries so counts never visually jump backward.
  5. **Undo / Delete / Logs Coordination**:
     - **Undo**: If the counter has an unsent queued increment not yet in flight, cancel & remove it locally and reverse its optimistic delta; if in flight, flush first then call `POST /api/v1/counters/:id/undo`.
     - **Delete**: Drop all pending increments for `counterId` before calling `DELETE /api/v1/counters/:id`.
     - **Counter Logs Open**: Best-effort `flushScope()` before fetching `GET /api/v1/counters/:id/logs` (mirroring Android's `beforeLoadFlush`).

---

## 8. Directory Structure, Pure Logic Helpers & React Query Cache

### 8.1 Target Directory Tree (`apps/web/`)

```text
apps/web/
├── .env.example
├── index.html
├── package.json
├── tsconfig.json
├── vite.config.ts
├── public/
│   ├── apple-touch-icon.png
│   ├── favicon.ico
│   ├── favicon.svg
│   ├── icon-192.png
│   ├── icon-512.png
│   └── site.webmanifest
└── src/
    ├── main.tsx                        # QueryClientProvider + AuthProvider + ToastProvider + App
    ├── App.tsx                         # Auth gate, GET /api/v1/me bootstrap, route switcher (Home / Logs)
    ├── index.css                       # Tailwind v4 + Material 3 CSS variables + GoalColors + animations
    ├── vite-env.d.ts                   # __APP_VERSION__ global type
    ├── context/
    │   ├── AuthContext.tsx             # Firebase Google Sign-In + VITE_AUTH_MODE=dev synchronous header
    │   ├── SyncContext.tsx             # Single-flight localStorage outbox coordinator & SyncStatus (Issue W6)
    │   └── ToastContext.tsx            # Bottom-right toast stack (info / success / error)
    ├── lib/
    │   ├── adminUsers.ts               # Self-modification guardrails & email normalization helpers
    │   ├── adminUsers.test.ts          # Vitest unit tests for admin helpers
    │   ├── api.ts                      # Typed fetch client + ApiError + Idempotency-Key + period params
    │   ├── api.test.ts                 # Vitest unit tests for every API endpoint & error path
    │   ├── dateHelpers.ts              # computePeriodBoundaries(), formatLogTimestamp(), datetime-local conversion
    │   ├── dateHelpers.test.ts         # Vitest unit tests for local period starts & timestamp formatting/parsing
    │   ├── firebase.ts                 # Firebase App/Auth initialization for counter-app-202612
    │   ├── goals.ts                    # GoalColors mapping, computeGoalProgressPercent(), buildGoalProgressList(), patch diff
    │   ├── goals.test.ts               # Vitest unit tests for goal % rounding, bar fraction clamp, PATCH null diffing
    │   ├── historyWindow.ts            # Exact TS port of v2.1 HistoryBucketing.kt (5 ranges, windows, buckets, labels)
    │   ├── historyWindow.test.ts       # Vitest unit tests for all 5 ranges, 7-day buckets, DST/UTC-midnight boundaries
    │   ├── importExport.ts             # parseAndValidateImportJson(), buildBackupFilename(), summarizeImportedPayload()
    │   ├── importExport.test.ts        # Vitest unit tests for schemaVersion: 1 validation & summaries
    │   ├── pendingOutbox.ts            # Scoped localStorage outbox store, optimistic overlay & undo cancellation (W6)
    │   ├── pendingOutbox.test.ts       # Vitest unit tests for outbox persistence, scoping, overlay & FIFO drain (W6)
    │   ├── route.ts                    # parseAppRoute(pathname), buildLogsPath(counterId)
    │   ├── route.test.ts               # Vitest unit tests for path parsing
    │   ├── stepInput.ts                # filterDigitsOnly(), parsePositiveStep(), adjustIncrementByStep(), parseSignedInt()
    │   ├── stepInput.test.ts           # Vitest unit tests for decoupled step arithmetic, blank state & log amounts
    │   ├── types.ts                    # Shared DTO re-exports + Web API response types
    │   ├── version.ts                  # formatAppVersion(sha, branch) + APP_VERSION
    │   └── version.test.ts             # Vitest unit tests for version formatting
    ├── components/
    │   ├── AccountMenu.tsx             # Avatar dropdown, Admin Allowlist trigger, Sign Out, APP_VERSION
    │   ├── AddEditCounterModal.tsx     # Create/Edit counter (name, increment, step, 4 goals) + typed-name Delete
    │   ├── AdminUsersModal.tsx         # Admin-only /api/v1/users allowlist management modal
    │   ├── AnimatedCounterValue.tsx    # Directional pop/slide animation on numeric changes
    │   ├── CounterCard.tsx             # Android v2.1 counter card (collapsed + expanded + goals + '+ N' + Undo)
    │   ├── EditLogModal.tsx            # Day-view per-event amount & timestamp edit + inline two-step delete
    │   ├── ErrorBanner.tsx             # Material 3 error banner with Retry & Dismiss
    │   ├── ExportJsonModal.tsx         # Lossless JSON preview + Copy + Download .json
    │   ├── FabMenu.tsx                 # Bottom-right FAB expanding New Counter / Import / Export
    │   ├── GoalProgressSection.tsx     # Color-coded Daily/Weekly/Monthly/Yearly % + added/goal + 6px progress bars
    │   ├── GroupedLogRow.tsx           # Read-only grouped bucket row (Week / 4W / Qtr / Year)
    │   ├── HistoryRangeSelector.tsx    # 5-option segmented control (Day / Week / 4W / Qtr / Year)
    │   ├── ImportJsonModal.tsx         # JSON paste + file upload + Zod validation + ImportResultModal
    │   ├── LogRow.tsx                  # Day-view individual log entry row (HH:mm) + Delete confirmation modal
    │   ├── ModalBackdrop.tsx           # Reusable accessible modal shell (Escape + backdrop close)
    │   ├── NonProdBanner.tsx           # Amber guardrail banner for local/dev environments
    │   ├── SignInScreen.tsx            # Google Sign-In / Dev Email sign-in + allowlist error recovery
    │   ├── StepControl.tsx             # Decoupled Step label + [-] clearable step input [+]
    │   ├── SyncStatusButton.tsx        # TopBar CloudCheck/CloudUpload/CloudOff button + SyncStatusModal (W6)
    │   ├── TimeWindowNav.tsx           # '< Label >' time window pager bar (disables '>' on current window)
    │   └── TopBar.tsx                  # Sticky centered-title app bar with SyncStatus + Refresh + AccountMenu
    └── pages/
        ├── HomePage.tsx                # Counter list query, mutations, FAB, dialogs
        └── CounterLogsPage.tsx         # 5-range selector, < Label > nav, grouped/editable logs (NO graph)
```

### 8.2 Verified Pure Helper Formulas (`src/lib/`)

- **`src/lib/dateHelpers.ts`** (matches `HomeViewModel.kt` `computePeriodBoundaries`):
  - `computePeriodBoundaries(now?: Date): PeriodBoundariesMs`:
    - `dayStartMs` = `new Date(y, m, d, 0, 0, 0, 0).getTime()`
    - `weekStartMs` = `new Date(y, m, d - 6, 0, 0, 0, 0).getTime()` *(rolling 7 days including today!)*
    - `monthStartMs` = `new Date(y, m, 1, 0, 0, 0, 0).getTime()`
    - `yearStartMs` = `new Date(y, 0, 1, 0, 0, 0, 0).getTime()`
  - `formatUndoTimestamp(epochMs: number): string` → `"MMM dd, HH:mm"` in local time.
  - `formatDayLogTime(epochMs: number): string` → `"HH:mm"` (24h local time, matching Android `LogItem`).
  - `toDateTimeLocalValue(epochMs: number): string` → `"YYYY-MM-DDTHH:mm"` in local time.
  - `fromDateTimeLocalValue(value: string): number | null` → parses `"YYYY-MM-DDTHH:mm"` in local time; `null` if invalid.
- **`src/lib/stepInput.ts`** (matches `HomeViewModel.kt`):
  - `filterDigitsOnly(raw: string): string`
  - `parsePositiveStep(raw: string): number | null` → positive integer `>= 1` (`<= 2_147_483_647`), else `null`.
  - `adjustIncrementByStep(currentAmount: number, step: number, deltaSign: -1 | 1): number` → `Math.min(2_147_483_647, Math.max(1, currentAmount + deltaSign * Math.max(1, step)))`.
  - `parseSignedInt(raw: string): number | null` → signed integer for `EditLogModal`.
- **`src/lib/goals.ts`** (matches `HomeViewModel.kt` + `HomeScreen.kt`):
  - `computeGoalProgressPercent(added: number, goal: number): number` → `goal <= 0 ? 0 : Math.round((Math.max(0, added) / goal) * 100)`.
  - `computeGoalBarFraction(added: number, goal: number): number` → `goal <= 0 ? 0 : Math.min(1, Math.max(0, added / goal))`.
  - `buildGoalProgressList(summary: CounterSummaryDto)` → ordered list (`Daily`, `Weekly`, `Monthly`, `Yearly`) with `{ period, label, added, goal, percent, fraction, colorVar }`, omitting any null/unconfigured goals.
  - `parseOptionalGoalInput(raw: string)` & `buildGoalPatch(initial, next)` (emits explicit `null` when clearing a goal).
- **`src/lib/historyWindow.ts`** (exact TS port of `HistoryBucketing.kt`):
  - `type HistoryRange = 'DAY' | 'WEEK' | 'FOUR_WEEKS' | 'QUARTER' | 'YEAR'`.
  - `HISTORY_RANGE_OPTIONS`: `[{ id: 'DAY', label: 'Day' }, { id: 'WEEK', label: 'Week' }, { id: 'FOUR_WEEKS', label: '4W' }, { id: 'QUARTER', label: 'Qtr' }, { id: 'YEAR', label: 'Year' }]`.
  - `computeHistoryWindow(range, todayDate, windowOffset)` → `{ range, startDate, endDate, startMs, endExclusiveMs, label, isCurrentWindow }`.
  - `aggregateHistoryWindow(allLogs, window)` → `{ window, openingCount, windowLogs, buckets, groupedLogRows }` where `windowLogs` is newest-first inside `[startMs, endExclusiveMs)` and `groupedLogRows` is `buckets.filter(b => b.entryCount > 0).reverse()`.

### 8.3 TanStack Query Keys & Mutation Invalidation Matrix

| Query Key | Endpoint | `staleTime` | Invalidated / Updated By |
| :--- | :--- | :--- | :--- |
| `['me']` | `GET /api/v1/me` | `60_000` | Cleared on `logout()` |
| `['counters']` | `GET /api/v1/counters?dayStartMs=&weekStartMs=&monthStartMs=&yearStartMs=` | `15_000` | Create, Update (optimistic + invalidate), Delete (optimistic + invalidate), Increment (optimistic + outbox overlay + invalidate), Undo, Import JSON, Log Edit, Log Delete |
| `['counter', counterId]` | `GET /api/v1/counters/:id?dayStartMs=...` | `15_000` | Log Edit, Log Delete, Counter Update |
| `['counter-logs', counterId]` | `GET /api/v1/counters/:id/logs` | `10_000` | Increment, Undo, Log Edit, Log Delete |
| `['admin-users']` | `GET /api/v1/users` | `15_000` | Invite User, Update User (`enabled: open && isAdmin`) |

> [!TIP]
> **Midnight & Period Rollover Accuracy**: Compute `computePeriodBoundaries()` **inside** the `queryFn` (not frozen in the query key) so Refresh or window focus after midnight automatically queries updated period totals!

---

## 9. Firebase Hosting, Assets & Deployment Configuration

### 9.1 Root `firebase.json`

```json
{
  "hosting": [
    {
      "target": "prod",
      "public": "apps/web/dist",
      "ignore": ["firebase.json", "**/.*", "**/node_modules/**"],
      "rewrites": [
        {
          "source": "/api/**",
          "run": {
            "serviceId": "counter-app-api-prod",
            "region": "us-east1"
          }
        },
        {
          "source": "/health",
          "run": {
            "serviceId": "counter-app-api-prod",
            "region": "us-east1"
          }
        },
        {
          "source": "**",
          "destination": "/index.html"
        }
      ]
    },
    {
      "target": "dev",
      "public": "apps/web/dist",
      "ignore": ["firebase.json", "**/.*", "**/node_modules/**"],
      "rewrites": [
        {
          "source": "/api/**",
          "run": {
            "serviceId": "counter-app-api-dev",
            "region": "us-east1"
          }
        },
        {
          "source": "/health",
          "run": {
            "serviceId": "counter-app-api-dev",
            "region": "us-east1"
          }
        },
        {
          "source": "**",
          "destination": "/index.html"
        }
      ]
    }
  ]
}
```

### 9.2 Root `.firebaserc`

```json
{
  "projects": {
    "default": "counter-app-202612"
  },
  "targets": {
    "counter-app-202612": {
      "hosting": {
        "prod": ["counter-app-202612"],
        "dev": ["counter-app-202612-dev"]
      }
    }
  }
}
```

### 9.3 Web Icons & Manifest (`apps/web/public/`)
Generate a clean vector `favicon.svg` (Material 3 Purple `#6750A4` rounded square with crisp white `+1` / counter mark) and matching `favicon.ico`, `apple-touch-icon.png` (180x180), `icon-192.png`, `icon-512.png`, plus `site.webmanifest`:

```json
{
  "name": "Count It!",
  "short_name": "Count It!",
  "theme_color": "#6750A4",
  "background_color": "#FEF7FF",
  "display": "standalone",
  "icons": [
    { "src": "/icon-192.png", "sizes": "192x192", "type": "image/png" },
    { "src": "/icon-512.png", "sizes": "512x512", "type": "image/png" }
  ]
}
```

### 9.4 One-Time Firebase Setup & Deployment Commands

```bash
# 1. One-time: register the Firebase Web App in project counter-app-202612
firebase apps:create WEB "Count It! Web" --project counter-app-202612
firebase apps:sdkconfig WEB --project counter-app-202612
# Copy the returned `appId` (1:327148059325:web:...) into apps/web/src/lib/firebase.ts

# 2. One-time: create secondary dev hosting site
firebase hosting:sites:create counter-app-202612-dev --project counter-app-202612
# Then add `counter-app-202612-dev.web.app` and `counter-app-202612-dev.firebaseapp.com`
# under Firebase Console -> Authentication -> Settings -> Authorized domains:
# https://console.firebase.google.com/project/counter-app-202612/authentication/settings

# 3. Deploy to DEV (stamped with branch + short SHA)
VITE_APP_ENV=dev \
VITE_APP_GIT_BRANCH="$(git rev-parse --abbrev-ref HEAD)" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/shared && \
VITE_APP_ENV=dev \
VITE_APP_GIT_BRANCH="$(git rev-parse --abbrev-ref HEAD)" \
VITE_APP_GIT_SHA="$(git rev-parse --short=8 HEAD)" \
npm run build --workspace=@counter-app/web && \
firebase deploy --only hosting:dev

# 4. Deploy to PROD (on release sign-off)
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

---

## 10. Testing & Quality Verification Strategy

### 10.1 Automated Verification Commands (Required Gate for Every Issue PR)

```bash
npm run build
npm run typecheck
npm test
```

### 10.2 Required Unit Test Suites (`apps/web/src/lib/*.test.ts`)
1. `api.test.ts`: Auth header injection (`Bearer` & `X-Dev-User-Email`), `listCounters(periods)` query formatting, `updateCounter` explicit `null` goal serialization, `incrementCounter` `Idempotency-Key` + `timestampMs`, `undoCounter`, `listCounterLogs`, `updateCounterLog`, `deleteCounterLog`, `exportJson`, `importJson`, `listUsers`, `inviteUser`, `updateUser`, `204` handling, and structured `ApiError`.
2. `version.test.ts`: `formatAppVersion` for `main`, `HEAD`, feature branches, and empty SHA.
3. `dateHelpers.test.ts`: `computePeriodBoundaries` (confirming rolling 7-day `weekStartMs = today - 6 days` in local time), `formatUndoTimestamp`, `formatDayLogTime`, and `toDateTimeLocalValue` ↔ `fromDateTimeLocalValue` round-trips.
4. `stepInput.test.ts`: `filterDigitsOnly`, `parsePositiveStep`, `adjustIncrementByStep` (clamping `>= 1` and `Int32` ceiling), and `parseSignedInt`.
5. `goals.test.ts`: `computeGoalProgressPercent` (`Math.round`, negative clamped to `0`, `>100%` allowed), `computeGoalBarFraction` (`[0, 1]` clamp), `buildGoalProgressList`, `parseOptionalGoalInput`, and `buildGoalPatch` explicit `null` clearing.
6. `historyWindow.test.ts`: All 5 ranges (`DAY`, `WEEK`, `FOUR_WEEKS`, `QUARTER`, `YEAR`), negative offsets, exact `< Label >` strings (Today/Yesterday/cross-year), end-anchored 7-day buckets, non-empty `groupedLogRows`, and UTC-midnight vs. local-midnight boundary cases.
7. `importExport.test.ts`: `schemaVersion: 1` validation (both `v2.0.0` and `v2.1` backups), malformed JSON, wrong schemaVersion, empty counters, summary counts, and filename formatting.
8. `pendingOutbox.test.ts`: `localStorage` persistence/reload, `(origin, authMode, email)` scope isolation, optimistic overlay onto fetched server summaries, local undo cancellation of unsent item, counter-delete drop, transient retry vs. permanent error eviction.
9. `route.test.ts` & `adminUsers.test.ts`: Route parsing + self-disable/self-demote guardrails.

---

## 11. `/orchestrate-issues` Execution Plan (Hydrogen-Ready Issue Breakdown)

Seed GitHub issues from **W1–W7** below and execute via `/orchestrate-issues` on a shared integration branch (e.g. `feat/v2-web-app` branched from `main` after `v2.1` PR #34 merges).

### 11.1 Dependency DAG & Parallelization Lanes

```mermaid
flowchart TD
  W1["Issue W1 (Serial): Scaffold @counter-app/web,\nMaterial 3 Theme + GoalColors, Auth, Toast & API Client"]
  W2["Issue W2 (Serial): Home Screen, Counter Cards,\nDecoupled Step + '+ N', Goals Progress Bars, Undo & CRUD"]
  W3["Issue W3 (Parallel): Counter Logs View (No Graph),\n5 Ranges, '< Label >' Nav, Local-TZ Grouping & Day Editing"]
  W4["Issue W4 (Parallel): Lossless JSON\nImport & Export Modals"]
  W5["Issue W5 (Parallel): Admin-Only User\nAllowlist Manager Modal"]
  W6["Issue W6 (Serial): Optimistic Increment Outbox,\nRetry Queue & TopBar Sync Status Icon (#27 Parity)"]
  W7["Issue W7 (Serial): Firebase Hosting Config,\nWeb Icons/Manifest, Docs & Dev Deploy"]

  W1 --> W2
  W2 --> W3
  W2 --> W4
  W2 --> W5
  W3 --> W6
  W4 --> W6
  W5 --> W6
  W6 --> W7
```

> [!IMPORTANT]
> **Zero-Conflict Parallel Lane (`W3` / `W4` / `W5`)**:
> In **W2**, expose clean props on `App.tsx`, `HomePage.tsx`, `FabMenu.tsx`, and `AccountMenu.tsx` so:
> - **W3** touches `App.tsx` + new `route.ts`, `historyWindow.ts`, `CounterLogsPage.tsx`, `HistoryRangeSelector.tsx`, `TimeWindowNav.tsx`, `LogRow.tsx`, `GroupedLogRow.tsx`, `EditLogModal.tsx`.
> - **W4** touches `HomePage.tsx` + new `importExport.ts`, `ExportJsonModal.tsx`, `ImportJsonModal.tsx`.
> - **W5** touches `AccountMenu.tsx` + new `adminUsers.ts`, `AdminUsersModal.tsx`.
> All three lanes edit **strictly disjoint files** and can run in parallel without merge conflicts! Then **W6** layers the optimistic outbox & sync status icon cleanly on top of the merged Home + Logs screens, followed by **W7** Hosting & Docs.

---

### Issue W1: Scaffold `@counter-app/web`, Material 3 Theme, Auth, Toast & Typed API Client
- **Lane**: Serial (Foundation)
- **Target Files**:
  - `[MODIFY] package.json`
  - `[NEW] apps/web/{package.json,tsconfig.json,vite.config.ts,index.html,.env.example}`
  - `[NEW] apps/web/src/{vite-env.d.ts,index.css,main.tsx,App.tsx}`
  - `[NEW] apps/web/src/lib/{firebase.ts,version.ts,version.test.ts,types.ts,api.ts,api.test.ts}`
  - `[NEW] apps/web/src/context/{AuthContext.tsx,ToastContext.tsx}`
  - `[NEW] apps/web/src/components/{SignInScreen.tsx,ModalBackdrop.tsx,ErrorBanner.tsx,NonProdBanner.tsx}`
- **Out of Scope**: Counter cards, logs page, import/export, admin modal, outbox, Firebase Hosting. Do **not** install `recharts` or `react-router-dom`. Do **not** modify `apps/api` or `packages/shared`.
- **Acceptance Criteria**:
  1. `npm install && npm run build && npm run typecheck && npm test` passes across `shared`, `api`, and `web`.
  2. `AuthContext` registers `X-Dev-User-Email` synchronously in `VITE_AUTH_MODE=dev` and attaches `Authorization: Bearer <idToken>` in `firebase` mode.
  3. `api.test.ts` covers every endpoint in §6.2 (including `computePeriodBoundaries` params, explicit `null` goal clears, `Idempotency-Key`, `204`, and `ApiError`); `version.test.ts` passes.
  4. `VITE_AUTH_MODE=dev` authenticates via `GET /api/v1/me`, renders `NonProdBanner`, and surfaces `ACCESS_DENIED` with account-switch recovery for uninvited emails.

---

### Issue W2: Home Screen, Android `v2.1` Counter Cards, Decoupled Step + `"+ <N>"`, Goals, Undo & CRUD
- **Lane**: Serial (Depends on W1)
- **Target Files**:
  - `[NEW] apps/web/src/lib/{dateHelpers.ts,dateHelpers.test.ts,stepInput.ts,stepInput.test.ts,goals.ts,goals.test.ts}`
  - `[NEW] apps/web/src/components/{TopBar.tsx,AccountMenu.tsx,AnimatedCounterValue.tsx,GoalProgressSection.tsx,StepControl.tsx,CounterCard.tsx,AddEditCounterModal.tsx,FabMenu.tsx}`
  - `[NEW] apps/web/src/pages/HomePage.tsx`
  - `[MODIFY] apps/web/src/App.tsx`
- **Out of Scope**: Counter Logs page (W3), Import/Export modals (W4), Admin Users modal (W5), Outbox/Sync icon (W6).
- **Acceptance Criteria**:
  1. Reproduces Android `v2.1` `HomeScreen.kt`: centered `"Count It!"` top bar, empty state, loading/refresh bar, `ErrorBanner`, single-column `max-w-2xl` card stack, and FAB menu shell.
  2. Expanded cards show large count, `"Today: <addedToday>"`, `GoalProgressSection` (`<Label>: <percent>%`, `<added> / <goal>`, `6px` progress bar in exact `GoalColors`, hidden when no goals set), 45%/55% Step Control & **`"+ <N>"`** main button.
  3. Collapsed cards show `"Count: <n>"` + compact `"+<N>"` button.
  4. Step input edits persisted `incrementStep`, allows clearing to `""`, disables `-`/`+` while blank, commits on blur/Enter, and Step `±` adjusts `lastIncrementAmount` by `±incrementStep` (clamped `>= 1`).
  5. Add/Edit modal supports Name, Default Increment, Step, 4 optional Goals (explicit `null` to clear), and typed-name permanent delete confirmation.
  6. Undo confirmation shows `latestLog` amount & local timestamp (`MMM dd, HH:mm`).
  7. `dateHelpers.test.ts`, `stepInput.test.ts`, and `goals.test.ts` pass; `npm run build && npm run typecheck && npm test` green.

---

### Issue W3: Counter Logs View — 5 Ranges, `< Label >` Window Nav, Local-TZ Grouping & Day-Only Editing (No Graph)
- **Lane**: Parallel (Depends on W2; disjoint from W4 and W5)
- **Target Files**:
  - `[NEW] apps/web/src/lib/{route.ts,route.test.ts,historyWindow.ts,historyWindow.test.ts}`
  - `[NEW] apps/web/src/components/{HistoryRangeSelector.tsx,TimeWindowNav.tsx,LogRow.tsx,GroupedLogRow.tsx,EditLogModal.tsx}`
  - `[NEW] apps/web/src/pages/CounterLogsPage.tsx`
  - `[MODIFY] apps/web/src/App.tsx`
- **Out of Scope**: Any chart, graph, `recharts`, delta/cumulative toggle, or horizontal goal reference lines. Do not touch `HomePage.tsx` or `AccountMenu.tsx`.
- **Acceptance Criteria**:
  1. Browser-history-synced routing `/` ↔ `/counters/<id>/logs` works on navigation, Back button, and direct reload.
  2. Segmented range selector shows `Day`, `Week`, `4W`, `Qtr`, `Year` (no `"All"`); defaults to `Day`; switching range resets `windowOffset` to `0`.
  3. `< Label >` navigation steps by active range interval in local time, disables `>` on current window, and matches `HistoryBucketing.kt` window spans and label formats exactly.
  4. `Day` view lists individual events with `HH:mm` timestamps and Edit/Delete controls; grouped views list non-empty buckets newest-first with `"1 entry"` / `"<N> entries"` and **no** Edit/Delete controls.
  5. Editing or deleting in `Day` view invalidates `['counter-logs', id]`, `['counter', id]`, and `['counters']`.
  6. `route.test.ts` and `historyWindow.test.ts` pass; `npm run build && npm run typecheck && npm test` green.

---

### Issue W4: Lossless JSON Backup Export & Import Modals
- **Lane**: Parallel (Depends on W2; disjoint from W3 and W5)
- **Target Files**:
  - `[NEW] apps/web/src/lib/{importExport.ts,importExport.test.ts}`
  - `[NEW] apps/web/src/components/{ExportJsonModal.tsx,ImportJsonModal.tsx}`
  - `[MODIFY] apps/web/src/pages/HomePage.tsx`
- **Out of Scope**: Legacy text I/O, Room migration. Do not touch `App.tsx` or `AccountMenu.tsx`.
- **Acceptance Criteria**:
  1. Export modal fetches `GET /api/v1/export/json`, previews pretty JSON, copies to clipboard, and downloads `count-it-backup-YYYY-MM-DD.json`.
  2. Import modal supports paste + `.json` file upload, validates with `LosslessExportPayloadSchema` (`@counter-app/shared`, supporting `v2.0.0` & `v2.1` backups), submits `POST /api/v1/import/json`, invalidates `['counters']`, and shows `ImportResultModal`.
  3. `importExport.test.ts` passes; `npm run build && npm run typecheck && npm test` green.

---

### Issue W5: Admin-Only User Allowlist Manager Modal
- **Lane**: Parallel (Depends on W2; disjoint from W3 and W4)
- **Target Files**:
  - `[NEW] apps/web/src/lib/{adminUsers.ts,adminUsers.test.ts}`
  - `[NEW] apps/web/src/components/AdminUsersModal.tsx`
  - `[MODIFY] apps/web/src/components/AccountMenu.tsx`
- **Out of Scope**: Non-admin profile editing, metrics dashboard. Do not touch `App.tsx` or `HomePage.tsx`.
- **Acceptance Criteria**:
  1. `"Manage Users (Allowlist)"` menu item and `GET /api/v1/users` are strictly gated behind `me.user.isAdmin === true`.
  2. Admins can list users, invite new emails (`POST /api/v1/users`), rename inline, and toggle `isActive`/`isAdmin` (`PATCH /api/v1/users/:userId`), with self-disable and self-demote disabled.
  3. `409 CONFLICT` surfaces a clean toast error; `adminUsers.test.ts` passes; `npm run build && npm run typecheck && npm test` green.

---

### Issue W6: Optimistic Increment Outbox, Retry Queue & TopBar Sync Status Icon (`v2.1` #27 Parity)
- **Lane**: Serial (Depends on W3 + W4 + W5)
- **Target Files**:
  - `[NEW] apps/web/src/lib/{pendingOutbox.ts,pendingOutbox.test.ts}`
  - `[NEW] apps/web/src/context/SyncContext.tsx`
  - `[NEW] apps/web/src/components/SyncStatusButton.tsx`
  - `[MODIFY] apps/web/src/App.tsx` (mount `SyncProvider` keyed by active `(origin, authMode, email)`)
  - `[MODIFY] apps/web/src/components/TopBar.tsx` (render `SyncStatusButton` beside Refresh)
  - `[MODIFY] apps/web/src/pages/HomePage.tsx` (route increments through `SyncContext`, overlay pending deltas on server fetch, coordinate Undo/Delete with outbox)
  - `[MODIFY] apps/web/src/pages/CounterLogsPage.tsx` (best-effort `flushScope()` before fetching logs)
- **Acceptance Criteria**:
  1. Tapping `+ <N>` (expanded) or `+<N>` (collapsed) updates `currentCount`, period totals, goal progress bars, and `latestLog` immediately, persisting the queued item to scoped `localStorage` before network completion.
  2. Reloading the page while offline or mid-request recovers the pending queue from `localStorage` and flushes it with the original `timestampMs` and `Idempotency-Key: clientEventId` once back online (never double-counting).
  3. Pending items are strictly isolated by `(origin, authMode, email)` scope.
  4. TopBar displays `CloudCheck` (saved), `CloudUpload` (syncing), or `CloudOff` (unsaved/error) with a click-to-inspect dialog and `"Retry now"` button.
  5. `pendingOutbox.test.ts` covers persistence, scoping, overlay, local undo cancellation, counter-delete eviction, retry backoff, and permanent error eviction; `npm run build && npm run typecheck && npm test` green.

---

### Issue W7: Firebase Hosting Config, Web Icons/Manifest, Docs & `dev` Deployment
- **Lane**: Serial Finale (Depends on W6)
- **Target Files**:
  - `[NEW] firebase.json`
  - `[NEW] .firebaserc`
  - `[NEW] apps/web/public/{favicon.svg,favicon.ico,apple-touch-icon.png,icon-192.png,icon-512.png,site.webmanifest}`
  - `[MODIFY] apps/web/src/lib/firebase.ts` (populate registered `counter-app-202612` Web `appId`)
  - `[MODIFY] README.md` (document §9 Web App local dev, Firebase Hosting `dev`/`prod` deploy commands, and live URLs)
  - `[MODIFY] docs/tech_spec.md` (mark `apps/web` as implemented and link to `docs/web_app_tech_spec.md`)
- **Acceptance Criteria**:
  1. `firebase.json` rewrites `/api/**` and `/health` to `counter-app-api-prod` (`prod`) and `counter-app-api-dev` (`dev`) in `us-east1`, plus SPA fallback `** → /index.html`.
  2. All icon assets referenced in `apps/web/index.html` and `site.webmanifest` exist under `apps/web/public/` and copy into `apps/web/dist/` on `npm run build`.
  3. `npm run build && npm run typecheck && npm test` passes cleanly from monorepo root.
  4. Supervisor deploys `dev` hosting (`firebase deploy --only hosting:dev`), confirms `https://counter-app-202612-dev.web.app/health` proxies to `counter-app-api-dev`, and delivers the full manual verification checklist.

---

## 12. Resolved Design Decisions & Pitfall Reference for Hydrogen Implementers

1. **No `recharts` / No Graphing**: Do not install `recharts` or build any chart/graph UI in `CounterLogsPage`.
2. **JSON-Only Import/Export**: Legacy text endpoints were removed in PR #19 (`088f07d`), and Room bulk migration was removed in `v2.1` PR #26 (`#25`). Only call `GET /api/v1/export/json` and `POST /api/v1/import/json`.
3. **No `fromMs`/`toMs` on `GET /api/v1/counters/:id/logs`**: Verified in `origin/v2.1` `apps/api/src/routes/counters.ts` — the endpoint takes no query params; all window filtering & bucketing runs client-side in `src/lib/historyWindow.ts`.
4. **Synchronous Dev Auth Header**: In `AuthContext.tsx`, register `setAuthHeaderProvider` synchronously when `mode === 'dev'` so the initial `GET /api/v1/me` query never fires without `X-Dev-User-Email`.
5. **Decoupled Step (`v2.1` #20)**: The left-side editable input edits `incrementStep` (`S`), **not** `lastIncrementAmount` (`N`). Tapping Step `-`/`+` modifies `N` by `±S` (clamped `>= 1`) and sends a combined `PATCH` when `S` also changed. While the Step input is cleared to `""`, disable `-` and `+`, and restore the last persisted `incrementStep` on blur.
6. **Goal Clearing Requires Explicit `null` (`v2.1` #24)**: When editing a counter and clearing a previously set goal, `PATCH /api/v1/counters/:id` MUST send `{ dailyGoal: null }` (not `undefined`), because omitted fields remain unchanged on the backend.
7. **Rolling 7-Day `weekStartMs`**: Verified in `HomeViewModel.kt` `computePeriodBoundaries` — `weekStartMs` is `today - 6 days` at local midnight (`00:00`), NOT Monday or Sunday.
8. **Exact `GoalColors` Hex Values**: Daily `#0D9488`, Weekly `#1E88E5`, Monthly `#D97706`, Yearly `#A855F7` (verified from `Theme.kt`), with `Math.round` `%` and `[0, 1]`-clamped `6px` progress bar.
9. **Day-Only Log Edit & Delete (`v2.1` #21)**: Render Edit and Delete buttons strictly when `range === 'DAY'`. Never render them on grouped views (`Week`, `4W`, `Qtr`, `Year`).
10. **Signed Integer on Log Edit vs. Non-Zero on Increment**: `POST /api/v1/counters/:id/increment` requires a non-zero integer, whereas `PATCH /api/v1/counters/:id/logs/:logId` allows any integer (`amountChanged`, positive, negative, or zero).
11. **Extended `UserDto` Fields**: `@counter-app/shared`'s `UserDto` omits `avatarUrl` and `lastSeenAt` even though `apps/api/src/routes/users.ts` returns them; always use `WebUserDto` from `src/lib/types.ts`.
12. **Shared Workspace Build Order**: `@counter-app/shared` must compile to `packages/shared/dist/` before `apps/web` typechecks or builds.
13. **Local `datetime-local` Timezone Handling**: Never construct `<input type="datetime-local">` values via `.toISOString().slice(0, 16)` (that emits UTC). Always use local `getFullYear()`/`getMonth()`/`getDate()`/`getHours()`/`getMinutes()` via `src/lib/dateHelpers.ts`.

---

## 13. Verified `v2.1` Reconciliation Summary (PR #34 Audit)

All items below were verified directly against `origin/v2.1` (PR #34, covering PRs #26, #28, #29, #30, #31, #32, #33) and incorporated into this specification:

| Area | Verified `origin/v2.1` Implementation Detail | Reflected In |
| :--- | :--- | :--- |
| **Step & Increment (#20, PR #29)** | Field `incrementStep` (`DEFAULT 1`, `CHECK > 0`, SQL `0003_add_increment_step.sql`); `AddEditCounterDialog` exposes `Step`; card split `45% / 55%`; main button `"+ ${counter.lastIncrementAmount}"`; collapsed button `"+${counter.lastIncrementAmount}"`; commits step on blur/Enter or combined `PATCH` on `-`/`+`. | §§6.2, 7.4, 7.5, 8.2, W2 |
| **Goals & Period Totals (#24, PR #32)** | Columns `daily_goal`, `weekly_goal`, `monthly_goal`, `yearly_goal` (SQL `0004_add_counter_goals.sql`); query params `dayStartMs`, `weekStartMs`, `monthStartMs`, `yearStartMs`; `weekStartMs` = rolling 7 days (`today - 6 days` local midnight); `Math.round` `%` (uncapped text, `[0, 1]` progress bar); exact `GoalColors` (`#0D9488`, `#1E88E5`, `#D97706`, `#A855F7`); stacked `6px` progress bars with `<added> / <goal>` right label. | §§4.1, 6.2, 7.4, 7.5, 8.2, W2 |
| **History Ranges, Bucketing & Window Nav (#21 PR #28, #22 PR #30)** | `GET /api/v1/counters/:id/logs` takes **no** `fromMs`/`toMs` params (client-side windowing in `HistoryBucketing.kt`); 5 labels `Day`, `Week`, `4W`, `Qtr`, `Year`; end-anchored 7-day buckets; non-empty grouped rows (`entryCount > 0`, newest-first, `"1 entry"`/`"<N> entries"`); `Day` view rows show `HH:mm` + Edit/Delete; exact `formatWindowLabel` strings (`Today · ...`, `Yesterday · ...`, `EEE, MMM d, yyyy`, etc.). | §§6.2, 7.6, 8.2, W3 |
| **Room Removal & JSON I/O (#25, PR #26)** | `/api/v1/migrations/import`, `BulkMigration*`, and `legacyRoomId` removed (SQL `0002_drop_client_migrations.sql`); `routes/migrations.ts` retained with `/api/v1/export/json` & `/api/v1/import/json`; `LosslessExportCounterSchema` adds optional `incrementStep` and nullish goals (backwards-compatible with `v2.0.0` backups). | §§1.2, 6.2, 7.7, W4 |
| **Optimistic Sync Outbox (#27, PR #33)** | Zero API changes (uses existing `timestampMs` + `Idempotency-Key`/`clientEventId`); scoped local outbox, optimistic period-total updates, refresh overlay, local undo cancellation, flush-before-logs, and TopBar `CloudDone`/`CloudUpload`/`CloudOff` icon + status dialog with `"Retry now"`. | §§2, 7.3, 7.9, 8.1, W6 |
