package com.example.counterapp

import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudCounterSummary
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.CloudIncrementResult
import com.example.counterapp.data.CloudUndoResult
import com.example.counterapp.data.CounterApiClient
import com.example.counterapp.data.PatchField
import com.example.counterapp.data.ServerConfig
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.PeriodBoundaries
import com.example.counterapp.ui.adjustIncrementByStep
import com.example.counterapp.ui.computeGoalProgressPercent
import com.example.counterapp.ui.computePeriodBoundaries
import com.example.counterapp.ui.parsePositiveStep
import java.time.LocalDate
import java.time.ZoneId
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
    private val testBoundaries = PeriodBoundaries(
        dayStartMs = dayStartMs,
        weekStartMs = dayStartMs - 6 * 86_400_000L,
        monthStartMs = dayStartMs - 10 * 86_400_000L,
        yearStartMs = dayStartMs - 100 * 86_400_000L
    )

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
    fun loadsCountersOnInitAndUpdatesAllPeriodTotalsOnIncrementAndUndo() = runTest(testDispatcher) {
        val initialCounter = CloudCounter(
            id = "c-1",
            name = "Pushups",
            currentCount = 50,
            lastIncrementAmount = 10,
            dailyGoal = 20,
            weeklyGoal = 100
        )
        val initialLog = CloudEventLog(
            id = "l-1",
            counterId = "c-1",
            seq = 1,
            timestamp = dayStartMs + 1000L,
            amountChanged = 3,
            resultingCount = 50
        )
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(
                counter = initialCounter,
                addedToday = 3,
                addedThisWeek = 15,
                addedThisMonth = 30,
                addedThisYear = 50,
                latestLog = initialLog
            )
        )

        val viewModel = HomeViewModel(fakeRepo, periodBoundariesProvider = { testBoundaries })
        testDispatcher.scheduler.advanceUntilIdle()

        assertFalse(viewModel.isLoading.value)
        assertNull(viewModel.errorMessage.value)
        assertEquals(1, viewModel.counters.value.size)
        assertEquals("Pushups", viewModel.counters.value[0].counter.name)
        assertEquals(50, viewModel.counters.value[0].counter.currentCount)
        assertEquals(3, viewModel.counters.value[0].addedToday)
        assertEquals(15, viewModel.counters.value[0].addedThisWeek)
        assertEquals(30, viewModel.counters.value[0].addedThisMonth)
        assertEquals(50, viewModel.counters.value[0].addedThisYear)
        assertEquals("l-1", viewModel.counters.value[0].latestLog?.id)

        // Increment optimistically updates all 4 period totals
        viewModel.incrementCounter(initialCounter, 10)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(60, viewModel.counters.value[0].counter.currentCount)
        assertEquals(13, viewModel.counters.value[0].addedToday)
        assertEquals(25, viewModel.counters.value[0].addedThisWeek)
        assertEquals(40, viewModel.counters.value[0].addedThisMonth)
        assertEquals(60, viewModel.counters.value[0].addedThisYear)
        assertEquals(10, viewModel.counters.value[0].latestLog?.amountChanged)

        // Undo reloads accurate server period totals
        viewModel.undoLastIncrement(viewModel.counters.value[0].counter)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(50, viewModel.counters.value[0].counter.currentCount)
        assertEquals(3, viewModel.counters.value[0].addedToday)
        assertEquals(15, viewModel.counters.value[0].addedThisWeek)
        assertEquals(30, viewModel.counters.value[0].addedThisMonth)
        assertEquals(50, viewModel.counters.value[0].addedThisYear)
    }

    @Test
    fun surfacesApiErrorAndRecoversOnRefresh() = runTest(testDispatcher) {
        fakeRepo.fetchError = ApiClientException(
            statusCode = 403,
            errorCode = "USER_NOT_ALLOWLISTED",
            message = "Account is not allowlisted"
        )

        val viewModel = HomeViewModel(fakeRepo, periodBoundariesProvider = { testBoundaries })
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
    fun parsePositiveStepHandlesEmptyInvalidAndValidInputs() {
        assertNull(parsePositiveStep(""))
        assertNull(parsePositiveStep("   "))
        assertNull(parsePositiveStep("0"))
        assertNull(parsePositiveStep("-5"))
        assertNull(parsePositiveStep("abc"))
        assertNull(parsePositiveStep("999999999999"))
        assertEquals(1, parsePositiveStep("1"))
        assertEquals(5, parsePositiveStep("5"))
        assertEquals(5, parsePositiveStep("05"))
        assertEquals(25, parsePositiveStep(" 25 "))
    }

    @Test
    fun computeGoalProgressPercentCalculatesRoundingClampingAndOver100() {
        assertEquals(0, computeGoalProgressPercent(added = 0, goal = 50))
        assertEquals(0, computeGoalProgressPercent(added = -10, goal = 50))
        assertEquals(0, computeGoalProgressPercent(added = 25, goal = 0))
        assertEquals(50, computeGoalProgressPercent(added = 25, goal = 50))
        assertEquals(67, computeGoalProgressPercent(added = 2, goal = 3))
        assertEquals(100, computeGoalProgressPercent(added = 50, goal = 50))
        assertEquals(120, computeGoalProgressPercent(added = 60, goal = 50))
    }

    @Test
    fun computePeriodBoundariesHandlesLocalZoneAndEarlyJanuaryOverlap() {
        val zone = ZoneId.of("America/New_York")
        val earlyJan = LocalDate.of(2026, 1, 3)
        val b = computePeriodBoundaries(zoneId = zone, today = earlyJan)

        assertEquals(LocalDate.of(2026, 1, 3).atStartOfDay(zone).toInstant().toEpochMilli(), b.dayStartMs)
        assertEquals(LocalDate.of(2025, 12, 28).atStartOfDay(zone).toInstant().toEpochMilli(), b.weekStartMs)
        assertEquals(LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli(), b.monthStartMs)
        assertEquals(LocalDate.of(2026, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli(), b.yearStartMs)
        assertTrue(b.weekStartMs < b.yearStartMs)
    }

    @Test
    fun adjustIncrementByStepAddsSubtractsAndClampsToAtLeastOne() {
        assertEquals(30, adjustIncrementByStep(currentAmount = 25, step = 5, deltaSign = +1))
        assertEquals(20, adjustIncrementByStep(currentAmount = 25, step = 5, deltaSign = -1))
        assertEquals(1, adjustIncrementByStep(currentAmount = 3, step = 5, deltaSign = -1))
        assertEquals(1, adjustIncrementByStep(currentAmount = 1, step = 5, deltaSign = -1))
        assertEquals(11, adjustIncrementByStep(currentAmount = 10, step = 0, deltaSign = +1))
        assertEquals(Int.MAX_VALUE, adjustIncrementByStep(currentAmount = Int.MAX_VALUE - 2, step = 10, deltaSign = +1))
    }

    @Test
    fun addCounterAndUpdateCounterPersistGoalsAndRespectUpdateGoalsFlag() = runTest(testDispatcher) {
        val viewModel = HomeViewModel(fakeRepo, periodBoundariesProvider = { testBoundaries })
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.addCounter(
            name = "Pullups",
            amount = 25,
            incrementStep = 5,
            dailyGoal = 50,
            weeklyGoal = 300,
            monthlyGoal = 1200,
            yearlyGoal = 10000
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.counters.value.size)
        val created = viewModel.counters.value[0].counter
        assertEquals("Pullups", created.name)
        assertEquals(25, created.lastIncrementAmount)
        assertEquals(5, created.incrementStep)
        assertEquals(50, created.dailyGoal)
        assertEquals(300, created.weeklyGoal)
        assertEquals(1200, created.monthlyGoal)
        assertEquals(10000, created.yearlyGoal)

        // Updating step/amount/expanded without updateGoals=true sends PatchField.Unchanged for goals
        val nextAmount = adjustIncrementByStep(created.lastIncrementAmount, created.incrementStep, +1)
        viewModel.updateCounter(created.copy(lastIncrementAmount = nextAmount, incrementStep = 10, isExpanded = false))
        testDispatcher.scheduler.advanceUntilIdle()

        val afterToggle = viewModel.counters.value[0].counter
        assertEquals(30, afterToggle.lastIncrementAmount)
        assertEquals(10, afterToggle.incrementStep)
        assertEquals(30, fakeRepo.lastUpdatedIncrementAmount)
        assertEquals(10, fakeRepo.lastUpdatedIncrementStep)
        assertEquals(PatchField.Unchanged, fakeRepo.lastDailyGoalPatch)
        assertEquals(PatchField.Unchanged, fakeRepo.lastWeeklyGoalPatch)
        assertEquals(PatchField.Unchanged, fakeRepo.lastMonthlyGoalPatch)
        assertEquals(PatchField.Unchanged, fakeRepo.lastYearlyGoalPatch)
        assertEquals(50, afterToggle.dailyGoal)

        // Saving from edit dialog with updateGoals=true sends PatchField.Set (including explicit null to clear)
        viewModel.updateCounter(
            afterToggle.copy(dailyGoal = 60, weeklyGoal = null, monthlyGoal = 1500, yearlyGoal = null),
            updateGoals = true
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val afterGoalEdit = viewModel.counters.value[0].counter
        assertEquals(PatchField.Set(60), fakeRepo.lastDailyGoalPatch)
        assertEquals(PatchField.Set(null), fakeRepo.lastWeeklyGoalPatch)
        assertEquals(PatchField.Set(1500), fakeRepo.lastMonthlyGoalPatch)
        assertEquals(PatchField.Set(null), fakeRepo.lastYearlyGoalPatch)
        assertEquals(60, afterGoalEdit.dailyGoal)
        assertNull(afterGoalEdit.weeklyGoal)
        assertEquals(1500, afterGoalEdit.monthlyGoal)
        assertNull(afterGoalEdit.yearlyGoal)
    }

    private class FakeCloudCounterRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var summaries = mutableListOf<CloudCounterSummary>()
        var fetchError: Exception? = null
        var lastUpdatedIncrementAmount: Int? = null
        var lastUpdatedIncrementStep: Int? = null
        var lastDailyGoalPatch: PatchField<Int?> = PatchField.Unchanged
        var lastWeeklyGoalPatch: PatchField<Int?> = PatchField.Unchanged
        var lastMonthlyGoalPatch: PatchField<Int?> = PatchField.Unchanged
        var lastYearlyGoalPatch: PatchField<Int?> = PatchField.Unchanged

        override suspend fun fetchCounters(
            dayStartMs: Long,
            weekStartMs: Long?,
            monthStartMs: Long?,
            yearStartMs: Long?
        ): List<CloudCounterSummary> {
            fetchError?.let { throw it }
            return summaries.toList()
        }

        override suspend fun addCounter(
            name: String,
            initialIncrement: Int,
            incrementStep: Int,
            dailyGoal: Int?,
            weeklyGoal: Int?,
            monthlyGoal: Int?,
            yearlyGoal: Int?
        ): CloudCounter {
            val created = CloudCounter(
                id = "c-${summaries.size + 1}",
                name = name,
                currentCount = 0,
                lastIncrementAmount = initialIncrement,
                incrementStep = incrementStep,
                dailyGoal = dailyGoal,
                weeklyGoal = weeklyGoal,
                monthlyGoal = monthlyGoal,
                yearlyGoal = yearlyGoal
            )
            summaries.add(CloudCounterSummary(counter = created, addedToday = 0, latestLog = null))
            return created
        }

        override suspend fun updateCounter(
            counterId: String,
            name: String?,
            lastIncrementAmount: Int?,
            incrementStep: Int?,
            isExpanded: Boolean?,
            sortOrder: Int?,
            dailyGoal: PatchField<Int?>,
            weeklyGoal: PatchField<Int?>,
            monthlyGoal: PatchField<Int?>,
            yearlyGoal: PatchField<Int?>
        ): CloudCounter {
            lastUpdatedIncrementAmount = lastIncrementAmount
            lastUpdatedIncrementStep = incrementStep
            lastDailyGoalPatch = dailyGoal
            lastWeeklyGoalPatch = weeklyGoal
            lastMonthlyGoalPatch = monthlyGoal
            lastYearlyGoalPatch = yearlyGoal
            val idx = summaries.indexOfFirst { it.counter.id == counterId }
            val existing = summaries[idx]
            val updated = existing.counter.copy(
                name = name ?: existing.counter.name,
                lastIncrementAmount = lastIncrementAmount ?: existing.counter.lastIncrementAmount,
                incrementStep = incrementStep ?: existing.counter.incrementStep,
                isExpanded = isExpanded ?: existing.counter.isExpanded,
                sortOrder = sortOrder ?: existing.counter.sortOrder,
                dailyGoal = if (dailyGoal is PatchField.Set) dailyGoal.value else existing.counter.dailyGoal,
                weeklyGoal = if (weeklyGoal is PatchField.Set) weeklyGoal.value else existing.counter.weeklyGoal,
                monthlyGoal = if (monthlyGoal is PatchField.Set) monthlyGoal.value else existing.counter.monthlyGoal,
                yearlyGoal = if (yearlyGoal is PatchField.Set) yearlyGoal.value else existing.counter.yearlyGoal
            )
            summaries[idx] = existing.copy(counter = updated)
            return updated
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
                addedThisWeek = existing.addedThisWeek + amount,
                addedThisMonth = existing.addedThisMonth + amount,
                addedThisYear = existing.addedThisYear + amount,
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
                addedThisWeek = (existing.addedThisWeek - delta).coerceAtLeast(0),
                addedThisMonth = (existing.addedThisMonth - delta).coerceAtLeast(0),
                addedThisYear = (existing.addedThisYear - delta).coerceAtLeast(0),
                latestLog = null
            )
            return CloudUndoResult(counter = updatedCounter, undoneLog = undone)
        }
    }
}
