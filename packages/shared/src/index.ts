import { z } from 'zod';

// =============================================================================
// Shared Primitives
// =============================================================================
export const UuidSchema = z.string().uuid();
export const IsoTimestampSchema = z.string().datetime({ offset: true });
export const EpochMsSchema = z.number().int().nonnegative();
export const NormalizedEmailSchema = z
  .string()
  .trim()
  .email()
  .transform((email) => email.toLowerCase());

// =============================================================================
// Users & Auth Allowlist
// =============================================================================
export const UserDtoSchema = z.object({
  id: UuidSchema,
  email: z.string().email(),
  displayName: z.string().nullable(),
  firebaseUid: z.string().nullable().optional(),
  isAdmin: z.boolean(),
  isActive: z.boolean(),
  createdAt: IsoTimestampSchema,
  updatedAt: IsoTimestampSchema
});
export type UserDto = z.infer<typeof UserDtoSchema>;

export const MeResponseDtoSchema = z.object({
  user: UserDtoSchema,
  authMode: z.enum(['firebase', 'dev']).optional()
});
export type MeResponseDto = z.infer<typeof MeResponseDtoSchema>;

export const InviteUserRequestSchema = z.object({
  email: NormalizedEmailSchema,
  displayName: z.string().trim().min(1).max(120).nullish(),
  isAdmin: z.boolean().default(false)
});
export type InviteUserRequest = z.infer<typeof InviteUserRequestSchema>;

export const UpdateUserRequestSchema = z.object({
  displayName: z.string().trim().min(1).max(120).nullish(),
  isAdmin: z.boolean().optional(),
  isActive: z.boolean().optional()
});
export type UpdateUserRequest = z.infer<typeof UpdateUserRequestSchema>;

// =============================================================================
// Event Logs
// =============================================================================
export const EventLogDtoSchema = z.object({
  id: UuidSchema,
  counterId: UuidSchema,
  seq: z.number().int().nonnegative(),
  timestampMs: EpochMsSchema,
  occurredAt: IsoTimestampSchema,
  amountChanged: z.number().int(),
  resultingCount: z.number().int(),
  createdAt: IsoTimestampSchema.optional()
});
export type EventLogDto = z.infer<typeof EventLogDtoSchema>;

// =============================================================================
// Counters
// =============================================================================
export const CounterDtoSchema = z.object({
  id: UuidSchema,
  userId: UuidSchema,
  name: z.string().min(1).max(160),
  currentCount: z.number().int(),
  lastIncrementAmount: z.number().int(),
  isExpanded: z.boolean(),
  sortOrder: z.number().int().min(0),
  legacyRoomId: z.number().int().positive().nullable().optional(),
  createdAt: IsoTimestampSchema,
  updatedAt: IsoTimestampSchema
});
export type CounterDto = z.infer<typeof CounterDtoSchema>;

export const CounterSummaryDtoSchema = CounterDtoSchema.extend({
  addedToday: z.number().int(),
  latestLog: EventLogDtoSchema.nullable()
});
export type CounterSummaryDto = z.infer<typeof CounterSummaryDtoSchema>;

export const CreateCounterRequestSchema = z.object({
  name: z.string().trim().min(1).max(160),
  lastIncrementAmount: z.number().int().default(10),
  isExpanded: z.boolean().default(true),
  sortOrder: z.number().int().min(0).optional()
});
export type CreateCounterRequest = z.infer<typeof CreateCounterRequestSchema>;

export const UpdateCounterRequestSchema = z.object({
  name: z.string().trim().min(1).max(160).optional(),
  lastIncrementAmount: z.number().int().optional(),
  isExpanded: z.boolean().optional(),
  sortOrder: z.number().int().min(0).optional()
});
export type UpdateCounterRequest = z.infer<typeof UpdateCounterRequestSchema>;

export const IncrementCounterRequestSchema = z.object({
  amount: z.number().int().refine((v) => v !== 0, {
    message: 'amount must be non-zero'
  }),
  timestampMs: EpochMsSchema.optional(),
  idempotencyKey: z.string().trim().min(1).max(128).optional(),
  clientEventId: z.string().trim().min(1).max(128).optional()
});
export type IncrementCounterRequest = z.infer<typeof IncrementCounterRequestSchema>;

export const UpdateEventLogRequestSchema = z
  .object({
    amountChanged: z.number().int().optional(),
    timestampMs: EpochMsSchema.optional()
  })
  .refine((d) => d.amountChanged !== undefined || d.timestampMs !== undefined, {
    message: 'At least one of amountChanged or timestampMs must be provided'
  });
export type UpdateEventLogRequest = z.infer<typeof UpdateEventLogRequestSchema>;

// =============================================================================
// Bulk Migration (Room SQLite -> Cloud Postgres)
// =============================================================================
export const MigrationLogInputSchema = z.object({
  legacyLogId: z.number().int().positive().optional(),
  timestampMs: EpochMsSchema,
  amountChanged: z.number().int(),
  resultingCount: z.number().int().optional()
});
export type MigrationLogInput = z.infer<typeof MigrationLogInputSchema>;

export const MigrationCounterInputSchema = z.object({
  legacyCounterId: z.number().int().positive().optional(),
  name: z.string().trim().min(1).max(160),
  currentCount: z.number().int().optional(),
  lastIncrementAmount: z.number().int().positive().default(10),
  isExpanded: z.boolean().default(true),
  sortOrder: z.number().int().min(0).default(0),
  logs: z.array(MigrationLogInputSchema).default([])
});
export type MigrationCounterInput = z.infer<typeof MigrationCounterInputSchema>;

export const BulkMigrationRequestSchema = z.object({
  clientMigrationId: z.string().trim().min(1).max(128).optional(),
  sourceAppVersion: z.string().trim().min(1).max(64).optional(),
  sourceDeviceId: z.string().trim().min(1).max(128).optional(),
  exportedAtMs: EpochMsSchema.optional(),
  counters: z.array(MigrationCounterInputSchema)
});
export type BulkMigrationRequest = z.infer<typeof BulkMigrationRequestSchema>;

export const BulkMigrationResponseDtoSchema = z.object({
  idempotentReplay: z.boolean().optional(),
  clientMigrationId: z.string().optional(),
  countersImported: z.number().int().nonnegative().optional(),
  eventsImported: z.number().int().nonnegative().optional(),
  payloadSha256: z.string().optional(),
  migratedCounters: z.number().int().nonnegative(),
  skippedCounters: z.number().int().nonnegative(),
  migratedLogs: z.number().int().nonnegative(),
  skippedLogs: z.number().int().nonnegative(),
  counters: z.array(CounterDtoSchema)
});
export type BulkMigrationResponseDto = z.infer<typeof BulkMigrationResponseDtoSchema>;

// =============================================================================
// Lossless JSON Backup / Restore
// =============================================================================
export const LosslessExportLogSchema = z.object({
  seq: z.number().int().nonnegative(),
  timestampMs: EpochMsSchema,
  amountChanged: z.number().int(),
  resultingCount: z.number().int()
});
export type LosslessExportLog = z.infer<typeof LosslessExportLogSchema>;

export const LosslessExportCounterSchema = z.object({
  name: z.string().trim().min(1).max(160),
  currentCount: z.number().int(),
  lastIncrementAmount: z.number().int(),
  isExpanded: z.boolean(),
  sortOrder: z.number().int().min(0).default(0),
  logs: z.array(LosslessExportLogSchema)
});
export type LosslessExportCounter = z.infer<typeof LosslessExportCounterSchema>;

export const LosslessExportPayloadSchema = z.object({
  schemaVersion: z.literal(1),
  exportedAt: IsoTimestampSchema,
  exportedAtMs: EpochMsSchema,
  counters: z.array(LosslessExportCounterSchema)
});
export type LosslessExportPayload = z.infer<typeof LosslessExportPayloadSchema>;

// =============================================================================
// Legacy Text Import / Export
// =============================================================================
export const TextImportRequestSchema = z.object({
  text: z.string().min(1),
  timezoneOffsetMinutes: z.number().int().min(-840).max(840).optional()
});
export type TextImportRequest = z.infer<typeof TextImportRequestSchema>;

export const TextImportResponseDtoSchema = z.object({
  importedByCounter: z.record(z.string(), z.number().int().nonnegative()),
  totalLogsImported: z.number().int().nonnegative()
});
export type TextImportResponseDto = z.infer<typeof TextImportResponseDtoSchema>;

export const TextExportResponseDtoSchema = z.object({
  text: z.string()
});
export type TextExportResponseDto = z.infer<typeof TextExportResponseDtoSchema>;

// =============================================================================
// API Error Envelope
// =============================================================================
export const ApiErrorEnvelopeSchema = z.object({
  error: z.object({
    code: z.string().min(1),
    message: z.string().min(1),
    details: z.unknown().optional(),
    requestId: z.string().optional()
  })
});
export type ApiErrorEnvelope = z.infer<typeof ApiErrorEnvelopeSchema>;
