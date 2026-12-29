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
