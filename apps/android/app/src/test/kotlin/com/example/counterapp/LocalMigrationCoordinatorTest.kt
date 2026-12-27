package com.example.counterapp

import com.example.counterapp.data.BulkMigrationRequestDto
import com.example.counterapp.data.BulkMigrationResponseDto
import com.example.counterapp.data.Counter
import com.example.counterapp.data.EventLog
import com.example.counterapp.data.LosslessExportPayloadDto
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.migration.BulkMigrationImporter
import com.example.counterapp.data.migration.InMemoryMigrationStateStore
import com.example.counterapp.data.migration.LegacyCounterWithLogs
import com.example.counterapp.data.migration.LegacyDataSnapshot
import com.example.counterapp.data.migration.LegacyLocalDataSource
import com.example.counterapp.data.migration.LegacyRoomDump
import com.example.counterapp.data.migration.LocalMigrationCoordinator
import com.example.counterapp.data.migration.MigrationVerificationException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LocalMigrationCoordinatorTest {

    private class FakeLegacyDataSource(
        private val dump: LegacyRoomDump
    ) : LegacyLocalDataSource {
        override suspend fun inspect(): LegacyDataSnapshot {
            val allLogs = dump.counters.flatMap { it.logs }
            return LegacyDataSnapshot(
                counterCount = dump.counters.size,
                eventCount = allLogs.size,
                earliestTimestampMs = allLogs.minOfOrNull { it.timestamp },
                latestTimestampMs = allLogs.maxOfOrNull { it.timestamp },
                hasData = dump.counters.isNotEmpty() || allLogs.isNotEmpty()
            )
        }

        override suspend fun readAll(): LegacyRoomDump = dump
    }

    private fun sampleDumpWithTieBreakTimestamps(): LegacyRoomDump {
        val counter2 = Counter(
            id = 2L,
            name = "Water",
            currentCount = 300,
            lastIncrementAmount = 0, // intentionally invalid <= 0 to verify clamping to >= 1
            isExpanded = false
        )
        val counter1 = Counter(
            id = 1L,
            name = "Pushups",
            currentCount = 35,
            lastIncrementAmount = 10,
            isExpanded = true
        )

        // Intentionally shuffled to verify (timestamp ASC, id ASC) tie-break ordering
        val pushupLogs = listOf(
            EventLog(id = 12L, counterId = 1L, timestamp = 1_700_000_000_555L, amountChanged = 15, resultingCount = 35),
            EventLog(id = 10L, counterId = 1L, timestamp = 1_700_000_000_123L, amountChanged = 10, resultingCount = 10),
            EventLog(id = 11L, counterId = 1L, timestamp = 1_700_000_000_123L, amountChanged = 10, resultingCount = 20)
        )
        val waterLogs = listOf(
            EventLog(id = 20L, counterId = 2L, timestamp = 1_700_000_100_999L, amountChanged = 300, resultingCount = 300)
        )

        return LegacyRoomDump(
            counters = listOf(
                LegacyCounterWithLogs(counter = counter2, logs = waterLogs),
                LegacyCounterWithLogs(counter = counter1, logs = pushupLogs)
            )
        )
    }

    @Test
    fun preservesExactMillisecondTimestampsAndTieBreakOrdering() {
        val dump = sampleDumpWithTieBreakTimestamps()
        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(dump),
            stateStore = InMemoryMigrationStateStore(),
            importer = BulkMigrationImporter { error("Not called") },
            clockMs = { 1_750_000_000_000L }
        )

        val request = coordinator.buildBulkMigrationRequest(
            dump = dump,
            clientMigrationId = "mig-uuid-1",
            sourceAppVersion = "2.0.0"
        )

        assertEquals("mig-uuid-1", request.clientMigrationId)
        assertEquals("2.0.0", request.sourceAppVersion)
        assertEquals(1_750_000_000_000L, request.exportedAtMs)
        assertEquals(2, request.counters.size)

        // Counters sorted by legacy Room ID (1 then 2), with sequential sortOrder
        val first = request.counters[0]
        assertEquals(1L, first.legacyCounterId)
        assertEquals("Pushups", first.name)
        assertEquals(35, first.currentCount)
        assertEquals(10, first.lastIncrementAmount)
        assertTrue(first.isExpanded)
        assertEquals(0, first.sortOrder)
        assertEquals(listOf(10L, 11L, 12L), first.logs.map { it.legacyLogId })
        assertEquals(
            listOf(1_700_000_000_123L, 1_700_000_000_123L, 1_700_000_000_555L),
            first.logs.map { it.timestampMs }
        )
        assertEquals(listOf(10, 10, 15), first.logs.map { it.amountChanged })
        assertEquals(listOf(10, 20, 35), first.logs.map { it.resultingCount })

        val second = request.counters[1]
        assertEquals(2L, second.legacyCounterId)
        assertEquals("Water", second.name)
        assertEquals(1, second.lastIncrementAmount) // clamped from 0 -> 1
        assertFalse(second.isExpanded)
        assertEquals(1, second.sortOrder)
        assertEquals(listOf(1_700_000_100_999L), second.logs.map { it.timestampMs })
    }

    @Test
    fun idempotentRetryReusesExactClientMigrationIdAndHandlesServerReplay() = runTest {
        val dump = sampleDumpWithTieBreakTimestamps()
        var generatedCounter = 0
        val stateStore = InMemoryMigrationStateStore(idGenerator = { "mig-fixed-${++generatedCounter}" })
        val seenRequests = mutableListOf<BulkMigrationRequestDto>()
        var attempt = 0

        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(dump),
            stateStore = stateStore,
            importer = BulkMigrationImporter { req ->
                seenRequests += req
                attempt += 1
                if (attempt == 1) {
                    throw IOException("Simulated network drop after server commit")
                }
                BulkMigrationResponseDto(
                    idempotentReplay = true,
                    clientMigrationId = req.clientMigrationId,
                    countersImported = 2,
                    eventsImported = 4,
                    migratedCounters = 2,
                    migratedLogs = 4
                )
            },
            clockMs = { 1_760_000_000_000L }
        )

        // First attempt fails mid-flight -> must NOT be marked migrated
        try {
            coordinator.executeMigration(
                envUrl = ServerConfig.CLOUD_PROD_URL,
                userIdentity = "atolopko@gmail.com",
                sourceAppVersion = "2.0.0"
            )
            fail("Expected IOException on first attempt")
        } catch (_: IOException) {
            // expected
        }
        assertFalse(stateStore.isMigrated(ServerConfig.CLOUD_PROD_URL, "atolopko@gmail.com"))

        // Retry reuses the EXACT same clientMigrationId and handles idempotentReplay=true cleanly
        val result = coordinator.executeMigration(
            envUrl = ServerConfig.CLOUD_PROD_URL,
            userIdentity = "atolopko@gmail.com",
            sourceAppVersion = "2.0.0"
        )

        assertEquals(2, seenRequests.size)
        assertEquals("mig-fixed-1", seenRequests[0].clientMigrationId)
        assertEquals("mig-fixed-1", seenRequests[1].clientMigrationId)
        assertEquals("mig-fixed-1", result.clientMigrationId)
        assertEquals(2, result.countersImported)
        assertEquals(4, result.eventsImported)
        assertTrue(result.replayed)

        assertTrue(stateStore.isMigrated(ServerConfig.CLOUD_PROD_URL, "atolopko@gmail.com"))
        val receipt = stateStore.getMigrationReceipt(ServerConfig.CLOUD_PROD_URL, "atolopko@gmail.com")
        assertNotNull(receipt)
        assertEquals("mig-fixed-1", receipt!!.clientMigrationId)
        assertEquals(2, receipt.countersImported)
        assertEquals(4, receipt.eventsImported)
        assertEquals(1_760_000_000_000L, receipt.migratedAtMs)
    }

    @Test
    fun throwsVerificationErrorAndDoesNotMarkMigratedWhenCountsMismatch() = runTest {
        val dump = sampleDumpWithTieBreakTimestamps()
        val stateStore = InMemoryMigrationStateStore(idGenerator = { "mig-mismatch" })

        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(dump),
            stateStore = stateStore,
            importer = BulkMigrationImporter { req ->
                BulkMigrationResponseDto(
                    idempotentReplay = false,
                    clientMigrationId = req.clientMigrationId,
                    countersImported = 2,
                    eventsImported = 3 // missing 1 event
                )
            }
        )

        try {
            coordinator.executeMigration(
                envUrl = ServerConfig.CLOUD_PROD_URL,
                userIdentity = "atolopko@gmail.com"
            )
            fail("Expected MigrationVerificationException")
        } catch (_: MigrationVerificationException) {
            // expected
        }

        assertFalse(stateStore.isMigrated(ServerConfig.CLOUD_PROD_URL, "atolopko@gmail.com"))
    }

    @Test
    fun perEnvironmentAndPerUserIsolationDoesNotSuppressProdMigration() = runTest {
        val dump = sampleDumpWithTieBreakTimestamps()
        var seq = 0
        val stateStore = InMemoryMigrationStateStore(idGenerator = { "mig-${++seq}" })

        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(dump),
            stateStore = stateStore,
            importer = BulkMigrationImporter { req ->
                BulkMigrationResponseDto(
                    idempotentReplay = false,
                    clientMigrationId = req.clientMigrationId,
                    countersImported = req.counters.size,
                    eventsImported = req.counters.sumOf { it.logs.size }
                )
            }
        )

        // Migrate against Cloud DEV first
        val devResult = coordinator.executeMigration(
            envUrl = "${ServerConfig.CLOUD_DEV_URL}/",
            userIdentity = "Atolopko@Gmail.com"
        )
        assertFalse(devResult.replayed)

        // DEV is now migrated (even with different casing / no trailing slash)
        val devInfo = coordinator.inspectPendingMigration(
            envUrl = ServerConfig.CLOUD_DEV_URL,
            userIdentity = "atolopko@gmail.com"
        )
        assertFalse(devInfo.isPending)
        assertNotNull(devInfo.alreadyMigratedReceipt)

        // Cloud PROD must STILL be pending for the same user!
        val prodInfo = coordinator.inspectPendingMigration(
            envUrl = ServerConfig.CLOUD_PROD_URL,
            userIdentity = "atolopko@gmail.com"
        )
        assertTrue(prodInfo.isPending)
        assertNull(prodInfo.alreadyMigratedReceipt)

        // Local must STILL be pending too!
        val localInfo = coordinator.inspectPendingMigration(
            envUrl = ServerConfig.DEFAULT_LOCAL_URL,
            userIdentity = "atolopko@gmail.com"
        )
        assertTrue(localInfo.isPending)

        // Different user on DEV must STILL be pending!
        val otherUserDevInfo = coordinator.inspectPendingMigration(
            envUrl = ServerConfig.CLOUD_DEV_URL,
            userIdentity = "other@example.com"
        )
        assertTrue(otherUserDevInfo.isPending)

        // Distinct migration IDs per environment
        val devId = stateStore.getOrCreateMigrationId(ServerConfig.CLOUD_DEV_URL, "atolopko@gmail.com")
        val prodId = stateStore.getOrCreateMigrationId(ServerConfig.CLOUD_PROD_URL, "atolopko@gmail.com")
        assertNotEquals(devId, prodId)
    }

    @Test
    fun buildsLosslessJsonBackupWithExactMillisecondTimestampsAndMetadata() {
        val dump = sampleDumpWithTieBreakTimestamps()
        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(dump),
            stateStore = InMemoryMigrationStateStore(),
            importer = BulkMigrationImporter { error("Not called") },
            clockMs = { 1_750_000_000_789L }
        )

        val jsonText = coordinator.buildLosslessJsonBackup(dump)
        val parsed = Json.decodeFromString<LosslessExportPayloadDto>(jsonText)

        assertEquals(1, parsed.schemaVersion)
        assertEquals(1_750_000_000_789L, parsed.exportedAtMs)
        assertTrue(parsed.exportedAt.endsWith("Z"))
        assertEquals(2, parsed.counters.size)

        val pushups = parsed.counters[0]
        assertEquals("Pushups", pushups.name)
        assertEquals(35, pushups.currentCount)
        assertEquals(10, pushups.lastIncrementAmount)
        assertTrue(pushups.isExpanded)
        assertEquals(0, pushups.sortOrder)
        assertEquals(listOf(1L, 2L, 3L), pushups.logs.map { it.seq })
        assertEquals(
            listOf(1_700_000_000_123L, 1_700_000_000_123L, 1_700_000_000_555L),
            pushups.logs.map { it.timestampMs }
        )
        assertEquals(listOf(10, 10, 15), pushups.logs.map { it.amountChanged })
        assertEquals(listOf(10, 20, 35), pushups.logs.map { it.resultingCount })

        val water = parsed.counters[1]
        assertEquals("Water", water.name)
        assertEquals(300, water.currentCount)
        assertEquals(1, water.lastIncrementAmount)
        assertFalse(water.isExpanded)
        assertEquals(1, water.sortOrder)
        assertEquals(listOf(1_700_000_100_999L), water.logs.map { it.timestampMs })
    }

    @Test
    fun emptyLocalRoomDbReturnsNoPendingMigrationAndDoesNotCallApi() = runTest {
        var apiCalled = false
        val coordinator = LocalMigrationCoordinator(
            legacyDataSource = FakeLegacyDataSource(LegacyRoomDump(emptyList())),
            stateStore = InMemoryMigrationStateStore(),
            importer = BulkMigrationImporter {
                apiCalled = true
                error("Should not be called for empty DB")
            }
        )

        val info = coordinator.inspectPendingMigration(
            envUrl = ServerConfig.CLOUD_PROD_URL,
            userIdentity = "atolopko@gmail.com"
        )
        assertFalse(info.snapshot.hasData)
        assertEquals(0, info.snapshot.counterCount)
        assertEquals(0, info.snapshot.eventCount)
        assertNull(info.snapshot.earliestTimestampMs)
        assertNull(info.snapshot.latestTimestampMs)
        assertFalse(info.isPending)

        val result = coordinator.executeMigration(
            envUrl = ServerConfig.CLOUD_PROD_URL,
            userIdentity = "atolopko@gmail.com"
        )
        assertFalse(apiCalled)
        assertEquals(0, result.countersImported)
        assertEquals(0, result.eventsImported)
    }
}
