package com.example.counterapp.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// =============================================================================
// API Error Envelope
// =============================================================================

@Serializable
data class ApiErrorDetail(
    val code: String,
    val message: String,
    val details: JsonElement? = null,
    val requestId: String? = null
)

@Serializable
data class ApiErrorEnvelope(
    val error: ApiErrorDetail
)

// =============================================================================
// Users & Auth
// =============================================================================

@Serializable
data class UserDto(
    val id: String,
    val email: String,
    val displayName: String? = null,
    val avatarUrl: String? = null,
    val firebaseUid: String? = null,
    val isAdmin: Boolean = false,
    val isActive: Boolean = true,
    val createdAt: String,
    val updatedAt: String
)

@Serializable
data class MeResponseDto(
    val user: UserDto,
    val authMode: String? = null
)

// =============================================================================
// Counters & Event Logs
// =============================================================================

@Serializable
data class EventLogDto(
    val id: String,
    val counterId: String,
    val seq: Long,
    val timestampMs: Long,
    val occurredAt: String,
    val amountChanged: Int,
    val resultingCount: Int,
    val createdAt: String? = null
)

@Serializable
data class CounterDto(
    val id: String,
    val userId: String,
    val name: String,
    val currentCount: Int,
    val lastIncrementAmount: Int,
    val incrementStep: Int = 1,
    val dailyGoal: Int? = null,
    val weeklyGoal: Int? = null,
    val monthlyGoal: Int? = null,
    val yearlyGoal: Int? = null,
    val isExpanded: Boolean,
    val sortOrder: Int,
    val createdAt: String,
    val updatedAt: String
)

@Serializable
data class CounterSummaryDto(
    val id: String,
    val userId: String,
    val name: String,
    val currentCount: Int,
    val lastIncrementAmount: Int,
    val incrementStep: Int = 1,
    val dailyGoal: Int? = null,
    val weeklyGoal: Int? = null,
    val monthlyGoal: Int? = null,
    val yearlyGoal: Int? = null,
    val isExpanded: Boolean,
    val sortOrder: Int,
    val createdAt: String,
    val updatedAt: String,
    val addedToday: Int = 0,
    val addedThisWeek: Int = 0,
    val addedThisMonth: Int = 0,
    val addedThisYear: Int = 0,
    val latestLog: EventLogDto? = null
)

@Serializable
data class CountersListResponseDto(
    val counters: List<CounterSummaryDto>
)

@Serializable
data class EventLogsListResponseDto(
    val logs: List<EventLogDto>
)

@Serializable
data class CreateCounterRequestDto(
    val name: String,
    val lastIncrementAmount: Int = 10,
    val incrementStep: Int = 1,
    val dailyGoal: Int? = null,
    val weeklyGoal: Int? = null,
    val monthlyGoal: Int? = null,
    val yearlyGoal: Int? = null,
    val isExpanded: Boolean = true,
    val sortOrder: Int? = null
)

/**
 * Tri-state wrapper for nullable PATCH fields so clients can distinguish:
 * - [Unchanged]: omit the key from the JSON payload
 * - [Set]`(null)`: emit explicit JSON `null` to clear the field
 * - [Set]`(value)`: emit the non-null value
 */
sealed interface PatchField<out T> {
    data object Unchanged : PatchField<Nothing>
    data class Set<T>(val value: T) : PatchField<T>
}

data class UpdateCounterRequestDto(
    val name: String? = null,
    val lastIncrementAmount: Int? = null,
    val incrementStep: Int? = null,
    val isExpanded: Boolean? = null,
    val sortOrder: Int? = null,
    val dailyGoal: PatchField<Int?> = PatchField.Unchanged,
    val weeklyGoal: PatchField<Int?> = PatchField.Unchanged,
    val monthlyGoal: PatchField<Int?> = PatchField.Unchanged,
    val yearlyGoal: PatchField<Int?> = PatchField.Unchanged
)

@Serializable
data class IncrementCounterRequestDto(
    val amount: Int,
    val timestampMs: Long? = null,
    val idempotencyKey: String? = null,
    val clientEventId: String? = null
)

@Serializable
data class IncrementCounterResponseDto(
    val counter: CounterDto,
    val log: EventLogDto,
    val idempotentReplay: Boolean = false
)

@Serializable
data class UndoCounterResponseDto(
    val counter: CounterDto,
    val undoneLog: EventLogDto? = null
)

@Serializable
data class UpdateEventLogRequestDto(
    val amountChanged: Int? = null,
    val timestampMs: Long? = null
)

@Serializable
data class UpdateEventLogResponseDto(
    val counter: CounterDto,
    val log: EventLogDto
)

@Serializable
data class DeleteEventLogResponseDto(
    val counter: CounterDto,
    val deletedLogId: String
)

// =============================================================================
// Lossless JSON Backup / Restore
// =============================================================================

@Serializable
data class JsonImportResponseDto(
    val countersImported: Int,
    val eventsImported: Int,
    val counters: List<CounterDto> = emptyList()
)

@Serializable
data class LosslessExportLogDto(
    val seq: Long,
    val timestampMs: Long,
    val amountChanged: Int,
    val resultingCount: Int
)

@Serializable
data class LosslessExportCounterDto(
    val name: String,
    val currentCount: Int,
    val lastIncrementAmount: Int,
    val incrementStep: Int = 1,
    val dailyGoal: Int? = null,
    val weeklyGoal: Int? = null,
    val monthlyGoal: Int? = null,
    val yearlyGoal: Int? = null,
    val isExpanded: Boolean,
    val sortOrder: Int = 0,
    val logs: List<LosslessExportLogDto>
)

@Serializable
data class LosslessExportPayloadDto(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val exportedAtMs: Long,
    val counters: List<LosslessExportCounterDto>
)
