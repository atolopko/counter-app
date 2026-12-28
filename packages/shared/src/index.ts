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
  incrementStep: z.number().int().positive(),
  dailyGoal: z.number().int().positive().nullable().default(null),
  weeklyGoal: z.number().int().positive().nullable().default(null),
  monthlyGoal: z.number().int().positive().nullable().default(null),
  yearlyGoal: z.number().int().positive().nullable().default(null),
  isExpanded: z.boolean(),
  sortOrder: z.number().int().min(0),
  createdAt: IsoTimestampSchema,
  updatedAt: IsoTimestampSchema
});
export type CounterDto = z.infer<typeof CounterDtoSchema>;

export const CounterSummaryDtoSchema = CounterDtoSchema.extend({
  addedToday: z.number().int(),
  addedThisWeek: z.number().int(),
  addedThisMonth: z.number().int(),
  addedThisYear: z.number().int(),
  latestLog: EventLogDtoSchema.nullable()
});
export type CounterSummaryDto = z.infer<typeof CounterSummaryDtoSchema>;

export const CreateCounterRequestSchema = z.object({
  name: z.string().trim().min(1).max(160),
  lastIncrementAmount: z.number().int().default(10),
  incrementStep: z.number().int().positive().default(1),
  dailyGoal: z.number().int().positive().nullish(),
  weeklyGoal: z.number().int().positive().nullish(),
  monthlyGoal: z.number().int().positive().nullish(),
  yearlyGoal: z.number().int().positive().nullish(),
  isExpanded: z.boolean().default(true),
  sortOrder: z.number().int().min(0).optional()
});
export type CreateCounterRequest = z.infer<typeof CreateCounterRequestSchema>;

export const UpdateCounterRequestSchema = z.object({
  name: z.string().trim().min(1).max(160).optional(),
  lastIncrementAmount: z.number().int().optional(),
  incrementStep: z.number().int().positive().optional(),
  dailyGoal: z.number().int().positive().nullable().optional(),
  weeklyGoal: z.number().int().positive().nullable().optional(),
  monthlyGoal: z.number().int().positive().nullable().optional(),
  yearlyGoal: z.number().int().positive().nullable().optional(),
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
  incrementStep: z.number().int().positive().optional(),
  dailyGoal: z.number().int().positive().nullish(),
  weeklyGoal: z.number().int().positive().nullish(),
  monthlyGoal: z.number().int().positive().nullish(),
  yearlyGoal: z.number().int().positive().nullish(),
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
