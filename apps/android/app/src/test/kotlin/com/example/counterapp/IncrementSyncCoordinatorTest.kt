package com.example.counterapp

import com.example.counterapp.auth.SignedInGoogleUser
import com.example.counterapp.data.AndroidAuthMode
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.CloudIncrementResult
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.data.sync.CancelPendingOutcome
import com.example.counterapp.data.sync.FilePendingIncrementStore
import com.example.counterapp.data.sync.InMemoryPendingIncrementStore
import com.example.counterapp.data.sync.IncrementSyncCoordinator
import com.example.counterapp.data.sync.PendingIncrement
import com.example.counterapp.data.sync.PendingIncrementStore
import com.example.counterapp.data.sync.PermanentSyncError
import com.example.counterapp.data.sync.SyncStatus
import com.example.counterapp.data.sync.buildSyncScopeKey
import com.example.counterapp.data.sync.defaultRetryBackoffMs
import com.example.counterapp.data.sync.resolveActiveSyncScopeKey
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IncrementSyncCoordinatorTest {

    private data class RecordedIncrementCall(
        val counterId: String,
        val amount: Int,
        val timestampMs: Long?,
        val idempotencyKey: String?
    )

    private class ScriptedIncrementRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        val calls = mutableListOf<RecordedIncrementCall>()
        var handler: suspend (RecordedIncrementCall) -> CloudIncrementResult = { call ->
            defaultResult(call)
        }

        override suspend fun incrementCounter(
            counterId: String,
            amount: Int,
            timestampMs: Long?,
            idempotencyKey: String?
        ): CloudIncrementResult {
            val call = RecordedIncrementCall(counterId, amount, timestampMs, idempotencyKey)
            calls += call
            return handler(call)
        }

        companion object {
            fun defaultResult(
                call: RecordedIncrementCall,
                resultingCount: Int = call.amount,
                idempotentReplay: Boolean = false
            ): CloudIncrementResult = CloudIncrementResult(
                counter = CloudCounter(
                    id = call.counterId,
                    name = "Test",
                    currentCount = resultingCount,
                    lastIncrementAmount = call.amount.coerceAtLeast(1)
                ),
                log = CloudEventLog(
                    id = "srv-${call.idempotencyKey}",
                    counterId = call.counterId,
                    seq = 1L,
                    timestamp = call.timestampMs ?: 0L,
                    amountChanged = call.amount,
                    resultingCount = resultingCount
                ),
                idempotentReplay = idempotentReplay
            )
        }
    }

    @Test
    fun buildSyncScopeKeyAndResolveActiveScopeIsolateEnvironmentsAndAccounts() {
        val prodConfig = ServerConfig(
            baseUrl = ServerConfig.CLOUD_PROD_URL + "/",
            authMode = AndroidAuthMode.FIREBASE
        )
        val devConfig = ServerConfig(
            baseUrl = ServerConfig.CLOUD_DEV_URL,
            authMode = AndroidAuthMode.FIREBASE
        )
        val localDevConfig = ServerConfig(
            baseUrl = ServerConfig.DEFAULT_LOCAL_URL,
            authMode = AndroidAuthMode.DEV,
            devEmail = "  Alice@Example.com "
        )
        val userA = SignedInGoogleUser(uid = "uid-a", email = "Alice@Example.com", displayName = "Alice", photoUrl = null)
        val userB = SignedInGoogleUser(uid = "uid-b", email = "bob@example.com", displayName = "Bob", photoUrl = null)
        val uidOnlyUser = SignedInGoogleUser(uid = "UidCase123", email = "  ", displayName = null, photoUrl = null)

        assertEquals("${ServerConfig.CLOUD_PROD_URL}|firebase:alice@example.com", buildSyncScopeKey(prodConfig, userA))
        assertEquals("${ServerConfig.CLOUD_DEV_URL}|firebase:alice@example.com", buildSyncScopeKey(devConfig, userA))
        assertEquals("${ServerConfig.CLOUD_PROD_URL}|firebase:bob@example.com", buildSyncScopeKey(prodConfig, userB))
        assertEquals("${ServerConfig.CLOUD_PROD_URL}|firebase:UidCase123", buildSyncScopeKey(prodConfig, uidOnlyUser))
        assertEquals("${ServerConfig.DEFAULT_LOCAL_URL}|dev:alice@example.com", buildSyncScopeKey(localDevConfig, null))

        // Signed-out Firebase resolves to null active scope
        assertNull(resolveActiveSyncScopeKey(prodConfig, null))
        assertEquals(
            "${ServerConfig.DEFAULT_LOCAL_URL}|dev:alice@example.com",
            resolveActiveSyncScopeKey(localDevConfig, null)
        )
    }

    @Test
    fun defaultRetryBackoffBoundsExponentialDelays() {
        assertEquals(2_000L, defaultRetryBackoffMs(1))
        assertEquals(4_000L, defaultRetryBackoffMs(2))
        assertEquals(8_000L, defaultRetryBackoffMs(3))
        assertEquals(16_000L, defaultRetryBackoffMs(4))
        assertEquals(30_000L, defaultRetryBackoffMs(5))
        assertEquals(30_000L, defaultRetryBackoffMs(20))
    }

    @Test
    fun fileStorePersistsAtomicallyAndReloadsAcrossSimulatedRestart() = runTest {
        val tempDir = Files.createTempDirectory("pending-store-test").toFile()
        try {
            val queueFile = File(tempDir, "pending_increments.json")
            val repo1 = ScriptedIncrementRepository().apply {
                handler = { throw IOException("Offline") }
            }
            var idSeq = 0
            val store1 = FilePendingIncrementStore(queueFile)
            val coordinator1 = IncrementSyncCoordinator(
                repository = repo1,
                store = store1,
                scope = backgroundScope,
                activeScopeProvider = { "prod|firebase:a@example.com" },
                idGenerator = { "evt-${++idSeq}" },
                clock = { 1_700_000_000_000L + idSeq * 100L }
            )

            coordinator1.enqueue("prod|firebase:a@example.com", "c-1", 10, timestampMs = 1_700_000_000_111L)
            coordinator1.enqueue("prod|firebase:a@example.com", "c-1", 25, timestampMs = 1_700_000_000_222L)
            runCurrent()

            assertTrue(queueFile.exists())
            assertFalse(File(tempDir, "pending_increments.json.tmp").exists())
            assertTrue(coordinator1.getSyncStatus("prod|firebase:a@example.com") is SyncStatus.PendingRetry)

            // Simulate app restart with a fresh FilePendingIncrementStore + Coordinator
            val repo2 = ScriptedIncrementRepository()
            val store2 = FilePendingIncrementStore(queueFile)
            val reloadedItems = store2.loadAll()
            assertEquals(2, reloadedItems.size)
            assertEquals("evt-1", reloadedItems[0].clientEventId)
            assertEquals(1_700_000_000_111L, reloadedItems[0].timestampMs)
            assertEquals(1, reloadedItems[0].retryCount)
            assertEquals("Offline", reloadedItems[0].lastError)
            assertEquals("evt-2", reloadedItems[1].clientEventId)
            assertEquals(25, reloadedItems[1].amount)

            val coordinator2 = IncrementSyncCoordinator(
                repository = repo2,
                store = store2,
                scope = backgroundScope,
                activeScopeProvider = { "prod|firebase:a@example.com" }
            )
            assertEquals(
                SyncStatus.PendingRetry(pendingCount = 2, lastError = "Offline"),
                coordinator2.getSyncStatus("prod|firebase:a@example.com")
            )

            coordinator2.flushAndAwait("prod|firebase:a@example.com")
            assertEquals(2, repo2.calls.size)
            assertEquals("evt-1", repo2.calls[0].idempotencyKey)
            assertEquals(1_700_000_000_111L, repo2.calls[0].timestampMs)
            assertEquals("evt-2", repo2.calls[1].idempotencyKey)
            assertEquals(1_700_000_000_222L, repo2.calls[1].timestampMs)
            assertEquals(SyncStatus.Saved, coordinator2.getSyncStatus("prod|firebase:a@example.com"))
            assertTrue(store2.loadAll().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun drainsInStrictFifoOrderWithExactTimestampsAndStableIdempotencyKeys() = runTest {
        val gate1 = CompletableDeferred<Unit>()
        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                if (call.idempotencyKey == "evt-1") {
                    gate1.await()
                }
                ScriptedIncrementRepository.defaultResult(call)
            }
        }
        val store = InMemoryPendingIncrementStore()
        var seq = 0
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-${++seq}" }
        )

        coordinator.enqueue("scope-1", "c-1", 5, timestampMs = 1000L)
        coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 2000L)
        coordinator.enqueue("scope-1", "c-2", 15, timestampMs = 3000L)
        runCurrent()

        // Only item 1 should be dispatched while in-flight (single-flight FIFO)
        assertEquals(1, repo.calls.size)
        assertEquals("evt-1", repo.calls[0].idempotencyKey)
        assertEquals(SyncStatus.Syncing(3), coordinator.getSyncStatus("scope-1"))

        gate1.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("evt-1", "evt-2", "evt-3"), repo.calls.map { it.idempotencyKey })
        assertEquals(listOf(1000L, 2000L, 3000L), repo.calls.map { it.timestampMs })
        assertEquals(listOf(5, 10, 15), repo.calls.map { it.amount })
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun transientFailuresTransitionStatusAndRetryWithExponentialBackoffUntilSaved() = runTest(StandardTestDispatcher()) {
        var attempts = 0
        val observedDelays = mutableListOf<Long>()
        val observedStatuses = mutableListOf<SyncStatus>()

        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                attempts += 1
                when (attempts) {
                    1 -> throw IOException("Connection reset")
                    2 -> throw ApiClientException(503, "UNAVAILABLE", "Service unavailable")
                    else -> ScriptedIncrementRepository.defaultResult(call)
                }
            }
        }
        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-retry" },
            delayFn = { ms ->
                observedDelays += ms
                kotlinx.coroutines.delay(ms)
            }
        )

        val statusJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.observeSyncStatus("scope-1").collect { observedStatuses += it }
        }

        coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 5000L)
        runCurrent()

        assertEquals(1, attempts)
        assertEquals(SyncStatus.PendingRetry(1, "Connection reset"), coordinator.getSyncStatus("scope-1"))
        assertEquals(1, store.loadAll().single().retryCount)
        assertEquals(listOf(2_000L), observedDelays)

        // First backoff fires at 2s -> 503 -> retryCount=2 -> schedules 4s backoff
        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(SyncStatus.PendingRetry(1, "Service unavailable"), coordinator.getSyncStatus("scope-1"))
        assertEquals(2, store.loadAll().single().retryCount)
        assertEquals(listOf(2_000L, 4_000L), observedDelays)

        // Second backoff fires at +4s -> succeeds -> Saved
        advanceTimeBy(4_000L)
        runCurrent()
        assertEquals(3, attempts)
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
        assertTrue(store.loadAll().isEmpty())
        // Same stable idempotency key across all 3 attempts
        assertEquals(listOf("evt-retry", "evt-retry", "evt-retry"), repo.calls.map { it.idempotencyKey })

        // Verify transition sequence includes Saved -> Syncing -> PendingRetry -> Syncing -> PendingRetry -> Syncing -> Saved
        assertEquals(SyncStatus.Saved, observedStatuses.first())
        assertTrue(observedStatuses.any { it is SyncStatus.Syncing })
        assertTrue(observedStatuses.any { it == SyncStatus.PendingRetry(1, "Connection reset") })
        assertTrue(observedStatuses.any { it == SyncStatus.PendingRetry(1, "Service unavailable") })
        assertEquals(SyncStatus.Saved, observedStatuses.last())

        statusJob.cancel()
    }

    @Test
    fun permanentClientErrorsEvictBadItemWithoutBlockingSubsequentItems() = runTest {
        val permanentErrors = mutableListOf<PermanentSyncError>()
        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                when (call.counterId) {
                    "c-deleted" -> throw ApiClientException(404, "NOT_FOUND", "Counter not found")
                    "c-bad" -> throw ApiClientException(400, "VALIDATION_ERROR", "Invalid amount")
                    "c-conflict" -> throw ApiClientException(409, "CONFLICT", "Conflict")
                    else -> ScriptedIncrementRepository.defaultResult(call)
                }
            }
        }
        val store = InMemoryPendingIncrementStore()
        var seq = 0
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-${++seq}" }
        )
        val errJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.permanentErrors.collect { permanentErrors += it }
        }

        coordinator.enqueue("scope-1", "c-deleted", 10, timestampMs = 1000L)
        coordinator.enqueue("scope-1", "c-bad", 0, timestampMs = 2000L)
        coordinator.enqueue("scope-1", "c-conflict", 5, timestampMs = 3000L)
        coordinator.enqueue("scope-1", "c-valid", 20, timestampMs = 4000L)
        advanceUntilIdle()

        assertEquals(listOf("c-deleted", "c-bad", "c-conflict", "c-valid"), repo.calls.map { it.counterId })
        assertEquals(listOf(404, 400, 409), permanentErrors.map { it.statusCode })
        assertEquals(listOf("evt-1", "evt-2", "evt-3"), permanentErrors.map { it.item.clientEventId })
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
        assertTrue(store.loadAll().isEmpty())

        errJob.cancel()
    }

    @Test
    fun strictScopeIsolationPreventsDevItemsFromDrainingInProdScope() = runTest {
        val devScope = "${ServerConfig.CLOUD_DEV_URL}|dev:alice@example.com"
        val prodScope = "${ServerConfig.CLOUD_PROD_URL}|firebase:alice@example.com"
        var activeScope: String? = devScope

        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                if (activeScope == devScope) {
                    throw IOException("Dev offline")
                }
                ScriptedIncrementRepository.defaultResult(call)
            }
        }
        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { activeScope },
            idGenerator = { "dev-evt-1" }
        )

        // Enqueue in DEV while offline -> PendingRetry in DEV
        coordinator.enqueue(devScope, "c-dev", 10, timestampMs = 1000L)
        runCurrent()
        assertEquals(1, repo.calls.size)
        assertTrue(coordinator.getSyncStatus(devScope) is SyncStatus.PendingRetry)

        // Switch active scope to PROD and cancel non-PROD retries
        activeScope = prodScope
        coordinator.cancelRetriesExcept(prodScope)

        // PROD sync status is Saved, pending list for PROD is empty
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus(prodScope))
        assertTrue(coordinator.getPendingForScope(prodScope).isEmpty())

        // Advancing time past DEV backoff and flushing PROD must NEVER drain DEV item into PROD
        coordinator.flushAndAwait(prodScope)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, repo.calls.size) // Still only the original failed DEV attempt
        assertEquals(1, coordinator.getPendingForScope(devScope).size)

        // Switching back to DEV flushes DEV item cleanly
        repo.handler = { call -> ScriptedIncrementRepository.defaultResult(call) }
        activeScope = devScope
        coordinator.flushAndAwait(devScope)
        assertEquals(2, repo.calls.size)
        assertEquals("dev-evt-1", repo.calls[1].idempotencyKey)
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus(devScope))
    }

    @Test
    fun cancelLatestPendingDistinguishesUnsentVsInFlightItems() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                if (call.idempotencyKey == "evt-1") {
                    gate.await()
                }
                ScriptedIncrementRepository.defaultResult(call)
            }
        }
        val store = InMemoryPendingIncrementStore()
        var seq = 0
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-${++seq}" }
        )

        coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 1000L)
        coordinator.enqueue("scope-1", "c-1", 20, timestampMs = 2000L)
        runCurrent()

        // evt-1 is in-flight, evt-2 is unsent -> cancelling latest cancels evt-2 locally!
        val firstCancel = coordinator.cancelLatestPendingForCounter("scope-1", "c-1")
        assertTrue(firstCancel is CancelPendingOutcome.CancelledLocally)
        assertEquals("evt-2", (firstCancel as CancelPendingOutcome.CancelledLocally).cancelled.clientEventId)

        // Now latest remaining for c-1 is evt-1 which IS in-flight -> returns InFlight
        val secondCancel = coordinator.cancelLatestPendingForCounter("scope-1", "c-1")
        assertTrue(secondCancel is CancelPendingOutcome.InFlight)
        assertEquals("evt-1", (secondCancel as CancelPendingOutcome.InFlight).item.clientEventId)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("evt-1"), repo.calls.map { it.idempotencyKey })
        assertEquals(CancelPendingOutcome.NonePending, coordinator.cancelLatestPendingForCounter("scope-1", "c-1"))
    }

    @Test
    fun http403And422AreTreatedAsPermanentErrorsWithoutRetryingIndefinitely() = runTest {
        val permanentErrors = mutableListOf<PermanentSyncError>()
        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                when (call.counterId) {
                    "c-forbidden" -> throw ApiClientException(403, "ACCESS_DENIED", "Account disabled")
                    "c-unprocessable" -> throw ApiClientException(422, "UNPROCESSABLE", "Invalid payload")
                    else -> ScriptedIncrementRepository.defaultResult(call)
                }
            }
        }
        val store = InMemoryPendingIncrementStore()
        var seq = 0
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-${++seq}" }
        )
        val errJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.permanentErrors.collect { permanentErrors += it }
        }

        coordinator.enqueue("scope-1", "c-forbidden", 10, timestampMs = 1000L)
        coordinator.enqueue("scope-1", "c-unprocessable", 5, timestampMs = 2000L)
        coordinator.enqueue("scope-1", "c-ok", 1, timestampMs = 3000L)
        advanceUntilIdle()

        assertEquals(listOf(403, 422), permanentErrors.map { it.statusCode })
        assertEquals(listOf("c-forbidden", "c-unprocessable", "c-ok"), repo.calls.map { it.counterId })
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
        assertTrue(store.loadAll().isEmpty())

        errJob.cancel()
    }

    @Test
    fun droppedInFlightItemThatFailsTransientlyDoesNotStrandSubsequentQueuedItems() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = ScriptedIncrementRepository().apply {
            handler = { call ->
                if (call.counterId == "c-1") {
                    gate.await()
                    throw IOException("Network hiccup on deleted counter")
                }
                ScriptedIncrementRepository.defaultResult(call)
            }
        }
        val store = InMemoryPendingIncrementStore()
        var seq = 0
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-${++seq}" }
        )

        coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 1000L)
        coordinator.enqueue("scope-1", "c-2", 20, timestampMs = 2000L)
        runCurrent()

        // Drop c-1 while evt-1 is in-flight
        coordinator.dropPendingForCounter("scope-1", "c-1")
        // Release evt-1 to fail transiently -> drain loop must continue and flush c-2!
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("c-1", "c-2"), repo.calls.map { it.counterId })
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
        assertTrue(store.loadAll().isEmpty())
    }

    @Test
    fun persistFailureRollsBackEnqueueAndNeverLeavesUiStuckInSyncingDuringDrain() = runTest {
        var failNextSave = true
        val flakyStore = object : PendingIncrementStore {
            private var items: List<PendingIncrement> = emptyList()
            override fun loadAll(): List<PendingIncrement> = items
            override fun saveAll(items: List<PendingIncrement>) {
                if (failNextSave) {
                    throw IOException("Disk full")
                }
                this.items = items
            }
        }
        val repo = ScriptedIncrementRepository()
        val coordinator = IncrementSyncCoordinator(
            repository = repo,
            store = flakyStore,
            scope = this,
            activeScopeProvider = { "scope-1" },
            idGenerator = { "evt-1" }
        )

        // 1. Failing persist during enqueue rolls back queue and keeps status Saved
        var threw = false
        try {
            coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 1000L)
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(coordinator.getPendingForScope("scope-1").isEmpty())
        assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))

        // 2. Enqueue succeeds, then persist fails during drain -> status must NOT stay stuck in Syncing
        failNextSave = false
        val gate = CompletableDeferred<Unit>()
        repo.handler = { call ->
            gate.await()
            throw IOException("Transient HTTP error")
        }
        coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 2000L)
        runCurrent()
        assertEquals(SyncStatus.Syncing(1), coordinator.getSyncStatus("scope-1"))

        failNextSave = true
        gate.complete(Unit)
        advanceUntilIdle()

        val status = coordinator.getSyncStatus("scope-1")
        assertTrue("Expected PendingRetry instead of stuck Syncing, got $status", status is SyncStatus.PendingRetry)
    }

    @Test
    fun fileStoreWithBackgroundExecutorPersistsDurablyBeforeHttpDispatch() = runTest {
        val tempDir = Files.createTempDirectory("pending-store-async-test").toFile()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val queueFile = File(tempDir, "pending_increments.json")
            var fileExistedAtHttpDispatch = false
            val repo = ScriptedIncrementRepository().apply {
                handler = { call ->
                    fileExistedAtHttpDispatch = queueFile.exists()
                    ScriptedIncrementRepository.defaultResult(call)
                }
            }
            val store = FilePendingIncrementStore(queueFile, writeExecutor = executor)
            val coordinator = IncrementSyncCoordinator(
                repository = repo,
                store = store,
                scope = backgroundScope,
                activeScopeProvider = { "scope-1" },
                idGenerator = { "evt-async-1" }
            )

            coordinator.enqueue("scope-1", "c-1", 10, timestampMs = 1_700_000_000_000L)
            coordinator.awaitCurrentDrain("scope-1")

            assertTrue(fileExistedAtHttpDispatch)
            assertEquals(SyncStatus.Saved, coordinator.getSyncStatus("scope-1"))
            assertTrue(store.loadAll().isEmpty())
        } finally {
            executor.shutdownNow()
            tempDir.deleteRecursively()
        }
    }
}
