package com.example.counterapp.data

import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

open class CloudCounterRepository(
    private val apiClient: CounterApiClient,
    private val idempotencyKeyGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    private val exportJsonCodec = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    open suspend fun fetchCounters(
        dayStartMs: Long,
        weekStartMs: Long? = null,
        monthStartMs: Long? = null,
        yearStartMs: Long? = null
    ): List<CloudCounterSummary> {
        return apiClient.listCounters(
            dayStartMs = dayStartMs,
            weekStartMs = weekStartMs,
            monthStartMs = monthStartMs,
            yearStartMs = yearStartMs
        ).map { it.toCloudSummary() }
    }

    open suspend fun addCounter(
        name: String,
        initialIncrement: Int,
        incrementStep: Int = 1,
        dailyGoal: Int? = null,
        weeklyGoal: Int? = null,
        monthlyGoal: Int? = null,
        yearlyGoal: Int? = null
    ): CloudCounter {
        val safeIncrement = initialIncrement.coerceAtLeast(1)
        val safeStep = incrementStep.coerceAtLeast(1)
        return apiClient.createCounter(
            CreateCounterRequestDto(
                name = name.trim(),
                lastIncrementAmount = safeIncrement,
                incrementStep = safeStep,
                dailyGoal = dailyGoal?.takeIf { it > 0 },
                weeklyGoal = weeklyGoal?.takeIf { it > 0 },
                monthlyGoal = monthlyGoal?.takeIf { it > 0 },
                yearlyGoal = yearlyGoal?.takeIf { it > 0 }
            )
        ).toCloudCounter()
    }

    open suspend fun incrementCounter(
        counterId: String,
        amount: Int,
        timestampMs: Long? = null,
        idempotencyKey: String? = null
    ): CloudIncrementResult {
        val resolvedKey = idempotencyKey?.takeIf { it.isNotBlank() } ?: idempotencyKeyGenerator()
        val response = apiClient.incrementCounter(
            id = counterId,
            amount = amount,
            timestampMs = timestampMs,
            idempotencyKey = resolvedKey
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
        incrementStep: Int? = null,
        isExpanded: Boolean? = null,
        sortOrder: Int? = null,
        dailyGoal: PatchField<Int?> = PatchField.Unchanged,
        weeklyGoal: PatchField<Int?> = PatchField.Unchanged,
        monthlyGoal: PatchField<Int?> = PatchField.Unchanged,
        yearlyGoal: PatchField<Int?> = PatchField.Unchanged
    ): CloudCounter {
        return apiClient.updateCounter(
            id = counterId,
            request = UpdateCounterRequestDto(
                name = name,
                lastIncrementAmount = lastIncrementAmount,
                incrementStep = incrementStep,
                isExpanded = isExpanded,
                sortOrder = sortOrder,
                dailyGoal = dailyGoal,
                weeklyGoal = weeklyGoal,
                monthlyGoal = monthlyGoal,
                yearlyGoal = yearlyGoal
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

    open suspend fun getCounter(
        counterId: String,
        dayStartMs: Long? = null,
        weekStartMs: Long? = null,
        monthStartMs: Long? = null,
        yearStartMs: Long? = null
    ): CloudCounterSummary {
        return apiClient.getCounter(
            id = counterId,
            dayStartMs = dayStartMs,
            weekStartMs = weekStartMs,
            monthStartMs = monthStartMs,
            yearStartMs = yearStartMs
        ).toCloudSummary()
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
}
