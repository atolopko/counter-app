package com.example.counterapp

import com.example.counterapp.data.Counter
import com.example.counterapp.data.CounterRepository
import com.example.counterapp.data.CounterSum
import com.example.counterapp.data.EventLog
import com.example.counterapp.ui.HomeViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var repository: CounterRepository
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        repository = mock(CounterRepository::class.java)
        
        val counters = listOf(Counter(id = 1, name = "Test", currentCount = 5))
        val todaySums = listOf(CounterSum(counterId = 1, total = 3))
        val latestLog = EventLog(
            id = 10,
            counterId = 1,
            timestamp = 1_700_000_000_000L,
            amountChanged = 3,
            resultingCount = 5
        )
        `when`(repository.allCounters).thenReturn(flowOf(counters))
        `when`(repository.getTodaySums(anyLong())).thenReturn(flowOf(todaySums))
        `when`(repository.latestLogsForAllCounters).thenReturn(flowOf(listOf(latestLog)))
        
        viewModel = HomeViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `counters flow should emit repository data`() = runTest(testDispatcher) {
        val collectJob = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.counters.collect {}
        }
        testDispatcher.scheduler.advanceUntilIdle()
        val counters = viewModel.counters.value
        assertEquals(1, counters.size)
        assertEquals("Test", counters[0].counter.name)
        assertEquals(5, counters[0].counter.currentCount)
        assertEquals(3, counters[0].addedToday)
        assertEquals(10L, counters[0].latestLog?.id)
        collectJob.cancel()
    }
}
