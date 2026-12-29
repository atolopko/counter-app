export type AppRoute =
  | { page: 'home' }
  | { page: 'logs'; counterId: string };

/**
 * Parses a browser pathname into an AppRoute.
 * - `/` -> `{ page: 'home' }`
 * - `/counters/:counterId/logs` -> `{ page: 'logs', counterId }`
 * - Any unknown or malformed path falls back cleanly to `{ page: 'home' }`.
 */
export function parseAppRoute(pathname: string): AppRoute {
  const normalized = pathname.replace(/\/+$/, '') || '/';
  const match = /^\/counters\/([^/]+)\/logs$/.exec(normalized);
  if (!match) {
    return { page: 'home' };
  }

  try {
    const counterId = decodeURIComponent(match[1]);
    if (!counterId) {
      return { page: 'home' };
    }
    return { page: 'logs', counterId };
  } catch {
    return { page: 'home' };
  }
}

/**
 * Builds the URL pathname for a counter's logs view.
 */
export function buildLogsPath(counterId: string): string {
  return `/counters/${encodeURIComponent(counterId)}/logs`;
}
