package com.example.counterapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.ui.components.ChartBucketPoint
import com.example.counterapp.ui.components.ChartGoalLine
import com.example.counterapp.ui.components.ChartMode
import com.example.counterapp.ui.theme.GoalColors
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

fun buildGoalLines(
    counter: CloudCounter?,
    allLogs: List<CloudEventLog>,
    window: HistoryWindow,
    mode: ChartMode,
    zoneId: ZoneId = ZoneId.systemDefault()
): List<ChartGoalLine> {
    if (counter == null) return emptyList()

    return when (mode) {
        ChartMode.DELTA -> buildList {
            when (window.range) {
                HistoryRange.DAY -> Unit
                HistoryRange.WEEK -> counter.dailyGoal?.takeIf { it > 0 }?.let {
                    add(ChartGoalLine(label = "Daily", value = it, color = GoalColors.Daily, isPrimary = true))
                }
                HistoryRange.FOUR_WEEKS, HistoryRange.QUARTER -> counter.weeklyGoal?.takeIf { it > 0 }?.let {
                    add(ChartGoalLine(label = "Weekly", value = it, color = GoalColors.Weekly, isPrimary = true))
                }
                HistoryRange.YEAR -> counter.monthlyGoal?.takeIf { it > 0 }?.let {
                    add(ChartGoalLine(label = "Monthly", value = it, color = GoalColors.Monthly, isPrimary = true))
                }
            }
        }

        ChartMode.CUMULATIVE -> {
            val anchor = window.endDate
            fun cumulativeThreshold(periodStartDate: LocalDate, goal: Int): Int {
                val baseline = closingCountBefore(periodStartDate, allLogs, zoneId)
                return (baseline.toLong() + goal.toLong())
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    .toInt()
            }

            buildList {
                fun addDaily(isPrimary: Boolean) {
                    counter.dailyGoal?.takeIf { it > 0 }?.let { goal ->
                        add(
                            ChartGoalLine(
                                label = "Daily",
                                value = cumulativeThreshold(anchor, goal),
                                color = GoalColors.Daily,
                                isPrimary = isPrimary
                            )
                        )
                    }
                }

                fun addWeekly(isPrimary: Boolean) {
                    counter.weeklyGoal?.takeIf { it > 0 }?.let { goal ->
                        add(
                            ChartGoalLine(
                                label = "Weekly",
                                value = cumulativeThreshold(anchor.minusDays(6L), goal),
                                color = GoalColors.Weekly,
                                isPrimary = isPrimary
                            )
                        )
                    }
                }

                fun addMonthly(isPrimary: Boolean) {
                    counter.monthlyGoal?.takeIf { it > 0 }?.let { goal ->
                        add(
                            ChartGoalLine(
                                label = "Monthly",
                                value = cumulativeThreshold(anchor.withDayOfMonth(1), goal),
                                color = GoalColors.Monthly,
                                isPrimary = isPrimary
                            )
                        )
                    }
                }

                fun addYearly(isPrimary: Boolean) {
                    counter.yearlyGoal?.takeIf { it > 0 }?.let { goal ->
                        add(
                            ChartGoalLine(
                                label = "Yearly",
                                value = cumulativeThreshold(anchor.withDayOfYear(1), goal),
                                color = GoalColors.Yearly,
                                isPrimary = isPrimary
                            )
                        )
                    }
                }

                when (window.range) {
                    HistoryRange.DAY -> {
                        addDaily(isPrimary = true)
                        addWeekly(isPrimary = false)
                        addMonthly(isPrimary = false)
                        addYearly(isPrimary = false)
                    }
                    HistoryRange.WEEK -> {
                        addWeekly(isPrimary = true)
                        addMonthly(isPrimary = false)
                        addYearly(isPrimary = false)
                    }
                    HistoryRange.FOUR_WEEKS, HistoryRange.QUARTER -> {
                        addMonthly(isPrimary = false)
                        addYearly(isPrimary = false)
                    }
                    HistoryRange.YEAR -> {
                        addYearly(isPrimary = true)
                    }
                }
            }
        }
    }
}

class HistoryViewModel(
    private val repository: CloudCounterRepository,
    private val counterId: String,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val todayProvider: () -> LocalDate = { LocalDate.now(zoneId) },
    private val beforeLoadFlush: suspend () -> Unit = {}
) : ViewModel() {

    private val _counter = MutableStateFlow<CloudCounter?>(null)
    val counter: StateFlow<CloudCounter?> = _counter.asStateFlow()

    private val _logs = MutableStateFlow<List<CloudEventLog>>(emptyList())
    val logs: StateFlow<List<CloudEventLog>> = _logs.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _selectedRange = MutableStateFlow(HistoryRange.WEEK)
    val selectedRange: StateFlow<HistoryRange> = _selectedRange.asStateFlow()

    private val _chartMode = MutableStateFlow(ChartMode.DELTA)
    val chartMode: StateFlow<ChartMode> = _chartMode.asStateFlow()

    private val _windowOffset = MutableStateFlow(0)
    val windowOffset: StateFlow<Int> = _windowOffset.asStateFlow()

    val canGoNext: StateFlow<Boolean> = _windowOffset
        .map { it < 0 }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = false
        )

    val windowAggregation: StateFlow<HistoryWindowAggregation> = combine(
        _logs,
        _selectedRange,
        _windowOffset
    ) { allLogs, range, offset ->
        val window = computeHistoryWindow(
            range = range,
            today = todayProvider(),
            windowOffset = offset,
            zoneId = zoneId
        )
        aggregateHistoryWindow(
            allLogs = allLogs,
            window = window,
            zoneId = zoneId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = aggregateHistoryWindow(
            allLogs = emptyList(),
            window = computeHistoryWindow(
                range = HistoryRange.WEEK,
                today = todayProvider(),
                windowOffset = 0,
                zoneId = zoneId
            ),
            zoneId = zoneId
        )
    )

    val chartPoints: StateFlow<List<ChartBucketPoint>> = windowAggregation
        .map { aggregation -> aggregation.toChartPoints() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = windowAggregation.value.toChartPoints()
        )

    val goalLines: StateFlow<List<ChartGoalLine>> = combine(
        _counter,
        _logs,
        windowAggregation,
        _chartMode
    ) { counter, allLogs, aggregation, mode ->
        buildGoalLines(
            counter = counter,
            allLogs = allLogs,
            window = aggregation.window,
            mode = mode,
            zoneId = zoneId
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            loadHistory(showLoading = true)
        }
    }

    private suspend fun loadHistory(showLoading: Boolean) {
        if (showLoading) {
            _isLoading.value = true
        }
        _errorMessage.value = null
        try {
            try {
                beforeLoadFlush()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                // Best-effort flush before reading history from server.
            }
            val summary = repository.getCounter(counterId)
            val fetchedLogs = repository.getLogsForCounter(counterId)
            _counter.value = summary.counter
            _logs.value = fetchedLogs
        } catch (e: Exception) {
            _errorMessage.value = formatError(e)
        } finally {
            if (showLoading) {
                _isLoading.value = false
            }
        }
    }

    fun clearError() {
        _errorMessage.value = null
    }

    fun setRange(range: HistoryRange) {
        _selectedRange.value = range
        _windowOffset.value = 0
    }

    fun setChartMode(mode: ChartMode) {
        _chartMode.value = mode
    }

    fun previousWindow() {
        _windowOffset.value -= 1
    }

    fun nextWindow() {
        _windowOffset.value = (_windowOffset.value + 1).coerceAtMost(0)
    }

    fun updateLog(logId: String, newAmount: Int, newTimestamp: Long) {
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val updatedCounter = repository.updateLogAndRecalculate(
                    counterId = counterId,
                    logId = logId,
                    newAmount = newAmount,
                    newTimestampMs = newTimestamp
                )
                _counter.value = updatedCounter
                loadHistory(showLoading = false)
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun deleteLog(logId: String) {
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val updatedCounter = repository.deleteLogAndRecalculate(
                    counterId = counterId,
                    logId = logId
                )
                _counter.value = updatedCounter
                loadHistory(showLoading = false)
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            }
        }
    }

    private fun formatError(e: Exception): String = when (e) {
        is ApiClientException -> e.message
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Request failed"
    }

    private fun HistoryWindowAggregation.toChartPoints(): List<ChartBucketPoint> =
        buckets.map { bucket ->
            ChartBucketPoint(
                label = bucket.axisLabel,
                delta = bucket.delta,
                cumulative = bucket.closingCount
            )
        }
}
