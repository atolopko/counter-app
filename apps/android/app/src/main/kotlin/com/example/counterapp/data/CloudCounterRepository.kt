package com.example.counterapp.data

import java.util.TimeZone
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

open class CloudCounterRepository(
    private val apiClient: CounterApiClient,
    private val timezoneOffsetMinutesProvider: () -> Int = { defaultTimezoneOffsetMinutes() },
    private val idempotencyKeyGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    private val exportJsonCodec = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    open suspend fun fetchCounters(dayStartMs: Long): List<CloudCounterSummary> {
        return apiClient.listCounters(dayStartMs = dayStartMs).map { it.toCloudSummary() }
    }

    open suspend fun addCounter(name: String, initialIncrement: Int): CloudCounter {
        val safeIncrement = initialIncrement.coerceAtLeast(1)
        return apiClient.createCounter(
            CreateCounterRequestDto(
                name = name.trim(),
                lastIncrementAmount = safeIncrement
            )
        ).toCloudCounter()
    }

    open suspend fun incrementCounter(counterId: String, amount: Int): CloudIncrementResult {
        val response = apiClient.incrementCounter(
            id = counterId,
            amount = amount,
            idempotencyKey = idempotencyKeyGenerator()
        )
        return CloudIncrementResult(
            counter = response.counter.toCloudCounter(),
            log = response.log.toCloudEventLog(),
            idempotentReplay = response.idempotentReplay
        )
    }

    open suspend fun updateCounter(
        counterId: String,
        name: String? = null,
        lastIncrementAmount: Int? = null,
        isExpanded: Boolean? = null,
        sortOrder: Int? = null
    ): CloudCounter {
        return apiClient.updateCounter(
            id = counterId,
            request = UpdateCounterRequestDto(
                name = name,
                lastIncrementAmount = lastIncrementAmount,
                isExpanded = isExpanded,
                sortOrder = sortOrder
            )
        ).toCloudCounter()
    }

    open suspend fun deleteCounter(counterId: String) {
        apiClient.deleteCounter(counterId)
    }

    open suspend fun undoLastIncrement(counterId: String): CloudUndoResult {
        val response = apiClient.undoCounter(counterId)
        return CloudUndoResult(
            counter = response.counter.toCloudCounter(),
            undoneLog = response.undoneLog?.toCloudEventLog()
        )
    }

    open suspend fun getCounter(counterId: String, dayStartMs: Long? = null): CloudCounterSummary {
        return apiClient.getCounter(id = counterId, dayStartMs = dayStartMs).toCloudSummary()
    }

    open suspend fun getLogsForCounter(counterId: String): List<CloudEventLog> {
        return apiClient.listCounterLogs(counterId).map { it.toCloudEventLog() }
    }

    open suspend fun updateLogAndRecalculate(
        counterId: String,
        logId: String,
        newAmount: Int,
        newTimestampMs: Long
    ): CloudCounter {
        return apiClient.updateCounterLog(
            counterId = counterId,
            logId = logId,
            request = UpdateEventLogRequestDto(
                amountChanged = newAmount,
                timestampMs = newTimestampMs
            )
        ).counter.toCloudCounter()
    }

    open suspend fun deleteLogAndRecalculate(counterId: String, logId: String): CloudCounter {
        return apiClient.deleteCounterLog(counterId = counterId, logId = logId)
            .counter
            .toCloudCounter()
    }

    open suspend fun exportLosslessJson(): String {
        val payload = apiClient.exportJson()
        return exportJsonCodec.encodeToString(payload)
    }

    open suspend fun importLosslessJson(jsonText: String): Map<String, Int> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Import JSON cannot be empty.")
        }
        val payload = try {
            exportJsonCodec.decodeFromString<LosslessExportPayloadDto>(trimmed)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid JSON backup format: ${e.message}", e)
        }
        if (payload.counters.isEmpty()) {
            throw IllegalArgumentException("No counters found in JSON backup.")
        }

        apiClient.importJson(payload)

        val summary = linkedMapOf<String, Int>()
        for (counter in payload.counters) {
            summary[counter.name] = (summary[counter.name] ?: 0) + counter.logs.size
        }
        return summary
    }

    open suspend fun exportLegacyText(): String {
        return apiClient.exportText(
            timezoneOffsetMinutes = timezoneOffsetMinutesProvider()
        ).text
    }

    open suspend fun importLegacyText(text: String): Map<String, Int> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("Import text cannot be empty.")
        }
        val response = apiClient.importText(
            TextImportRequestDto(
                text = trimmed,
                timezoneOffsetMinutes = timezoneOffsetMinutesProvider()
            )
        )
        return response.importedByCounter
    }

    companion object {
        fun defaultTimezoneOffsetMinutes(): Int =
            TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000
    }
}
