import type {
  CounterDto,
  CounterSummaryDto,
  CreateCounterRequest,
  DeleteLogResponse,
  ImportJsonResponse,
  IncrementCounterRequest,
  IncrementCounterResponse,
  InviteUserRequest,
  ListCountersResponse,
  ListLogsResponse,
  ListUsersResponse,
  LosslessExportPayload,
  MeResponse,
  PeriodBoundariesMs,
  UndoCounterResponse,
  UpdateCounterRequest,
  UpdateEventLogRequest,
  UpdateLogResponse,
  UpdateUserRequest,
  WebUserDto
} from './types';

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
    public readonly requestId?: string
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

export type AuthHeaderProvider = (forceRefresh?: boolean) => Promise<Record<string, string>>;

const API_BASE = (import.meta.env.VITE_API_BASE_URL || '').replace(/\/+$/, '');

let headerProvider: AuthHeaderProvider = async () => ({});

export function setAuthHeaderProvider(provider: AuthHeaderProvider) {
  headerProvider = provider;
}

function buildPeriodQuery(periods?: PeriodBoundariesMs): string {
  if (!periods) return '';
  const qs = new URLSearchParams({
    dayStartMs: String(periods.dayStartMs),
    weekStartMs: String(periods.weekStartMs),
    monthStartMs: String(periods.monthStartMs),
    yearStartMs: String(periods.yearStartMs)
  });
  return `?${qs.toString()}`;
}

async function request<T>(
  method: string,
  path: string,
  body?: unknown,
  extraHeaders?: Record<string, string>,
  hasRetriedAuth = false
): Promise<T> {
  const authHeaders = await headerProvider(hasRetriedAuth);
  const res = await fetch(`${API_BASE}${path}`, {
    method,
    headers: {
      ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
      ...authHeaders,
      ...extraHeaders
    },
    body: body !== undefined ? JSON.stringify(body) : undefined
  });

  if (res.status === 401 && !hasRetriedAuth) {
    return request<T>(method, path, body, extraHeaders, true);
  }

  if (res.status === 204) {
    return undefined as T;
  }

  const text = await res.text();
  let json: Record<string, unknown> | null = null;
  try {
    json = text ? (JSON.parse(text) as Record<string, unknown>) : null;
  } catch {
    // non-json response
  }

  if (!res.ok) {
    const errObj = (json?.error ?? {}) as {
      code?: string;
      message?: string;
      requestId?: string;
    };
    throw new ApiError(
      res.status,
      errObj.code || 'API_ERROR',
      errObj.message || `Request failed (${res.status})`,
      errObj.requestId
    );
  }

  return (json ?? text) as T;
}

export const api = {
  getMe: () => request<MeResponse>('GET', '/api/v1/me'),

  listCounters: (periods: PeriodBoundariesMs) =>
    request<ListCountersResponse>('GET', `/api/v1/counters${buildPeriodQuery(periods)}`),

  createCounter: (body: CreateCounterRequest) =>
    request<CounterDto>('POST', '/api/v1/counters', body),

  getCounter: (id: string, periods?: PeriodBoundariesMs) =>
    request<CounterSummaryDto>(
      'GET',
      `/api/v1/counters/${encodeURIComponent(id)}${buildPeriodQuery(periods)}`
    ),

  updateCounter: (id: string, body: UpdateCounterRequest) =>
    request<CounterDto>('PATCH', `/api/v1/counters/${encodeURIComponent(id)}`, body),

  deleteCounter: (id: string) =>
    request<void>('DELETE', `/api/v1/counters/${encodeURIComponent(id)}`),

  incrementCounter: (id: string, body: IncrementCounterRequest, idempotencyKey?: string) => {
    const key = idempotencyKey ?? crypto.randomUUID();
    return request<IncrementCounterResponse>(
      'POST',
      `/api/v1/counters/${encodeURIComponent(id)}/increment`,
      body,
      { 'Idempotency-Key': key }
    );
  },

  undoCounter: (id: string) =>
    request<UndoCounterResponse>('POST', `/api/v1/counters/${encodeURIComponent(id)}/undo`),

  listCounterLogs: (id: string) =>
    request<ListLogsResponse>('GET', `/api/v1/counters/${encodeURIComponent(id)}/logs`),

  updateCounterLog: (id: string, logId: string, body: UpdateEventLogRequest) =>
    request<UpdateLogResponse>(
      'PATCH',
      `/api/v1/counters/${encodeURIComponent(id)}/logs/${encodeURIComponent(logId)}`,
      body
    ),

  deleteCounterLog: (id: string, logId: string) =>
    request<DeleteLogResponse>(
      'DELETE',
      `/api/v1/counters/${encodeURIComponent(id)}/logs/${encodeURIComponent(logId)}`
    ),

  exportJson: () => request<LosslessExportPayload>('GET', '/api/v1/export/json'),

  importJson: (payload: LosslessExportPayload) =>
    request<ImportJsonResponse>('POST', '/api/v1/import/json', payload),

  listUsers: () => request<ListUsersResponse>('GET', '/api/v1/users'),

  inviteUser: (body: InviteUserRequest) => request<WebUserDto>('POST', '/api/v1/users', body),

  updateUser: (userId: string, body: UpdateUserRequest) =>
    request<WebUserDto>('PATCH', `/api/v1/users/${encodeURIComponent(userId)}`, body)
};
