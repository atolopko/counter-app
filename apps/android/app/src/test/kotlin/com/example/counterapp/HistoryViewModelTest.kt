package com.example.counterapp

import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudCounterSummary
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.ui.HistoryRange
import com.example.counterapp.ui.HistoryViewModel
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 3, 15)

    private lateinit var fakeRepo: FakeHistoryRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeRepo = FakeHistoryRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsLogsAggregatesRangesAndReloadsAfterEditAndDelete() = runTest(testDispatcher) {
        val tenDaysAgoMs = today.minusDays(10).atTime(12, 0).toInstant(zone).toEpochMilli()
        val twoDaysAgoMs = today.minusDays(2).atTime(12, 0).toInstant(zone).toEpochMilli()
        val todayMs = today.atTime(9, 0).toInstant(zone).toEpochMilli()

        fakeRepo.counter = CloudCounter(id = "c-1", name = "Pullups", currentCount = 35)
        fakeRepo.logs = mutableListOf(
            CloudEventLog("l-3", "c-1", seq = 3, timestamp = todayMs, amountChanged = 15, resultingCount = 35),
            CloudEventLog("l-2", "c-1", seq = 2, timestamp = twoDaysAgoMs, amountChanged = 10, resultingCount = 20),
            CloudEventLog("l-1", "c-1", seq = 1, timestamp = tenDaysAgoMs, amountChanged = 10, resultingCount = 10)
        )

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today }
        )
        val statsJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.dailyStats.collect {}
        }

        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Pullups", viewModel.counter.value?.name)
        assertEquals(3, viewModel.logs.value.size)

        // Default 7d range: 7 days, starting cumulative = 10 from 10 days ago
        val stats7d = viewModel.dailyStats.value
        assertEquals(7, stats7d.size)
        assertEquals(10, stats7d.first().cumulative)
        assertEquals(0, stats7d.first().added)
        assertEquals(20, stats7d.last().cumulative)
        assertEquals(15, stats7d.last().added)

        // Switch to ALL range: spans 11 days (today - 10 .. today)
        viewModel.setRange(HistoryRange.ALL)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(11, viewModel.dailyStats.value.size)

        // Edit log l-2 from 10 -> 25 (total becomes 50)
        viewModel.updateLog("l-2", 25, twoDaysAgoMs)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(50, viewModel.counter.value?.currentCount)
        assertEquals(50, viewModel.logs.value.first { it.id == "l-3" }.resultingCount)

        // Delete log l-1 (total becomes 40)
        viewModel.deleteLog("l-1")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(40, viewModel.counter.value?.currentCount)
        assertEquals(2, viewModel.logs.value.size)

        statsJob.cancel()
    }

    @Test
    fun surfacesErrorAndClearsOnSuccessfulRetry() = runTest(testDispatcher) {
        fakeRepo.fetchError = ApiClientException(503, "UNAVAILABLE", "Backend unavailable")

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today }
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals("Backend unavailable", viewModel.errorMessage.value)

        fakeRepo.fetchError = null
        viewModel.refresh()
        testDispatcher.scheduler.advanceUntilIdle()
        assertNull(viewModel.errorMessage.value)
        assertEquals("Pullups", viewModel.counter.value?.name)
    }

    private class FakeHistoryRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var counter = CloudCounter(id = "c-1", name = "Pullups", currentCount = 0)
        var logs = mutableListOf<CloudEventLog>()
        var fetchError: Exception? = null

        override suspend fun getCounter(counterId: String, dayStartMs: Long?): CloudCounterSummary {
            fetchError?.let { throw it }
            return CloudCounterSummary(counter = counter)
        }

        override suspend fun getLogsForCounter(counterId: String): List<CloudEventLog> {
            fetchError?.let { throw it }
            return logs.toList()
        }

        override suspend fun updateLogAndRecalculate(
            counterId: String,
            logId: String,
            newAmount: Int,
            newTimestampMs: Long
        ): CloudCounter {
            val idx = logs.indexOfFirst { it.id == logId }
            logs[idx] = logs[idx].copy(amountChanged = newAmount, timestamp = newTimestampMs)
            recalculate()
            return counter
        }

        override suspend fun deleteLogAndRecalculate(counterId: String, logId: String): CloudCounter {
            logs.removeAll { it.id == logId }
            recalculate()
            return counter
        }

        private fun recalculate() {
            val asc = logs.sortedWith(compareBy({ it.timestamp }, { it.seq }, { it.id }))
            var running = 0
            val recalculatedAsc = asc.map { log ->
                running += log.amountChanged
                log.copy(resultingCount = running)
            }
            logs = recalculatedAsc.reversed().toMutableList()
            counter = counter.copy(currentCount = running)
        }
    }
}
