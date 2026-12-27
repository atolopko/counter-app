package com.example.counterapp.data.migration

import android.content.Context
import com.example.counterapp.data.Counter
import com.example.counterapp.data.CounterDatabase
import com.example.counterapp.data.EventLog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LegacyDataSnapshot(
    val counterCount: Int,
    val eventCount: Int,
    val earliestTimestampMs: Long?,
    val latestTimestampMs: Long?,
    val hasData: Boolean = counterCount > 0 || eventCount > 0
)

data class LegacyCounterWithLogs(
    val counter: Counter,
    val logs: List<EventLog>
)

data class LegacyRoomDump(
    val counters: List<LegacyCounterWithLogs>
) {
    val totalEventCount: Int
        get() = counters.sumOf { it.logs.size }

    val isEmpty: Boolean
        get() = counters.isEmpty() && totalEventCount == 0
}

interface LegacyLocalDataSource {
    suspend fun inspect(): LegacyDataSnapshot
    suspend fun readAll(): LegacyRoomDump
}

/**
 * Strictly read-only reader for the legacy v1 Room database ("counter_database").
 *
 * Checks whether the SQLite file exists on disk BEFORE opening Room so fresh v2
 * installs never create an empty legacy database file, and never drops, alters,
 * or deletes the user's local Room archive.
 */
class RoomLegacyDataSource(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val databaseName: String = LEGACY_DATABASE_NAME
) : LegacyLocalDataSource {

    private fun legacyDatabaseExists(): Boolean =
        context.applicationContext.getDatabasePath(databaseName).exists()

    override suspend fun inspect(): LegacyDataSnapshot = withContext(ioDispatcher) {
        if (!legacyDatabaseExists()) {
            return@withContext LegacyDataSnapshot(
                counterCount = 0,
                eventCount = 0,
                earliestTimestampMs = null,
                latestTimestampMs = null,
                hasData = false
            )
        }

        val dump = readAllInternal()
        var eventCount = 0
        var earliest: Long? = null
        var latest: Long? = null

        for (entry in dump.counters) {
            for (log in entry.logs) {
                eventCount += 1
                earliest = if (earliest == null) log.timestamp else minOf(earliest, log.timestamp)
                latest = if (latest == null) log.timestamp else maxOf(latest, log.timestamp)
            }
        }

        LegacyDataSnapshot(
            counterCount = dump.counters.size,
            eventCount = eventCount,
            earliestTimestampMs = earliest,
            latestTimestampMs = latest,
            hasData = dump.counters.isNotEmpty() || eventCount > 0
        )
    }

    override suspend fun readAll(): LegacyRoomDump = withContext(ioDispatcher) {
        if (!legacyDatabaseExists()) {
            return@withContext LegacyRoomDump(emptyList())
        }
        readAllInternal()
    }

    private suspend fun readAllInternal(): LegacyRoomDump {
        val db = CounterDatabase.getDatabase(context.applicationContext)
        val counterDao = db.counterDao()
        val eventLogDao = db.eventLogDao()

        val counters = counterDao.getAllCountersList().sortedBy { it.id }
        val entries = counters.map { counter ->
            val logs = eventLogDao
                .getAllLogsForCounterAsc(counter.id)
                .sortedWith(compareBy<EventLog>({ it.timestamp }, { it.id }))
            LegacyCounterWithLogs(counter = counter, logs = logs)
        }
        return LegacyRoomDump(entries)
    }

    companion object {
        const val LEGACY_DATABASE_NAME = "counter_database"
    }
}
