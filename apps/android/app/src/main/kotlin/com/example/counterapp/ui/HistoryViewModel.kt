package com.example.counterapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import com.patrykandpatrick.vico.core.entry.ChartEntryModelProducer
import com.patrykandpatrick.vico.core.entry.entryOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class HistoryRange {
    LAST_7_DAYS, LAST_30_DAYS, YTD, ALL
}

data class DailyAggregation(
    val date: LocalDate,
    val added: Int,
    val cumulative: Int
)

class HistoryViewModel(
    private val repository: CloudCounterRepository,
    private val counterId: String,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val todayProvider: () -> LocalDate = { LocalDate.now(zoneId) }
) : ViewModel() {

    val modelProducer = ChartEntryModelProducer()

    private val _counter = MutableStateFlow<CloudCounter?>(null)
    val counter: StateFlow<CloudCounter?> = _counter.asStateFlow()

    private val _logs = MutableStateFlow<List<CloudEventLog>>(emptyList())
    val logs: StateFlow<List<CloudEventLog>> = _logs.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _selectedRange = MutableStateFlow(HistoryRange.LAST_7_DAYS)
    val selectedRange: StateFlow<HistoryRange> = _selectedRange.asStateFlow()

    val dailyStats: StateFlow<List<DailyAggregation>> = combine(_logs, _selectedRange) { allLogs, range ->
        val today = todayProvider()
        val sortedLogs = allLogs.sortedWith(compareBy({ it.timestamp }, { it.seq }, { it.id }))

        val maxLogDate = if (sortedLogs.isEmpty()) {
            today
        } else {
            Instant.ofEpochMilli(sortedLogs.maxOf { it.timestamp }).atZone(zoneId).toLocalDate()
        }

        val endDate = if (maxLogDate.isAfter(today)) maxLogDate else today

        val startDate = when (range) {
            HistoryRange.LAST_7_DAYS -> today.minusDays(6)
            HistoryRange.LAST_30_DAYS -> today.minusDays(29)
            HistoryRange.YTD -> today.withDayOfYear(1)
            HistoryRange.ALL -> {
                if (sortedLogs.isEmpty()) {
                    today
                } else {
                    Instant.ofEpochMilli(sortedLogs.minOf { it.timestamp })
                        .atZone(zoneId)
                        .toLocalDate()
                }
            }
        }

        val logsByDate = sortedLogs.groupBy {
            Instant.ofEpochMilli(it.timestamp).atZone(zoneId).toLocalDate()
        }
        val dailySum = logsByDate.mapValues { (_, dayLogs) ->
            dayLogs.sumOf { it.amountChanged }
        }
        val dailyClosingTotal = logsByDate.mapValues { (_, dayLogs) ->
            dayLogs.last().resultingCount
        }

        val result = mutableListOf<DailyAggregation>()
        var current = startDate
        var lastTotal = 0

        val beforeLogs = sortedLogs.filter {
            Instant.ofEpochMilli(it.timestamp).atZone(zoneId).toLocalDate().isBefore(startDate)
        }
        if (beforeLogs.isNotEmpty()) {
            lastTotal = beforeLogs.last().resultingCount
        }

        while (!current.isAfter(endDate)) {
            val added = dailySum[current] ?: 0
            val todayTotal = dailyClosingTotal[current] ?: lastTotal

            result.add(
                DailyAggregation(
                    date = current,
                    added = added,
                    cumulative = todayTotal - added
                )
            )

            lastTotal = todayTotal
            current = current.plusDays(1)
        }
        result
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        viewModelScope.launch {
            dailyStats.collect { stats ->
                if (stats.isNotEmpty()) {
                    val cumulativeSeries = stats.mapIndexed { index, stat ->
                        entryOf(index.toFloat(), stat.cumulative.toFloat())
                    }
                    val addedSeries = stats.mapIndexed { index, stat ->
                        entryOf(index.toFloat(), stat.added.toFloat())
                    }
                    modelProducer.setEntries(listOf(cumulativeSeries, addedSeries))
                }
            }
        }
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
}
