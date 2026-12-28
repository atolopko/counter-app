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
import com.example.counterapp.ui.HomeViewModel
import com.example.counterapp.ui.adjustIncrementByStep
import com.example.counterapp.ui.parsePositiveStep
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
    fun adjustIncrementByStepAddsSubtractsAndClampsToAtLeastOne() {
        assertEquals(30, adjustIncrementByStep(currentAmount = 25, step = 5, deltaSign = +1))
        assertEquals(20, adjustIncrementByStep(currentAmount = 25, step = 5, deltaSign = -1))
        assertEquals(1, adjustIncrementByStep(currentAmount = 3, step = 5, deltaSign = -1))
        assertEquals(1, adjustIncrementByStep(currentAmount = 1, step = 5, deltaSign = -1))
        assertEquals(11, adjustIncrementByStep(currentAmount = 10, step = 0, deltaSign = +1))
        assertEquals(Int.MAX_VALUE, adjustIncrementByStep(currentAmount = Int.MAX_VALUE - 2, step = 10, deltaSign = +1))
    }

    @Test
    fun addCounterAndUpdateCounterPersistIncrementStep() = runTest(testDispatcher) {
        val viewModel = HomeViewModel(fakeRepo, dayStartMsProvider = { dayStartMs })
        testDispatcher.scheduler.advanceUntilIdle()

        viewModel.addCounter(name = "Pullups", amount = 25, incrementStep = 5)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(1, viewModel.counters.value.size)
        val created = viewModel.counters.value[0].counter
        assertEquals("Pullups", created.name)
        assertEquals(25, created.lastIncrementAmount)
        assertEquals(5, created.incrementStep)

        val nextAmount = adjustIncrementByStep(created.lastIncrementAmount, created.incrementStep, +1)
        viewModel.updateCounter(created.copy(lastIncrementAmount = nextAmount, incrementStep = 10))
        testDispatcher.scheduler.advanceUntilIdle()

        val updated = viewModel.counters.value[0].counter
        assertEquals(30, updated.lastIncrementAmount)
        assertEquals(10, updated.incrementStep)
        assertEquals(30, fakeRepo.lastUpdatedIncrementAmount)
        assertEquals(10, fakeRepo.lastUpdatedIncrementStep)
    }

    private class FakeCloudCounterRepository : CloudCounterRepository(
        apiClient = CounterApiClient(configProvider = { ServerConfig() })
    ) {
        var summaries = mutableListOf<CloudCounterSummary>()
        var fetchError: Exception? = null
        var lastUpdatedIncrementAmount: Int? = null
        var lastUpdatedIncrementStep: Int? = null

        override suspend fun fetchCounters(dayStartMs: Long): List<CloudCounterSummary> {
            fetchError?.let { throw it }
            return summaries.toList()
        }

        override suspend fun addCounter(
            name: String,
            initialIncrement: Int,
            incrementStep: Int
        ): CloudCounter {
            val created = CloudCounter(
                id = "c-${summaries.size + 1}",
                name = name,
                currentCount = 0,
                lastIncrementAmount = initialIncrement,
                incrementStep = incrementStep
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
            sortOrder: Int?
        ): CloudCounter {
            lastUpdatedIncrementAmount = lastIncrementAmount
            lastUpdatedIncrementStep = incrementStep
            val idx = summaries.indexOfFirst { it.counter.id == counterId }
            val existing = summaries[idx]
            val updated = existing.counter.copy(
                name = name ?: existing.counter.name,
                lastIncrementAmount = lastIncrementAmount ?: existing.counter.lastIncrementAmount,
                incrementStep = incrementStep ?: existing.counter.incrementStep,
                isExpanded = isExpanded ?: existing.counter.isExpanded,
                sortOrder = sortOrder ?: existing.counter.sortOrder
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
    }
}
