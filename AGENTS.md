# AGENTS.md — Count It! Repository Guidelines

## Client Parity (Android & Web)

- **Keep Android (`apps/android/`) and Web (`apps/web/`) functionally equivalent.** Both clients must support the same user-facing features, workflows, validation rules, goal progress semantics and `GoalColors`, History bucketing/charting math (`Added` anchored at `minY = 0`, `Total` anchored at `minY = openingCount`, goal reference lines), lossless JSON backup/restore (`schemaVersion: 1`), offline/optimistic increment behavior, and admin allowlist management.
- **Keep the Web app mobile-friendly and responsive.** All views, modals, forms, counter cards, and charts must adapt cleanly to narrow mobile viewports as well as desktop screens—with touch-friendly targets, appropriate mobile keyboard hints (`inputMode`), and no horizontal overflow.
- Whenever a user-facing feature, behavioral change, or polish fix is made on one client, apply the equivalent change to the other client in the same release (or create a linked parity issue in the same milestone so neither client drifts).
- Treat `packages/shared/` (`@counter-app/shared`) and the Fastify API (`apps/api/`) as the single source of truth for DTOs, validation schemas, and server contracts.

## Shared Versioning

- **Android and Web must share the same semantic release version** (`X.Y.Z`) and release under a single shared milestone and annotated git tag (`vX.Y.Z`).
- Do not version Android and Web independently. When cutting or bumping a release (for example, `v2.2.0`), update versions in lockstep across:
  - `apps/android/app/build.gradle.kts` (`versionName = "X.Y.Z"`, incrementing `versionCode`)
  - `apps/web/package.json` (`"version": "X.Y.Z"`)
  - Shared release tag (`vX.Y.Z`) and release notes / docs
- **Android release APK**: Every release must build a signed release APK from `apps/android/` (`./gradlew assembleRelease` using `apps/android/keystore.properties` or `RELEASE_*` env vars — never commit keystores or passwords), verify its signature with `apksigner`, and upload it as `CountIt-vX.Y.Z.apk` to `My Drive/CountIt!`. See `README.md` → **Release APK Signing & Distribution Workflow**.

## Monorepo Layout & Standard Checks

- `packages/shared/` — `@counter-app/shared` (Zod schemas & TypeScript DTOs)
- `apps/api/` — `@counter-app/api` (Fastify 5 REST API, Neon/PGlite DB, SQL migrations)
- `apps/web/` — `@counter-app/web` (React 19 + Vite + Tailwind CSS v4 + TanStack Query v5 + Firebase Auth/Hosting)
- `apps/android/` — Native Kotlin + Jetpack Compose (Material 3) Android app
- `docs/` — Technical specifications (`docs/tech_spec.md`, `docs/web_app_tech_spec.md`)

### Verification Commands
- **TypeScript workspaces (`shared`, `api`, `web`)**:
  ```bash
  npm run build && npm run typecheck && npm test
  ```
- **Android**:
  ```bash
  cd apps/android && ./gradlew testDebugUnitTest
  ```
