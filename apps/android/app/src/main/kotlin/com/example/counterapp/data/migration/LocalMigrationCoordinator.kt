package com.example.counterapp.data.migration

import com.example.counterapp.data.BulkMigrationRequestDto
import com.example.counterapp.data.BulkMigrationResponseDto
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.EventLog
import com.example.counterapp.data.LosslessExportCounterDto
import com.example.counterapp.data.LosslessExportLogDto
import com.example.counterapp.data.LosslessExportPayloadDto
import com.example.counterapp.data.MigrationCounterInputDto
import com.example.counterapp.data.MigrationLogInputDto
import java.time.Instant
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

fun interface BulkMigrationImporter {
    suspend fun importMigration(request: BulkMigrationRequestDto): BulkMigrationResponseDto
}

data class PendingMigrationInfo(
    val snapshot: LegacyDataSnapshot,
    val isPending: Boolean,
    val alreadyMigratedReceipt: StoredMigrationReceipt?
)

data class MigrationExecutionResult(
    val clientMigrationId: String,
    val countersImported: Int,
    val eventsImported: Int,
    val replayed: Boolean
)

class MigrationVerificationException(message: String) : Exception(message)

class LocalMigrationCoordinator(
    private val legacyDataSource: LegacyLocalDataSource,
    private val stateStore: MigrationStateStore,
    private val importer: BulkMigrationImporter,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    constructor(
        legacyDataSource: LegacyLocalDataSource,
        stateStore: MigrationStateStore,
        apiClient: CounterApiClient,
        clockMs: () -> Long = { System.currentTimeMillis() }
    ) : this(
        legacyDataSource = legacyDataSource,
        stateStore = stateStore,
        importer = BulkMigrationImporter { request -> apiClient.importBulkMigration(request) },
        clockMs = clockMs
    )

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    suspend fun inspectPendingMigration(
        envUrl: String,
        userIdentity: String
    ): PendingMigrationInfo {
        val snapshot = legacyDataSource.inspect()
        val migrated = stateStore.isMigrated(envUrl, userIdentity)
        val receipt = stateStore.getMigrationReceipt(envUrl, userIdentity)
        return PendingMigrationInfo(
            snapshot = snapshot,
            isPending = snapshot.hasData && !migrated,
            alreadyMigratedReceipt = receipt
        )
    }

    fun buildBulkMigrationRequest(
        dump: LegacyRoomDump,
        clientMigrationId: String,
        sourceAppVersion: String? = null,
        exportedAtMs: Long = clockMs()
    ): BulkMigrationRequestDto {
        val sortedCounters = dump.counters.sortedBy { it.counter.id }
        val counterInputs = sortedCounters.mapIndexed { index, entry ->
            val orderedLogs = entry.logs.sortedWith(
                compareBy<EventLog>({ it.timestamp }, { it.id })
            )
            MigrationCounterInputDto(
                legacyCounterId = entry.counter.id,
                name = entry.counter.name,
                currentCount = entry.counter.currentCount,
                lastIncrementAmount = entry.counter.lastIncrementAmount.coerceAtLeast(1),
                isExpanded = entry.counter.isExpanded,
                sortOrder = index,
                logs = orderedLogs.map { log ->
                    MigrationLogInputDto(
                        legacyLogId = log.id,
                        timestampMs = log.timestamp,
                        amountChanged = log.amountChanged,
                        resultingCount = log.resultingCount
                    )
                }
            )
        }

        return BulkMigrationRequestDto(
            clientMigrationId = clientMigrationId,
            sourceAppVersion = sourceAppVersion,
            exportedAtMs = exportedAtMs,
            counters = counterInputs
        )
    }

    fun buildLosslessJsonBackup(
        dump: LegacyRoomDump,
        exportedAtMs: Long = clockMs()
    ): String {
        val sortedCounters = dump.counters.sortedBy { it.counter.id }
        val exportCounters = sortedCounters.mapIndexed { index, entry ->
            val orderedLogs = entry.logs.sortedWith(
                compareBy<EventLog>({ it.timestamp }, { it.id })
            )
            LosslessExportCounterDto(
                name = entry.counter.name,
                currentCount = entry.counter.currentCount,
                lastIncrementAmount = entry.counter.lastIncrementAmount.coerceAtLeast(1),
                isExpanded = entry.counter.isExpanded,
                sortOrder = index,
                logs = orderedLogs.mapIndexed { logIndex, log ->
                    LosslessExportLogDto(
                        seq = (logIndex + 1).toLong(),
                        timestampMs = log.timestamp,
                        amountChanged = log.amountChanged,
                        resultingCount = log.resultingCount
                    )
                }
            )
        }

        val payload = LosslessExportPayloadDto(
            schemaVersion = 1,
            exportedAt = Instant.ofEpochMilli(exportedAtMs).toString(),
            exportedAtMs = exportedAtMs,
            counters = exportCounters
        )
        return prettyJson.encodeToString(payload)
    }

    suspend fun generateLosslessJsonBackup(): String {
        val dump = legacyDataSource.readAll()
        return buildLosslessJsonBackup(dump)
    }

    suspend fun executeMigration(
        envUrl: String,
        userIdentity: String,
        sourceAppVersion: String? = null
    ): MigrationExecutionResult {
        val clientMigrationId = stateStore.getOrCreateMigrationId(envUrl, userIdentity)
        val dump = legacyDataSource.readAll()
        if (dump.isEmpty) {
            return MigrationExecutionResult(
                clientMigrationId = clientMigrationId,
                countersImported = 0,
                eventsImported = 0,
                replayed = false
            )
        }

        val request = buildBulkMigrationRequest(
            dump = dump,
            clientMigrationId = clientMigrationId,
            sourceAppVersion = sourceAppVersion
        )
        val response = importer.importMigration(request)

        val replayed = response.idempotentReplay == true
        val reportedCounters = response.countersImported ?: response.migratedCounters
        val reportedEvents = response.eventsImported ?: response.migratedLogs
        val expectedCounters = dump.counters.size
        val expectedEvents = dump.totalEventCount

        if (!replayed && (reportedCounters != expectedCounters || reportedEvents != expectedEvents)) {
            throw MigrationVerificationException(
                "Server imported $reportedCounters/$expectedCounters counters and " +
                    "$reportedEvents/$expectedEvents events. Local data was not marked migrated; please retry."
            )
        }

        stateStore.markMigrated(
            envUrl = envUrl,
            userIdentity = userIdentity,
            countersImported = reportedCounters,
            eventsImported = reportedEvents,
            migratedAtMs = clockMs()
        )

        return MigrationExecutionResult(
            clientMigrationId = response.clientMigrationId ?: clientMigrationId,
            countersImported = reportedCounters,
            eventsImported = reportedEvents,
            replayed = replayed
        )
    }
}
