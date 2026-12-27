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
    val isExpanded: Boolean,
    val sortOrder: Int,
    val legacyRoomId: Long? = null,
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
    val isExpanded: Boolean,
    val sortOrder: Int,
    val legacyRoomId: Long? = null,
    val createdAt: String,
    val updatedAt: String,
    val addedToday: Int = 0,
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
    val isExpanded: Boolean = true,
    val sortOrder: Int? = null
)

@Serializable
data class UpdateCounterRequestDto(
    val name: String? = null,
    val lastIncrementAmount: Int? = null,
    val isExpanded: Boolean? = null,
    val sortOrder: Int? = null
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
// Bulk Migration (Room SQLite -> Cloud Postgres)
// =============================================================================

@Serializable
data class MigrationLogInputDto(
    val legacyLogId: Long? = null,
    val timestampMs: Long,
    val amountChanged: Int,
    val resultingCount: Int? = null
)

@Serializable
data class MigrationCounterInputDto(
    val legacyCounterId: Long? = null,
    val name: String,
    val currentCount: Int? = null,
    val lastIncrementAmount: Int = 10,
    val isExpanded: Boolean = true,
    val sortOrder: Int = 0,
    val logs: List<MigrationLogInputDto> = emptyList()
)

@Serializable
data class BulkMigrationRequestDto(
    val clientMigrationId: String? = null,
    val sourceAppVersion: String? = null,
    val sourceDeviceId: String? = null,
    val exportedAtMs: Long? = null,
    val counters: List<MigrationCounterInputDto>
)

@Serializable
data class BulkMigrationResponseDto(
    val idempotentReplay: Boolean? = null,
    val clientMigrationId: String? = null,
    val countersImported: Int? = null,
    val eventsImported: Int? = null,
    val payloadSha256: String? = null,
    val migratedCounters: Int = 0,
    val skippedCounters: Int = 0,
    val migratedLogs: Int = 0,
    val skippedLogs: Int = 0,
    val counters: List<CounterDto> = emptyList()
)

@Serializable
data class JsonImportResponseDto(
    val countersImported: Int,
    val eventsImported: Int,
    val counters: List<CounterDto> = emptyList()
)

// =============================================================================
// Lossless JSON Backup / Restore
// =============================================================================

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

// =============================================================================
// Legacy Text Import / Export
// =============================================================================

@Serializable
data class TextImportRequestDto(
    val text: String,
    val timezoneOffsetMinutes: Int? = null
)

@Serializable
data class TextImportResponseDto(
    val importedByCounter: Map<String, Int>,
    val totalLogsImported: Int
)

@Serializable
data class TextExportResponseDto(
    val text: String
)
