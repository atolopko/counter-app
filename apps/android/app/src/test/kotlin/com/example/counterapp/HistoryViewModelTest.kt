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
import com.example.counterapp.ui.closingCountBefore
import com.example.counterapp.ui.computeHistoryWindow
import com.example.counterapp.ui.components.ChartGoalLine
import com.example.counterapp.ui.components.ChartMode
import com.example.counterapp.ui.theme.GoalColors
import java.time.LocalDate
import java.time.ZoneId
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
    fun buildGoalLines_deltaModeShowsOnlyMatchingBucketGoalAsPrimaryAcrossAllRanges() {
        val counter = CloudCounter(
            id = "c-all",
            name = "All",
            dailyGoal = 25,
            weeklyGoal = 150,
            monthlyGoal = 600,
            yearlyGoal = 5000
        )

        val dayWindow = computeHistoryWindow(HistoryRange.DAY, today, zoneId = zone)
        val weekWindow = computeHistoryWindow(HistoryRange.WEEK, today, zoneId = zone)
        val fourWeeksWindow = computeHistoryWindow(HistoryRange.FOUR_WEEKS, today, zoneId = zone)
        val quarterWindow = computeHistoryWindow(HistoryRange.QUARTER, today, zoneId = zone)
        val yearWindow = computeHistoryWindow(HistoryRange.YEAR, today, zoneId = zone)

        // Null counter or no goals -> empty
        assertTrue(buildGoalLines(null, emptyList(), weekWindow, ChartMode.DELTA, zone).isEmpty())
        assertTrue(
            buildGoalLines(
                CloudCounter(id = "c-empty", name = "No Goals", dailyGoal = 0),
                emptyList(),
                weekWindow,
                ChartMode.DELTA,
                zone
            ).isEmpty()
        )

        // DAY (hourly bars) -> empty
        assertTrue(buildGoalLines(counter, emptyList(), dayWindow, ChartMode.DELTA, zone).isEmpty())

        // WEEK (daily bars) -> Daily primary only
        assertEquals(
            listOf(ChartGoalLine("Daily", 25, GoalColors.Daily, isPrimary = true)),
            buildGoalLines(counter, emptyList(), weekWindow, ChartMode.DELTA, zone)
        )

        // FOUR_WEEKS (7-day bars) -> Weekly primary only
        assertEquals(
            listOf(ChartGoalLine("Weekly", 150, GoalColors.Weekly, isPrimary = true)),
            buildGoalLines(counter, emptyList(), fourWeeksWindow, ChartMode.DELTA, zone)
        )

        // QUARTER (7-day bars) -> Weekly primary only
        assertEquals(
            listOf(ChartGoalLine("Weekly", 150, GoalColors.Weekly, isPrimary = true)),
            buildGoalLines(counter, emptyList(), quarterWindow, ChartMode.DELTA, zone)
        )

        // YEAR (monthly bars) -> Monthly primary only
        assertEquals(
            listOf(ChartGoalLine("Monthly", 600, GoalColors.Monthly, isPrimary = true)),
            buildGoalLines(counter, emptyList(), yearWindow, ChartMode.DELTA, zone)
        )

        // If matching goal is null, DELTA returns empty even when other goals are set
        val noDailyCounter = counter.copy(dailyGoal = null)
        assertTrue(buildGoalLines(noDailyCounter, emptyList(), weekWindow, ChartMode.DELTA, zone).isEmpty())
    }

    @Test
    fun buildGoalLines_cumulativeModeComputesAnchoredThresholdsAndPrimaryFlagsAcrossRangesAndOffsets() {
        // today = 2026-03-15
        // Anchor for offset 0: 2026-03-15
        //   Daily period start:   2026-03-15 -> closingCountBefore = 1200
        //   Weekly period start:  2026-03-09 -> closingCountBefore = 1100
        //   Monthly period start: 2026-03-01 -> closingCountBefore = 900
        //   Yearly period start:  2026-01-01 -> closingCountBefore = 500
        val logs = listOf(
            // Late 2025 (before 2026-01-01) with same-timestamp tie-break by seq/id
            CloudEventLog(
                id = "l-1a",
                counterId = "c-1",
                seq = 1,
                timestamp = LocalDate.of(2025, 12, 20).atTime(10, 0).toInstant(zone).toEpochMilli(),
                amountChanged = 300,
                resultingCount = 300
            ),
            CloudEventLog(
                id = "l-1b",
                counterId = "c-1",
                seq = 2,
                timestamp = LocalDate.of(2025, 12, 20).atTime(10, 0).toInstant(zone).toEpochMilli(),
                amountChanged = 200,
                resultingCount = 500
            ),
            // Feb 2026 (before 2026-03-01)
            CloudEventLog(
                id = "l-2",
                counterId = "c-1",
                seq = 3,
                timestamp = LocalDate.of(2026, 2, 18).atTime(15, 0).toInstant(zone).toEpochMilli(),
                amountChanged = 400,
                resultingCount = 900
            ),
            // Mar 5, 2026 (before 2026-03-09)
            CloudEventLog(
                id = "l-3",
                counterId = "c-1",
                seq = 4,
                timestamp = LocalDate.of(2026, 3, 5).atTime(12, 0).toInstant(zone).toEpochMilli(),
                amountChanged = 200,
                resultingCount = 1100
            ),
            // Mar 14, 2026 (before 2026-03-15)
            CloudEventLog(
                id = "l-4",
                counterId = "c-1",
                seq = 5,
                timestamp = LocalDate.of(2026, 3, 14).atTime(23, 59).toInstant(zone).toEpochMilli(),
                amountChanged = 100,
                resultingCount = 1200
            ),
            // Mar 15, 2026 (today, on or after 2026-03-15 00:00)
            CloudEventLog(
                id = "l-5",
                counterId = "c-1",
                seq = 6,
                timestamp = LocalDate.of(2026, 3, 15).atTime(0, 0).toInstant(zone).toEpochMilli(),
                amountChanged = 10,
                resultingCount = 1210
            )
        )

        // Verify closingCountBefore helper directly
        assertEquals(0, closingCountBefore(LocalDate.of(2025, 12, 20), logs, zone))
        assertEquals(500, closingCountBefore(LocalDate.of(2026, 1, 1), logs, zone))
        assertEquals(900, closingCountBefore(LocalDate.of(2026, 3, 1), logs, zone))
        assertEquals(1100, closingCountBefore(LocalDate.of(2026, 3, 9), logs, zone))
        assertEquals(1200, closingCountBefore(LocalDate.of(2026, 3, 15), logs, zone))

        val counter = CloudCounter(
            id = "c-1",
            name = "Pullups",
            currentCount = 1210,
            dailyGoal = 50,
            weeklyGoal = 300,
            monthlyGoal = 1000,
            yearlyGoal = 5000
        )

        // DAY -> Daily (primary), Weekly, Monthly, Yearly
        assertEquals(
            listOf(
                ChartGoalLine("Daily", 1250, GoalColors.Daily, isPrimary = true),
                ChartGoalLine("Weekly", 1400, GoalColors.Weekly, isPrimary = false),
                ChartGoalLine("Monthly", 1900, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = false)
            ),
            buildGoalLines(counter, logs, computeHistoryWindow(HistoryRange.DAY, today, 0, zone), ChartMode.CUMULATIVE, zone)
        )

        // WEEK -> Weekly (primary), Monthly, Yearly (Daily omitted)
        assertEquals(
            listOf(
                ChartGoalLine("Weekly", 1400, GoalColors.Weekly, isPrimary = true),
                ChartGoalLine("Monthly", 1900, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = false)
            ),
            buildGoalLines(counter, logs, computeHistoryWindow(HistoryRange.WEEK, today, 0, zone), ChartMode.CUMULATIVE, zone)
        )

        // FOUR_WEEKS -> Monthly (non-primary), Yearly (non-primary)
        assertEquals(
            listOf(
                ChartGoalLine("Monthly", 1900, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = false)
            ),
            buildGoalLines(counter, logs, computeHistoryWindow(HistoryRange.FOUR_WEEKS, today, 0, zone), ChartMode.CUMULATIVE, zone)
        )

        // QUARTER -> Monthly (non-primary), Yearly (non-primary)
        assertEquals(
            listOf(
                ChartGoalLine("Monthly", 1900, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = false)
            ),
            buildGoalLines(counter, logs, computeHistoryWindow(HistoryRange.QUARTER, today, 0, zone), ChartMode.CUMULATIVE, zone)
        )

        // YEAR -> Yearly (primary) only
        assertEquals(
            listOf(
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = true)
            ),
            buildGoalLines(counter, logs, computeHistoryWindow(HistoryRange.YEAR, today, 0, zone), ChartMode.CUMULATIVE, zone)
        )

        // Scrolled past window: WEEK offset -1 -> anchor = 2026-03-08
        //   Weekly period start:  2026-03-02 -> closingCountBefore = 900 -> threshold = 1200
        //   Monthly period start: 2026-03-01 -> closingCountBefore = 900 -> threshold = 1900
        //   Yearly period start:  2026-01-01 -> closingCountBefore = 500 -> threshold = 5500
        val prevWeekWindow = computeHistoryWindow(HistoryRange.WEEK, today, windowOffset = -1, zoneId = zone)
        assertEquals(LocalDate.of(2026, 3, 8), prevWeekWindow.endDate)
        assertEquals(
            listOf(
                ChartGoalLine("Weekly", 1200, GoalColors.Weekly, isPrimary = true),
                ChartGoalLine("Monthly", 1900, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 5500, GoalColors.Yearly, isPrimary = false)
            ),
            buildGoalLines(counter, logs, prevWeekWindow, ChartMode.CUMULATIVE, zone)
        )

        // Scrolled past window: YEAR offset -1 -> anchor = 2025-03-31 -> Yearly start = 2025-01-01 -> closing = 0
        val prevYearWindow = computeHistoryWindow(HistoryRange.YEAR, today, windowOffset = -1, zoneId = zone)
        assertEquals(LocalDate.of(2025, 3, 31), prevYearWindow.endDate)
        assertEquals(
            listOf(ChartGoalLine("Yearly", 5000, GoalColors.Yearly, isPrimary = true)),
            buildGoalLines(counter, logs, prevYearWindow, ChartMode.CUMULATIVE, zone)
        )

        // Respects local timezone midnight boundary (e.g. America/New_York)
        val nyZone = ZoneId.of("America/New_York")
        val dec27LateNyMs = LocalDate.of(2026, 12, 27).atTime(23, 30).atZone(nyZone).toInstant().toEpochMilli()
        val dec28EarlyNyMs = LocalDate.of(2026, 12, 28).atTime(0, 15).atZone(nyZone).toInstant().toEpochMilli()
        val nyLogs = listOf(
            CloudEventLog("ny-1", "c-1", seq = 1, timestamp = dec27LateNyMs, amountChanged = 100, resultingCount = 100),
            CloudEventLog("ny-2", "c-1", seq = 2, timestamp = dec28EarlyNyMs, amountChanged = 10, resultingCount = 110)
        )
        val nyDayWindow = computeHistoryWindow(HistoryRange.DAY, LocalDate.of(2026, 12, 28), 0, nyZone)
        val nyGoals = buildGoalLines(
            counter.copy(weeklyGoal = null, monthlyGoal = null, yearlyGoal = null),
            nyLogs,
            nyDayWindow,
            ChartMode.CUMULATIVE,
            nyZone
        )
        assertEquals(
            listOf(ChartGoalLine("Daily", 150, GoalColors.Daily, isPrimary = true)),
            nyGoals
        )
    }

    @Test
    fun viewModelGoalLinesUpdatesDynamicallyOnModeRangeAndWindowNavigation() = runTest(testDispatcher) {
        val feb20Ms = LocalDate.of(2026, 2, 20).atTime(10, 0).toInstant(zone).toEpochMilli()
        val mar5Ms = LocalDate.of(2026, 3, 5).atTime(10, 0).toInstant(zone).toEpochMilli()
        val mar14Ms = LocalDate.of(2026, 3, 14).atTime(10, 0).toInstant(zone).toEpochMilli()
        val mar15Ms = LocalDate.of(2026, 3, 15).atTime(10, 0).toInstant(zone).toEpochMilli()

        fakeRepo.counter = CloudCounter(
            id = "c-1",
            name = "Pullups",
            currentCount = 530,
            dailyGoal = 25,
            weeklyGoal = 150,
            monthlyGoal = 500,
            yearlyGoal = 4000
        )
        fakeRepo.logs = mutableListOf(
            CloudEventLog("l-4", "c-1", seq = 4, timestamp = mar15Ms, amountChanged = 30, resultingCount = 530),
            CloudEventLog("l-3", "c-1", seq = 3, timestamp = mar14Ms, amountChanged = 100, resultingCount = 500),
            CloudEventLog("l-2", "c-1", seq = 2, timestamp = mar5Ms, amountChanged = 150, resultingCount = 400),
            CloudEventLog("l-1", "c-1", seq = 1, timestamp = feb20Ms, amountChanged = 250, resultingCount = 250)
        )

        val viewModel = HistoryViewModel(
            repository = fakeRepo,
            counterId = "c-1",
            zoneId = zone,
            todayProvider = { today }
        )
        val goalsJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.goalLines.collect {}
        }
        testDispatcher.scheduler.advanceUntilIdle()

        // Default: WEEK + DELTA -> Daily primary only (raw goal value 25)
        assertEquals(
            listOf(ChartGoalLine("Daily", 25, GoalColors.Daily, isPrimary = true)),
            viewModel.goalLines.value
        )

        // Toggle to CUMULATIVE while on WEEK (anchor 2026-03-15):
        //   Weekly start 2026-03-09 -> closing 400 + 150 = 550 (primary)
        //   Monthly start 2026-03-01 -> closing 250 + 500 = 750
        //   Yearly start 2026-01-01 -> closing 0 + 4000 = 4000
        viewModel.setChartMode(ChartMode.CUMULATIVE)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(
                ChartGoalLine("Weekly", 550, GoalColors.Weekly, isPrimary = true),
                ChartGoalLine("Monthly", 750, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 4000, GoalColors.Yearly, isPrimary = false)
            ),
            viewModel.goalLines.value
        )

        // Scroll backward 1 week (anchor 2026-03-08):
        //   Weekly start 2026-03-02 -> closing 250 + 150 = 400 (primary)
        //   Monthly start 2026-03-01 -> closing 250 + 500 = 750
        //   Yearly start 2026-01-01 -> closing 0 + 4000 = 4000
        viewModel.previousWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(
                ChartGoalLine("Weekly", 400, GoalColors.Weekly, isPrimary = true),
                ChartGoalLine("Monthly", 750, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 4000, GoalColors.Yearly, isPrimary = false)
            ),
            viewModel.goalLines.value
        )

        // Scroll forward back to current week
        viewModel.nextWindow()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(550, viewModel.goalLines.value.first { it.label == "Weekly" }.value)

        // Switch to DAY in CUMULATIVE (anchor 2026-03-15):
        //   Daily start 2026-03-15 -> closing 500 + 25 = 525 (primary)
        viewModel.setRange(HistoryRange.DAY)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(
                ChartGoalLine("Daily", 525, GoalColors.Daily, isPrimary = true),
                ChartGoalLine("Weekly", 550, GoalColors.Weekly, isPrimary = false),
                ChartGoalLine("Monthly", 750, GoalColors.Monthly, isPrimary = false),
                ChartGoalLine("Yearly", 4000, GoalColors.Yearly, isPrimary = false)
            ),
            viewModel.goalLines.value
        )

        // Toggle back to DELTA on DAY -> empty (hourly bars)
        viewModel.setChartMode(ChartMode.DELTA)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(viewModel.goalLines.value.isEmpty())

        // Switch to FOUR_WEEKS in DELTA -> Weekly primary (150)
        viewModel.setRange(HistoryRange.FOUR_WEEKS)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(ChartGoalLine("Weekly", 150, GoalColors.Weekly, isPrimary = true)),
            viewModel.goalLines.value
        )

        // Switch to YEAR in DELTA -> Monthly primary (500)
        viewModel.setRange(HistoryRange.YEAR)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(ChartGoalLine("Monthly", 500, GoalColors.Monthly, isPrimary = true)),
            viewModel.goalLines.value
        )

        // Toggle to CUMULATIVE on YEAR -> Yearly primary (4000)
        viewModel.setChartMode(ChartMode.CUMULATIVE)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(
            listOf(ChartGoalLine("Yearly", 4000, GoalColors.Yearly, isPrimary = true)),
            viewModel.goalLines.value
        )

        goalsJob.cancel()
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
