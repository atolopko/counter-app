package com.example.counterapp

import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudCounterSummary
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.CloudIncrementResult
import com.example.counterapp.data.CloudUndoResult
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.ui.DataTransferFormat
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.ImportStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val dayStartMs = 1_700_000_000_000L

    private lateinit var fakeRepo: FakeCloudCounterRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeCloudCounterRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsCountersOnInitAndUpdatesImmediatelyOnIncrementAndUndo() = runTest(testDispatcher) {
        val initialCounter = CloudCounter(
            id = "c-1",
            name = "Pushups",
            currentCount = 5,
            lastIncrementAmount = 10
        )
        val initialLog = CloudEventLog(
            id = "l-1",
            counterId = "c-1",
            seq = 1,
            timestamp = dayStartMs + 1000L,
            amountChanged = 3,
            resultingCount = 5
        )
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(counter = initialCounter, addedToday = 3, latestLog = initialLog)
        )

        val viewModel = HomeViewModel(fakeRepo, dayStartMsProvider = { dayStartMs })
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.isLoading.value)
        assertNull(viewModel.errorMessage.value)
        assertEquals(1, viewModel.counters.value.size)
        assertEquals("Pushups", viewModel.counters.value[0].counter.name)
        assertEquals(5, viewModel.counters.value[0].counter.currentCount)
        assertEquals(3, viewModel.counters.value[0].addedToday)
        assertEquals("l-1", viewModel.counters.value[0].latestLog?.id)

        // Increment
        viewModel.incrementCounter(initialCounter, 10)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(15, viewModel.counters.value[0].counter.currentCount)
        assertEquals(13, viewModel.counters.value[0].addedToday)
        assertEquals(10, viewModel.counters.value[0].latestLog?.amountChanged)

        // Undo
        viewModel.undoLastIncrement(viewModel.counters.value[0].counter)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(5, viewModel.counters.value[0].counter.currentCount)
        assertEquals(3, viewModel.counters.value[0].addedToday)
    }

    @Test
    fun surfacesApiErrorAndRecoversOnRefresh() = runTest(testDispatcher) {
        fakeRepo.fetchError = ApiClientException(
            statusCode = 403,
            errorCode = "USER_NOT_ALLOWLISTED",
            message = "Account is not allowlisted"
        )

        val viewModel = HomeViewModel(fakeRepo, dayStartMsProvider = { dayStartMs })
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Account is not allowlisted", viewModel.errorMessage.value)
        assertTrue(viewModel.counters.value.isEmpty())

        fakeRepo.fetchError = null
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(
                counter = CloudCounter(id = "c-2", name = "Squats", currentCount = 20),
                addedToday = 20
            )
        )
        viewModel.refresh()
        testDispatcher.scheduler.advanceUntilIdle()

        assertNull(viewModel.errorMessage.value)
        assertEquals(1, viewModel.counters.value.size)
        assertEquals("Squats", viewModel.counters.value[0].counter.name)
    }

    @Test
    fun supportsLosslessJsonAndLegacyTextExportAndImport() = runTest(testDispatcher) {
        fakeRepo.jsonExportText = """{"schemaVersion":1,"counters":[]}"""
        fakeRepo.legacyExportText = "Pushups\n01/01/26 10"

        val viewModel = HomeViewModel(fakeRepo, dayStartMsProvider = { dayStartMs })
        testDispatcher.scheduler.advanceUntilIdle()

        // JSON Export
        viewModel.exportData(DataTransferFormat.JSON)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DataTransferFormat.JSON, viewModel.exportPayload.value?.format)
        assertEquals(fakeRepo.jsonExportText, viewModel.exportPayload.value?.content)

        // Text Export
        viewModel.exportData(DataTransferFormat.TEXT)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(DataTransferFormat.TEXT, viewModel.exportPayload.value?.format)
        assertEquals(fakeRepo.legacyExportText, viewModel.exportPayload.value?.content)

        // JSON Import
        viewModel.importData("""{"schemaVersion":1,"counters":[]}""", DataTransferFormat.JSON)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ImportStatus.Success(mapOf("Pushups" to 2)), viewModel.importStatus.value)

        // Text Import
        viewModel.importData("Pushups\n01/01/26 10", DataTransferFormat.TEXT)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ImportStatus.Success(mapOf("Pushups" to 1)), viewModel.importStatus.value)
    }

    private class FakeCloudCounterRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var summaries = mutableListOf<CloudCounterSummary>()
        var fetchError: Exception? = null
        var jsonExportText = "{}"
        var legacyExportText = ""

        override suspend fun fetchCounters(dayStartMs: Long): List<CloudCounterSummary> {
            fetchError?.let { throw it }
            return summaries.toList()
        }

        override suspend fun incrementCounter(counterId: String, amount: Int): CloudIncrementResult {
            val idx = summaries.indexOfFirst { it.counter.id == counterId }
            val existing = summaries[idx]
            val updatedCounter = existing.counter.copy(
                currentCount = existing.counter.currentCount + amount,
                lastIncrementAmount = amount
            )
            val newLog = CloudEventLog(
                id = "l-inc",
                counterId = counterId,
                seq = (existing.latestLog?.seq ?: 0L) + 1L,
                timestamp = 1_700_000_005_000L,
                amountChanged = amount,
                resultingCount = updatedCounter.currentCount
            )
            summaries[idx] = existing.copy(
                counter = updatedCounter,
                addedToday = existing.addedToday + amount,
                latestLog = newLog
            )
            return CloudIncrementResult(counter = updatedCounter, log = newLog)
        }

        override suspend fun undoLastIncrement(counterId: String): CloudUndoResult {
            val idx = summaries.indexOfFirst { it.counter.id == counterId }
            val existing = summaries[idx]
            val undone = existing.latestLog
            val delta = undone?.amountChanged ?: 0
            val updatedCounter = existing.counter.copy(
                currentCount = existing.counter.currentCount - delta
            )
            summaries[idx] = existing.copy(
                counter = updatedCounter,
                addedToday = (existing.addedToday - delta).coerceAtLeast(0),
                latestLog = null
            )
            return CloudUndoResult(counter = updatedCounter, undoneLog = undone)
        }

        override suspend fun exportLosslessJson(): String = jsonExportText

        override suspend fun importLosslessJson(jsonText: String): Map<String, Int> =
            mapOf("Pushups" to 2)

        override suspend fun exportLegacyText(): String = legacyExportText

        override suspend fun importLegacyText(text: String): Map<String, Int> =
            mapOf("Pushups" to 1)
    }
}
