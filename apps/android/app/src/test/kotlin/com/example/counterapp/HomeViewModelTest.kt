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
import com.example.counterapp.data.sync.InMemoryPendingIncrementStore
import com.example.counterapp.data.sync.IncrementSyncCoordinator
import com.example.counterapp.data.sync.SyncStatus
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.PeriodBoundaries
import com.example.counterapp.ui.adjustIncrementByStep
import com.example.counterapp.ui.computeGoalProgressPercent
import com.example.counterapp.ui.computePeriodBoundaries
import com.example.counterapp.ui.parsePositiveStep
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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

    @Test
    fun rapidConsecutiveTapsUpdateUiOptimisticallyBeforeNetworkCompletesAndOverlayOnRefresh() =
        runTest(testDispatcher) {
            val counter = CloudCounter(
                id = "c-1",
                name = "Pushups",
                currentCount = 100,
                lastIncrementAmount = 10,
                dailyGoal = 50
            )
            fakeRepo.summaries = mutableListOf(
                CloudCounterSummary(
                    counter = counter,
                    addedToday = 10,
                    addedThisWeek = 40,
                    addedThisMonth = 70,
                    addedThisYear = 100,
                    latestLog = CloudEventLog("l-0", "c-1", seq = 1, timestamp = dayStartMs + 100L, amountChanged = 10, resultingCount = 100)
                )
            )
            val blockNetwork = CompletableDeferred<Unit>()
            fakeRepo.incrementGate = blockNetwork

            var now = dayStartMs + 10_000L
            val store = InMemoryPendingIncrementStore()
            var eventSeq = 0
            val coordinator = IncrementSyncCoordinator(
                repository = fakeRepo,
                store = store,
                scope = this,
                activeScopeProvider = { "prod|firebase:user@example.com" },
                idGenerator = { "evt-${++eventSeq}" },
                clock = { now }
            )
            val viewModel = HomeViewModel(
                repository = fakeRepo,
                periodBoundariesProvider = { testBoundaries },
                syncCoordinator = coordinator,
                activeScopeKeyProvider = { "prod|firebase:user@example.com" },
                clock = { now }
            )
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)

            // 3 rapid taps BEFORE any network response returns
            viewModel.incrementCounter(counter, 10)
            now += 1000L
            viewModel.incrementCounter(counter, 10)
            now += 1000L
            viewModel.incrementCounter(counter, 5)

            // UI updated immediately and synchronously before scheduler advances!
            val immediate = viewModel.counters.value.single()
            assertEquals(125, immediate.counter.currentCount)
            assertEquals(35, immediate.addedToday)
            assertEquals(65, immediate.addedThisWeek)
            assertEquals(95, immediate.addedThisMonth)
            assertEquals(125, immediate.addedThisYear)
            assertEquals("pending:evt-3", immediate.latestLog?.id)
            assertEquals(5, immediate.latestLog?.amountChanged)
            assertEquals(125, immediate.latestLog?.resultingCount)
            assertEquals(3, store.loadAll().size)

            // Manual refresh while all 3 writes are still pending/in-flight must NOT jump counts backward!
            runCurrent()
            assertEquals(SyncStatus.Syncing(3), viewModel.syncStatus.value)
            viewModel.refresh()
            runCurrent()

            val afterRefreshWhilePending = viewModel.counters.value.single()
            assertEquals(125, afterRefreshWhilePending.counter.currentCount)
            assertEquals(35, afterRefreshWhilePending.addedToday)
            assertEquals(65, afterRefreshWhilePending.addedThisWeek)
            assertEquals(95, afterRefreshWhilePending.addedThisMonth)
            assertEquals(125, afterRefreshWhilePending.addedThisYear)
            assertEquals("pending:evt-3", afterRefreshWhilePending.latestLog?.id)

            // Release network gate -> all 3 drain in FIFO order -> Saved
            blockNetwork.complete(Unit)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
            assertEquals(125, viewModel.counters.value.single().counter.currentCount)
            assertEquals(listOf("evt-1", "evt-2", "evt-3"), fakeRepo.incrementKeysSeen)
            assertEquals(
                listOf(dayStartMs + 10_000L, dayStartMs + 11_000L, dayStartMs + 12_000L),
                fakeRepo.incrementTimestampsSeen
            )
        }

    @Test
    fun undoCancelsUnsentLocalIncrementWithoutCallingServerUndoAndDeleteDropsPending() =
        runTest(testDispatcher) {
            val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
            val serverLog = CloudEventLog("l-0", "c-1", seq = 1, timestamp = dayStartMs + 500L, amountChanged = 5, resultingCount = 50)
            fakeRepo.summaries = mutableListOf(
                CloudCounterSummary(
                    counter = counter,
                    addedToday = 5,
                    addedThisWeek = 5,
                    addedThisMonth = 5,
                    addedThisYear = 5,
                    latestLog = serverLog
                )
            )
            val store = InMemoryPendingIncrementStore()
            val coordinator = IncrementSyncCoordinator(
                repository = fakeRepo,
                store = store,
                scope = this,
                activeScopeProvider = { "scope-1" },
                clock = { dayStartMs + 5_000L }
            )
            val viewModel = HomeViewModel(
                repository = fakeRepo,
                periodBoundariesProvider = { testBoundaries },
                syncCoordinator = coordinator,
                activeScopeKeyProvider = { "scope-1" },
                clock = { dayStartMs + 5_000L }
            )
            testDispatcher.scheduler.advanceUntilIdle()

            // Simulate offline failure so increment stays unsent in queue (PendingRetry)
            fakeRepo.incrementError = IOException("Offline")
            viewModel.incrementCounter(counter, 10)
            runCurrent()

            assertEquals(60, viewModel.counters.value.single().counter.currentCount)
            assertEquals(15, viewModel.counters.value.single().addedToday)
            assertTrue(viewModel.syncStatus.value is SyncStatus.PendingRetry)

            // Undo cancels local unsent increment immediately without calling server /undo!
            viewModel.undoLastIncrement(viewModel.counters.value.single().counter)
            runCurrent()

            assertEquals(0, fakeRepo.undoCalls)
            assertEquals(50, viewModel.counters.value.single().counter.currentCount)
            assertEquals(5, viewModel.counters.value.single().addedToday)
            assertEquals(5, viewModel.counters.value.single().addedThisWeek)
            assertEquals(5, viewModel.counters.value.single().addedThisMonth)
            assertEquals(5, viewModel.counters.value.single().addedThisYear)
            assertEquals("l-0", viewModel.counters.value.single().latestLog?.id)
            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
            assertTrue(store.loadAll().isEmpty())

            // Enqueue another offline increment, then delete counter -> pending item is dropped
            viewModel.incrementCounter(viewModel.counters.value.single().counter, 10)
            runCurrent()
            assertEquals(1, store.loadAll().size)
            assertTrue(viewModel.syncStatus.value is SyncStatus.PendingRetry)

            viewModel.deleteCounter(viewModel.counters.value.single().counter)
            testDispatcher.scheduler.advanceUntilIdle()

            assertTrue(viewModel.counters.value.isEmpty())
            assertTrue(store.loadAll().isEmpty())
            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
        }

    @Test
    fun idempotentReplayRemovesPendingItemWithoutDoubleCounting() = runTest(testDispatcher) {
        // Simulate crash after server already processed evt-crash (count=60, addedToday=15),
        // while client outbox still has evt-crash persisted on disk.
        val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 60, lastIncrementAmount = 10)
        val serverLog = CloudEventLog("l-1", "c-1", seq = 2, timestamp = dayStartMs + 5_000L, amountChanged = 10, resultingCount = 60)
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(
                counter = counter,
                addedToday = 15,
                addedThisWeek = 15,
                addedThisMonth = 15,
                addedThisYear = 15,
                latestLog = serverLog
            )
        )
        fakeRepo.nextIncrementIsIdempotentReplay = true

        val store = InMemoryPendingIncrementStore(
            listOf(
                com.example.counterapp.data.sync.PendingIncrement(
                    clientEventId = "evt-crash",
                    scopeKey = "scope-1",
                    counterId = "c-1",
                    amount = 10,
                    timestampMs = dayStartMs + 5_000L,
                    createdAtMs = dayStartMs + 5_000L
                )
            )
        )
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 6_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
        assertTrue(store.loadAll().isEmpty())
        // Reconciled back to exact server truth (60, addedToday=15), zero double-counting!
        assertEquals(60, viewModel.counters.value.single().counter.currentCount)
        assertEquals(15, viewModel.counters.value.single().addedToday)
    }

    @Test
    fun updateCounterPreservesOptimisticCountWhenPatchReturnsStaleServerCount() = runTest(testDispatcher) {
        val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10, isExpanded = true)
        fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))
        val incrementGate = CompletableDeferred<Unit>()
        fakeRepo.incrementGate = incrementGate

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        // Tap +10 while increment is held in-flight (server still has currentCount = 50)
        viewModel.incrementCounter(counter, 10)
        runCurrent()
        assertEquals(60, viewModel.counters.value.single().counter.currentCount)

        // Collapse card -> PATCH completes immediately with stale server currentCount = 50
        viewModel.updateCounter(viewModel.counters.value.single().counter.copy(isExpanded = false))
        runCurrent()

        val afterPatch = viewModel.counters.value.single().counter
        assertFalse(afterPatch.isExpanded)
        assertEquals(60, afterPatch.currentCount)

        incrementGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(60, viewModel.counters.value.single().counter.currentCount)
    }

    @Test
    fun scopeIsolationPreventsDevPendingItemsFromOverlayingOrAffectingProdHomeState() = runTest(testDispatcher) {
        val devScope = "https://dev.example|dev:alice@example.com"
        val prodScope = "https://prod.example|firebase:alice@example.com"
        var activeScope = devScope

        val sharedIdCounter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
        fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = sharedIdCounter, addedToday = 5))

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { activeScope },
            clock = { dayStartMs + 3_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { activeScope },
            clock = { dayStartMs + 3_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        // Fail increment in DEV -> PendingRetry in DEV
        fakeRepo.incrementError = IOException("Dev offline")
        viewModel.incrementCounter(sharedIdCounter, 10)
        runCurrent()
        assertEquals(60, viewModel.counters.value.single().counter.currentCount)
        assertTrue(viewModel.syncStatus.value is SyncStatus.PendingRetry)

        // Switch to PROD
        activeScope = prodScope
        coordinator.cancelRetriesExcept(prodScope)
        fakeRepo.incrementError = null
        viewModel.onScopeChanged(prodScope)
        viewModel.refresh()
        advanceTimeBy(30_000L)
        testDispatcher.scheduler.advanceUntilIdle()

        // PROD shows clean server count (50), Saved status, and DEV item remains untouched in store
        assertEquals(50, viewModel.counters.value.single().counter.currentCount)
        assertEquals(5, viewModel.counters.value.single().addedToday)
        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
        assertEquals(1, coordinator.getPendingForScope(devScope).size)
    }

    @Test
    fun permanentSyncErrorSurfacesMessageAndReconcilesCounterFromServer() = runTest(testDispatcher) {
        val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
        fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        fakeRepo.incrementError = ApiClientException(404, "NOT_FOUND", "Counter no longer exists")
        viewModel.incrementCounter(counter, 10)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals("Counter no longer exists", viewModel.errorMessage.value)
        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
        assertEquals(50, viewModel.counters.value.single().counter.currentCount)
    }

    @Test
    fun undoAwaitsInFlightIncrementThenCallsServerUndoOrCancelsLocallyOnTransientFailure() =
        runTest(testDispatcher) {
            val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
            fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))

            val store = InMemoryPendingIncrementStore()
            val coordinator = IncrementSyncCoordinator(
                repository = fakeRepo,
                store = store,
                scope = this,
                activeScopeProvider = { "scope-1" },
                clock = { dayStartMs + 2_000L }
            )
            val viewModel = HomeViewModel(
                repository = fakeRepo,
                periodBoundariesProvider = { testBoundaries },
                syncCoordinator = coordinator,
                activeScopeKeyProvider = { "scope-1" },
                clock = { dayStartMs + 2_000L }
            )
            testDispatcher.scheduler.advanceUntilIdle()

            // Case 1: In-flight increment succeeds -> undo awaits flush then calls server /undo
            val gate1 = CompletableDeferred<Unit>()
            fakeRepo.incrementGate = gate1
            viewModel.incrementCounter(counter, 10)
            runCurrent()
            assertEquals(60, viewModel.counters.value.single().counter.currentCount)

            viewModel.undoLastIncrement(viewModel.counters.value.single().counter)
            runCurrent()
            assertEquals(0, fakeRepo.undoCalls) // Still waiting for in-flight increment

            gate1.complete(Unit)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, fakeRepo.undoCalls)
            assertEquals(50, viewModel.counters.value.single().counter.currentCount)
            assertEquals(5, viewModel.counters.value.single().addedToday)

            // Case 2: In-flight increment fails transiently -> undo cancels locally without calling /undo
            val gate2 = CompletableDeferred<Unit>()
            fakeRepo.incrementGate = gate2
            fakeRepo.incrementError = IOException("Connection dropped")
            viewModel.incrementCounter(viewModel.counters.value.single().counter, 10)
            runCurrent()
            assertEquals(60, viewModel.counters.value.single().counter.currentCount)

            viewModel.undoLastIncrement(viewModel.counters.value.single().counter)
            runCurrent()

            gate2.complete(Unit)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(1, fakeRepo.undoCalls) // Did NOT call server /undo a second time
            assertEquals(50, viewModel.counters.value.single().counter.currentCount)
            assertEquals(5, viewModel.counters.value.single().addedToday)
            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
            assertTrue(store.loadAll().isEmpty())
        }

    @Test
    fun deleteCounterPreservesPendingIncrementsWhenDeleteFailsAndDropsOnSuccess() = runTest(testDispatcher) {
        val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
        fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        // Enqueue an offline increment so 1 pending item exists on disk
        fakeRepo.incrementError = IOException("Offline")
        viewModel.incrementCounter(counter, 10)
        runCurrent()
        assertEquals(1, store.loadAll().size)

        // Attempt delete while offline -> DELETE fails -> counter restored AND pending increment preserved!
        fakeRepo.deleteError = IOException("Offline delete failed")
        viewModel.deleteCounter(viewModel.counters.value.single().counter)
        runCurrent()

        assertEquals(1, viewModel.counters.value.size)
        assertEquals(60, viewModel.counters.value.single().counter.currentCount)
        assertEquals(1, store.loadAll().size)
        assertEquals(1, coordinator.getPendingForCounter("scope-1", "c-1").size)
        assertEquals("Offline delete failed", viewModel.errorMessage.value)

        // Now server DELETE succeeds -> pending increments are dropped!
        fakeRepo.deleteError = null
        viewModel.deleteCounter(viewModel.counters.value.single().counter)
        testDispatcher.scheduler.advanceUntilIdle()

        assertTrue(viewModel.counters.value.isEmpty())
        assertTrue(store.loadAll().isEmpty())
        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
    }

    @Test
    fun undoDoesNotCallServerUndoWhenNewerPendingItemExistsOrInFlightItemReEntersFlight() =
        runTest(testDispatcher) {
            val counter = CloudCounter(id = "c-1", name = "Pushups", currentCount = 50, lastIncrementAmount = 10)
            fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))

            val store = InMemoryPendingIncrementStore()
            var seq = 0
            val coordinator = IncrementSyncCoordinator(
                repository = fakeRepo,
                store = store,
                scope = this,
                activeScopeProvider = { "scope-1" },
                idGenerator = { "evt-${++seq}" },
                clock = { dayStartMs + 2_000L }
            )
            val viewModel = HomeViewModel(
                repository = fakeRepo,
                periodBoundariesProvider = { testBoundaries },
                syncCoordinator = coordinator,
                activeScopeKeyProvider = { "scope-1" },
                clock = { dayStartMs + 2_000L }
            )
            testDispatcher.scheduler.advanceUntilIdle()

            // First increment is in-flight; user taps Undo, then BEFORE evt-1 finishes, user taps +10 again (evt-2).
            // evt-1 succeeds while evt-2 is still queued -> Undo must cancel evt-2 locally, NOT call server /undo!
            val gate1 = CompletableDeferred<Unit>()
            val gate2 = CompletableDeferred<Unit>()
            fakeRepo.incrementHandler = { key ->
                when (key) {
                    "evt-1" -> gate1.await()
                    "evt-2" -> {
                        gate2.await()
                        throw IOException("Offline")
                    }
                }
            }

            viewModel.incrementCounter(counter, 10) // evt-1 in-flight
            runCurrent()
            viewModel.undoLastIncrement(viewModel.counters.value.single().counter) // sees evt-1 InFlight, awaits drain
            runCurrent()

            // While undo is awaiting evt-1, user taps +5 (evt-2 queued)
            viewModel.incrementCounter(viewModel.counters.value.single().counter, 5)
            assertEquals(65, viewModel.counters.value.single().counter.currentCount)

            // evt-1 finishes syncing; evt-2 enters flight and fails transiently -> undo cancels evt-2 locally!
            gate1.complete(Unit)
            gate2.complete(Unit)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(0, fakeRepo.undoCalls)
            assertEquals(60, viewModel.counters.value.single().counter.currentCount)
            assertEquals(15, viewModel.counters.value.single().addedToday)
            assertTrue(store.loadAll().isEmpty())
            assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
        }

    @Test
    fun outOfOrderUpdateCounterPatchesNeverClobberNewerStateOrDoubleCount() = runTest(testDispatcher) {
        val counter = CloudCounter(
            id = "c-1",
            name = "Pushups",
            currentCount = 50,
            lastIncrementAmount = 10,
            incrementStep = 5
        )
        fakeRepo.summaries = mutableListOf(CloudCounterSummary(counter = counter, addedToday = 5))

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        val firstPatchGate = CompletableDeferred<Unit>()
        val secondPatchGate = CompletableDeferred<Unit>()
        var patchCall = 0
        fakeRepo.updateHandler = {
            patchCall += 1
            if (patchCall == 1) {
                firstPatchGate.await()
            } else {
                secondPatchGate.await()
            }
        }

        // Rapid Step + taps: 10 -> 15 (PATCH #1), then 15 -> 20 (PATCH #2)
        viewModel.updateCounter(viewModel.counters.value.single().counter.copy(lastIncrementAmount = 15))
        viewModel.updateCounter(viewModel.counters.value.single().counter.copy(lastIncrementAmount = 20))
        runCurrent()
        assertEquals(20, viewModel.counters.value.single().counter.lastIncrementAmount)

        // PATCH #2 finishes FIRST, then older PATCH #1 finishes SECOND
        secondPatchGate.complete(Unit)
        runCurrent()
        assertEquals(20, viewModel.counters.value.single().counter.lastIncrementAmount)

        firstPatchGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
        // Stale PATCH #1 must NOT clobber 20 back to 15!
        assertEquals(20, viewModel.counters.value.single().counter.lastIncrementAmount)
        assertEquals(50, viewModel.counters.value.single().counter.currentCount)

        // Now verify stale PATCH failure never rolls back a newer successful PATCH
        val failingPatchGate = CompletableDeferred<Unit>()
        val winningPatchGate = CompletableDeferred<Unit>()
        var secondRoundCall = 0
        fakeRepo.updateHandler = {
            secondRoundCall += 1
            if (secondRoundCall == 1) {
                failingPatchGate.await()
                throw IOException("Stale patch network timeout")
            } else {
                winningPatchGate.await()
            }
        }
        viewModel.updateCounter(viewModel.counters.value.single().counter.copy(lastIncrementAmount = 25))
        viewModel.updateCounter(viewModel.counters.value.single().counter.copy(lastIncrementAmount = 30))
        runCurrent()

        winningPatchGate.complete(Unit)
        runCurrent()
        assertEquals(30, viewModel.counters.value.single().counter.lastIncrementAmount)

        failingPatchGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(30, viewModel.counters.value.single().counter.lastIncrementAmount)
        assertNull(viewModel.errorMessage.value)
    }

    @Test
    fun syncedEventDivergenceReconcilesAllFourPeriodTotalsWithoutDoubleCounting() = runTest(testDispatcher) {
        val counter = CloudCounter(
            id = "c-1",
            name = "Pushups",
            currentCount = 50,
            lastIncrementAmount = 10,
            dailyGoal = 20
        )
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(
                counter = counter,
                addedToday = 5,
                addedThisWeek = 15,
                addedThisMonth = 30,
                addedThisYear = 50
            )
        )

        val incrementGate = CompletableDeferred<Unit>()
        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        // Hold increment in-flight while server ALREADY committed it (simulating HTTP response delayed after DB commit)
        fakeRepo.incrementGate = incrementGate
        viewModel.incrementCounter(counter, 10)
        runCurrent()

        // Simulate fetchCounters timing out waiting for drain (>2s) and returning server's already-committed totals
        // while pending item is STILL in the queue (causing transient double-count until syncedEvents settles)
        val serverCommitted = counter.copy(currentCount = 60, lastIncrementAmount = 10)
        var returnAlreadyCommitted = true
        fakeRepo.fetchHook = {
            if (returnAlreadyCommitted) {
                returnAlreadyCommitted = false
                listOf(
                    CloudCounterSummary(
                        counter = serverCommitted,
                        addedToday = 15,
                        addedThisWeek = 25,
                        addedThisMonth = 40,
                        addedThisYear = 60
                    )
                )
            } else {
                null
            }
        }
        viewModel.refresh()
        advanceTimeBy(2_500L)
        runCurrent()

        // Now release in-flight increment response -> syncedEvents fires with server count=60 while UI had 70
        // -> HomeViewModel must reconcile ALL 4 period totals back to exact server truth (60/15/25/40/60)!
        incrementGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        val reconciled = viewModel.counters.value.single()
        assertEquals(60, reconciled.counter.currentCount)
        assertEquals(15, reconciled.addedToday)
        assertEquals(25, reconciled.addedThisWeek)
        assertEquals(40, reconciled.addedThisMonth)
        assertEquals(60, reconciled.addedThisYear)
        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)
    }

    @Test
    fun concurrentFetchAndDrainReconcilesWithoutDoubleCountingPeriodTotals() = runTest(testDispatcher) {
        val counter = CloudCounter(
            id = "c-1",
            name = "Pushups",
            currentCount = 50,
            lastIncrementAmount = 10,
            dailyGoal = 20
        )
        fakeRepo.summaries = mutableListOf(
            CloudCounterSummary(
                counter = counter,
                addedToday = 5,
                addedThisWeek = 15,
                addedThisMonth = 30,
                addedThisYear = 50
            )
        )

        val store = InMemoryPendingIncrementStore()
        val coordinator = IncrementSyncCoordinator(
            repository = fakeRepo,
            store = store,
            scope = this,
            activeScopeProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        val viewModel = HomeViewModel(
            repository = fakeRepo,
            periodBoundariesProvider = { testBoundaries },
            syncCoordinator = coordinator,
            activeScopeKeyProvider = { "scope-1" },
            clock = { dayStartMs + 2_000L }
        )
        testDispatcher.scheduler.advanceUntilIdle()

        // Simulate a fetchCounters call that starts, then an increment is enqueued AND finishes draining
        // BEFORE fetchCounters returns stale pre-increment server totals.
        val fetchGate = CompletableDeferred<Unit>()
        var interceptedRefresh = false
        fakeRepo.fetchHook = {
            if (!interceptedRefresh) {
                interceptedRefresh = true
                // Capture stale snapshot before awaiting gate
                val staleSnapshot = fakeRepo.summaries.toList()
                fetchGate.await()
                staleSnapshot
            } else {
                null
            }
        }

        viewModel.refresh()
        runCurrent()

        // Enqueue +10 while refresh is suspended inside fetchCounters -> drains completely on server (count=60, today=15)
        viewModel.incrementCounter(viewModel.counters.value.single().counter, 10)
        runCurrent()
        assertEquals(SyncStatus.Saved, viewModel.syncStatus.value)

        // Now release stale fetchCounters response -> drainCompletionVersion changed mid-fetch,
        // so HomeViewModel must reconcile to exact server totals (60 / 15 / 25 / 40 / 60), neither dropped nor double-counted!
        fetchGate.complete(Unit)
        testDispatcher.scheduler.advanceUntilIdle()

        val reconciled = viewModel.counters.value.single()
        assertEquals(60, reconciled.counter.currentCount)
        assertEquals(15, reconciled.addedToday)
        assertEquals(25, reconciled.addedThisWeek)
        assertEquals(40, reconciled.addedThisMonth)
        assertEquals(60, reconciled.addedThisYear)
    }

    private class FakeCloudCounterRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var summaries = mutableListOf<CloudCounterSummary>()
        var fetchError: Exception? = null
        var deleteError: Exception? = null
        var incrementError: Exception? = null
        var incrementGate: CompletableDeferred<Unit>? = null
        var incrementHandler: (suspend (String?) -> Unit)? = null
        var updateHandler: (suspend () -> Unit)? = null
        var fetchHook: (suspend () -> List<CloudCounterSummary>?)? = null
        var nextIncrementIsIdempotentReplay: Boolean = false
        val incrementKeysSeen = mutableListOf<String?>()
        val incrementTimestampsSeen = mutableListOf<Long?>()
        var undoCalls: Int = 0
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
            fetchHook?.invoke()?.let { return it }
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
            updateHandler?.invoke()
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

        override suspend fun incrementCounter(
            counterId: String,
            amount: Int,
            timestampMs: Long?,
            idempotencyKey: String?
        ): CloudIncrementResult {
            incrementKeysSeen += idempotencyKey
            incrementTimestampsSeen += timestampMs
            incrementHandler?.invoke(idempotencyKey)
            incrementGate?.await()
            incrementError?.let { throw it }

            val idx = summaries.indexOfFirst { it.counter.id == counterId }
            val existing = summaries[idx]
            if (nextIncrementIsIdempotentReplay) {
                nextIncrementIsIdempotentReplay = false
                val log = existing.latestLog ?: CloudEventLog(
                    id = "l-replay",
                    counterId = counterId,
                    seq = 1L,
                    timestamp = timestampMs ?: 1_700_000_005_000L,
                    amountChanged = amount,
                    resultingCount = existing.counter.currentCount
                )
                return CloudIncrementResult(
                    counter = existing.counter,
                    log = log,
                    idempotentReplay = true
                )
            }
            val updatedCounter = existing.counter.copy(
                currentCount = existing.counter.currentCount + amount,
                lastIncrementAmount = amount
            )
            val newLog = CloudEventLog(
                id = "l-inc-${incrementKeysSeen.size}",
                counterId = counterId,
                seq = (existing.latestLog?.seq ?: 0L) + 1L,
                timestamp = timestampMs ?: 1_700_000_005_000L,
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

        override suspend fun deleteCounter(counterId: String) {
            deleteError?.let { throw it }
            summaries.removeAll { it.counter.id == counterId }
        }

        override suspend fun undoLastIncrement(counterId: String): CloudUndoResult {
            undoCalls += 1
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
