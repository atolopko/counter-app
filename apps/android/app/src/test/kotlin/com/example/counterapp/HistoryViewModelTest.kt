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
import com.example.counterapp.ui.buildGoalLines
import com.example.counterapp.ui.components.ChartGoalLine
import com.example.counterapp.ui.components.ChartMode
import com.example.counterapp.ui.theme.GoalColors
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
        val aggregationJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.windowAggregation.collect {}
        }

        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Pullups", viewModel.counter.value?.name)
        assertEquals(3, viewModel.logs.value.size)
        assertEquals(HistoryRange.WEEK, viewModel.selectedRange.value)

        // Default WEEK range: 7 daily buckets, openingCount = 10 from 10 days ago
        val weekAgg = viewModel.windowAggregation.value
        assertEquals(7, weekAgg.buckets.size)
        assertEquals(10, weekAgg.openingCount)
        assertEquals(10, weekAgg.buckets.first().openingCount)
        assertEquals(0, weekAgg.buckets.first().delta)
        assertEquals(20, weekAgg.buckets.last().openingCount)
        assertEquals(15, weekAgg.buckets.last().delta)
        assertEquals(35, weekAgg.buckets.last().closingCount)
        // Grouped log rows: newest-first (today, 2 days ago)
        assertEquals(2, weekAgg.groupedLogRows.size)
        assertEquals(today, weekAgg.groupedLogRows[0].startDate)
        assertEquals(today.minusDays(2), weekAgg.groupedLogRows[1].startDate)

        // Switch to DAY range: 24 hourly buckets, only today's log in windowLogs
        viewModel.setRange(HistoryRange.DAY)
        testDispatcher.scheduler.advanceUntilIdle()
        val dayAgg = viewModel.windowAggregation.value
        assertEquals(24, dayAgg.buckets.size)
        assertEquals(20, dayAgg.openingCount)
        assertEquals(listOf("l-3"), dayAgg.windowLogs.map { it.id })

        // Switch to FOUR_WEEKS range: 4 7-day buckets covering all 3 logs
        viewModel.setRange(HistoryRange.FOUR_WEEKS)
        testDispatcher.scheduler.advanceUntilIdle()
        val fourWeeksAgg = viewModel.windowAggregation.value
        assertEquals(4, fourWeeksAgg.buckets.size)
        assertEquals(0, fourWeeksAgg.openingCount)
        assertEquals(2, fourWeeksAgg.groupedLogRows.size)

        // Switch to YEAR range: 12 monthly buckets
        viewModel.setRange(HistoryRange.YEAR)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(12, viewModel.windowAggregation.value.buckets.size)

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

        aggregationJob.cancel()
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

    @Test
    fun windowNavigation_stepsBackwardAndForwardClampsAtZeroAndResetsOnRangeChange() = runTest(testDispatcher) {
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
        val aggregationJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.windowAggregation.collect {}
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // Initial state: offset 0, canGoNext = false
        assertEquals(0, viewModel.windowOffset.value)
        assertFalse(viewModel.canGoNext.value)
        assertEquals(today, viewModel.windowAggregation.value.window.endDate)

        // Calling nextWindow at offset 0 clamps at 0
        viewModel.nextWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, viewModel.windowOffset.value)
        assertFalse(viewModel.canGoNext.value)

        // Step backward 1 week: should now include 10-days-ago log (l-1)
        viewModel.previousWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-1, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(today.minusDays(7), viewModel.windowAggregation.value.window.endDate)
        assertEquals(0, viewModel.windowAggregation.value.openingCount)
        assertEquals(listOf("l-1"), viewModel.windowAggregation.value.windowLogs.map { it.id })
        assertEquals(1, viewModel.windowAggregation.value.groupedLogRows.size)

        // Step backward a second week: no logs in that period
        viewModel.previousWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-2, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(today.minusDays(14), viewModel.windowAggregation.value.window.endDate)
        assertTrue(viewModel.windowAggregation.value.groupedLogRows.isEmpty())

        // Step forward once: offset -1, still canGoNext = true
        viewModel.nextWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-1, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(listOf("l-1"), viewModel.windowAggregation.value.windowLogs.map { it.id })

        // Step forward again: back to 0, canGoNext = false
        viewModel.nextWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(0, viewModel.windowOffset.value)
        assertFalse(viewModel.canGoNext.value)
        assertEquals(today, viewModel.windowAggregation.value.window.endDate)

        // Step backward then switch range: offset resets to 0 and canGoNext = false
        viewModel.previousWindow()
        viewModel.previousWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-2, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)

        viewModel.setRange(HistoryRange.DAY)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(HistoryRange.DAY, viewModel.selectedRange.value)
        assertEquals(0, viewModel.windowOffset.value)
        assertFalse(viewModel.canGoNext.value)
        assertEquals(today, viewModel.windowAggregation.value.window.endDate)

        aggregationJob.cancel()
    }

    @Test
    fun editAndDeleteLogInPastDayWindow_preservesWindowOffset() = runTest(testDispatcher) {
        val twoDaysAgoMorningMs = today.minusDays(2).atTime(8, 0).toInstant(zone).toEpochMilli()
        val twoDaysAgoEveningMs = today.minusDays(2).atTime(18, 0).toInstant(zone).toEpochMilli()
        val todayMs = today.atTime(9, 0).toInstant(zone).toEpochMilli()

        fakeRepo.counter = CloudCounter(id = "c-1", name = "Pullups", currentCount = 30)
        fakeRepo.logs = mutableListOf(
            CloudEventLog("l-3", "c-1", seq = 3, timestamp = todayMs, amountChanged = 15, resultingCount = 30),
            CloudEventLog("l-2", "c-1", seq = 2, timestamp = twoDaysAgoEveningMs, amountChanged = 10, resultingCount = 15),
            CloudEventLog("l-1", "c-1", seq = 1, timestamp = twoDaysAgoMorningMs, amountChanged = 5, resultingCount = 5)
        )

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today }
        )
        val aggregationJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.windowAggregation.collect {}
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // Navigate to DAY mode and step back 2 days
        viewModel.setRange(HistoryRange.DAY)
        viewModel.previousWindow()
        viewModel.previousWindow()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(-2, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(today.minusDays(2), viewModel.windowAggregation.value.window.startDate)
        assertEquals(listOf("l-2", "l-1"), viewModel.windowAggregation.value.windowLogs.map { it.id })

        // Edit a log on that past day: windowOffset must stay -2
        viewModel.updateLog("l-2", 20, twoDaysAgoEveningMs)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-2, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(today.minusDays(2), viewModel.windowAggregation.value.window.startDate)
        assertEquals(20, viewModel.windowAggregation.value.windowLogs.first { it.id == "l-2" }.amountChanged)
        assertEquals(25, viewModel.windowAggregation.value.windowLogs.first { it.id == "l-2" }.resultingCount)

        // Delete a log on that past day: windowOffset must still stay -2
        viewModel.deleteLog("l-1")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(-2, viewModel.windowOffset.value)
        assertTrue(viewModel.canGoNext.value)
        assertEquals(today.minusDays(2), viewModel.windowAggregation.value.window.startDate)
        assertEquals(listOf("l-2"), viewModel.windowAggregation.value.windowLogs.map { it.id })
        assertEquals(20, viewModel.windowAggregation.value.windowLogs.single().resultingCount)

        aggregationJob.cancel()
    }

    @Test
    fun chartModeDefaultsToDeltaTogglesCleanlyAndMapsChartPointsFromWindowAggregation() = runTest(testDispatcher) {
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
        val pointsJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.chartPoints.collect {}
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // Default chart mode is DELTA
        assertEquals(ChartMode.DELTA, viewModel.chartMode.value)

        // Toggle to CUMULATIVE and verify it persists across range/window changes
        viewModel.setChartMode(ChartMode.CUMULATIVE)
        assertEquals(ChartMode.CUMULATIVE, viewModel.chartMode.value)

        // Verify chartPoints match WEEK window buckets (7 daily buckets)
        val weekPoints = viewModel.chartPoints.value
        assertEquals(7, weekPoints.size)
        assertEquals(0, weekPoints.first().delta)
        assertEquals(10, weekPoints.first().cumulative)
        assertEquals(10, weekPoints[4].delta) // 2 days ago (index 4 of 0..6)
        assertEquals(20, weekPoints[4].cumulative)
        assertEquals(15, weekPoints.last().delta)
        assertEquals(35, weekPoints.last().cumulative)
        assertEquals(
            viewModel.windowAggregation.value.buckets.map { it.axisLabel },
            weekPoints.map { it.label }
        )

        // Switch range to DAY and verify chartMode remains CUMULATIVE and chartPoints update to 24 hourly buckets
        viewModel.setRange(HistoryRange.DAY)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ChartMode.CUMULATIVE, viewModel.chartMode.value)
        val dayPoints = viewModel.chartPoints.value
        assertEquals(24, dayPoints.size)
        assertEquals(20, dayPoints[0].cumulative)
        assertEquals(15, dayPoints[9].delta)
        assertEquals(35, dayPoints[9].cumulative)
        assertEquals(35, dayPoints.last().cumulative)

        // Toggle back to DELTA
        viewModel.setChartMode(ChartMode.DELTA)
        assertEquals(ChartMode.DELTA, viewModel.chartMode.value)

        pointsJob.cancel()
    }

    @Test
    fun goalLinesMapsConfiguredGoalsWithStableGoalColorsAndOmitsNulls() = runTest(testDispatcher) {
        assertTrue(buildGoalLines(null).isEmpty())
        assertTrue(buildGoalLines(CloudCounter(id = "c-empty", name = "No Goals")).isEmpty())

        fakeRepo.counter = CloudCounter(
            id = "c-1",
            name = "Pullups",
            currentCount = 35,
            dailyGoal = 25,
            weeklyGoal = null,
            monthlyGoal = 500,
            yearlyGoal = 5000
        )

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            listOf(
                ChartGoalLine(label = "Daily", value = 25, color = GoalColors.Daily),
                ChartGoalLine(label = "Monthly", value = 500, color = GoalColors.Monthly),
                ChartGoalLine(label = "Yearly", value = 5000, color = GoalColors.Yearly)
            ),
            viewModel.goalLines.value
        )

        // All 4 goals configured preserve order and fixed GoalColors
        val allFour = buildGoalLines(
            CloudCounter(
                id = "c-all",
                name = "All",
                dailyGoal = 10,
                weeklyGoal = 70,
                monthlyGoal = 300,
                yearlyGoal = 3650
            )
        )
        assertEquals(
            listOf(
                ChartGoalLine("Daily", 10, GoalColors.Daily),
                ChartGoalLine("Weekly", 70, GoalColors.Weekly),
                ChartGoalLine("Monthly", 300, GoalColors.Monthly),
                ChartGoalLine("Yearly", 3650, GoalColors.Yearly)
            ),
            allFour
        )
    }

    @Test
    fun beforeLoadFlushRunsBeforeFetchingCounterAndLogsAndToleratesFlushFailure() = runTest(testDispatcher) {
        val events = mutableListOf<String>()
        fakeRepo.counter = CloudCounter(id = "c-1", name = "Pullups", currentCount = 10)
        fakeRepo.onGetCounter = { events += "getCounter" }
        fakeRepo.onGetLogs = { events += "getLogs" }

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today },
            beforeLoadFlush = {
                events += "flush"
                fakeRepo.counter = fakeRepo.counter.copy(currentCount = 20)
            }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(listOf("flush", "getCounter", "getLogs"), events)
        assertEquals(20, viewModel.counter.value?.currentCount)

        // Even if beforeLoadFlush throws, HistoryViewModel still fetches server state cleanly
        val viewModel2 = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today },
            beforeLoadFlush = { throw RuntimeException("Transient flush failure") }
        )
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(20, viewModel2.counter.value?.currentCount)
        assertNull(viewModel2.errorMessage.value)
    }

    private class FakeHistoryRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var counter = CloudCounter(id = "c-1", name = "Pullups", currentCount = 0)
        var logs = mutableListOf<CloudEventLog>()
        var fetchError: Exception? = null
        var onGetCounter: (() -> Unit)? = null
        var onGetLogs: (() -> Unit)? = null

        override suspend fun getCounter(
            counterId: String,
            dayStartMs: Long?,
            weekStartMs: Long?,
            monthStartMs: Long?,
            yearStartMs: Long?
        ): CloudCounterSummary {
            onGetCounter?.invoke()
            fetchError?.let { throw it }
            return CloudCounterSummary(counter = counter)
        }

        override suspend fun getLogsForCounter(counterId: String): List<CloudEventLog> {
            onGetLogs?.invoke()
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
