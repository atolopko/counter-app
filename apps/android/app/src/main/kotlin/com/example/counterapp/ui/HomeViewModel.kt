package com.example.counterapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.PatchField
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PeriodBoundaries(
    val dayStartMs: Long,
    val weekStartMs: Long,
    val monthStartMs: Long,
    val yearStartMs: Long
)

data class CounterUiModel(
    val counter: CloudCounter,
    val addedToday: Int,
    val addedThisWeek: Int = 0,
    val addedThisMonth: Int = 0,
    val addedThisYear: Int = 0,
    val latestLog: CloudEventLog? = null
)

fun parsePositiveStep(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it > 0 }

fun computeGoalProgressPercent(added: Int, goal: Int): Int {
    if (goal <= 0) return 0
    return ((added.coerceAtLeast(0).toDouble() / goal.toDouble()) * 100.0).roundToInt()
}

fun computePeriodBoundaries(
    zoneId: ZoneId = ZoneId.systemDefault(),
    today: LocalDate = LocalDate.now(zoneId)
): PeriodBoundaries = PeriodBoundaries(
    dayStartMs = today.atStartOfDay(zoneId).toInstant().toEpochMilli(),
    weekStartMs = today.minusDays(6).atStartOfDay(zoneId).toInstant().toEpochMilli(),
    monthStartMs = today.withDayOfMonth(1).atStartOfDay(zoneId).toInstant().toEpochMilli(),
    yearStartMs = today.withDayOfYear(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
)

fun adjustIncrementByStep(currentAmount: Int, step: Int, deltaSign: Int): Int {
    val safeStep = step.coerceAtLeast(1).toLong()
    val sign = deltaSign.coerceIn(-1, 1).toLong()
    val next = currentAmount.toLong() + (sign * safeStep)
    return next.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
}

class HomeViewModel(
    private val repository: CloudCounterRepository,
    private val periodBoundariesProvider: () -> PeriodBoundaries = { defaultPeriodBoundaries() }
) : ViewModel() {

    private val _counters = MutableStateFlow<List<CounterUiModel>>(emptyList())
    val counters: StateFlow<List<CounterUiModel>> = _counters.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            loadCounters(showLoading = true)
        }
    }

    private suspend fun loadCounters(showLoading: Boolean) {
        if (showLoading) {
            _isLoading.value = true
        }
        _errorMessage.value = null
        try {
            val boundaries = periodBoundariesProvider()
            val summaries = repository.fetchCounters(
                dayStartMs = boundaries.dayStartMs,
                weekStartMs = boundaries.weekStartMs,
                monthStartMs = boundaries.monthStartMs,
                yearStartMs = boundaries.yearStartMs
            )
            _counters.value = summaries.map { summary ->
                CounterUiModel(
                    counter = summary.counter,
                    addedToday = summary.addedToday,
                    addedThisWeek = summary.addedThisWeek,
                    addedThisMonth = summary.addedThisMonth,
                    addedThisYear = summary.addedThisYear,
                    latestLog = summary.latestLog
                )
            }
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

    fun addCounter(
        name: String,
        amount: Int,
        incrementStep: Int = 1,
        dailyGoal: Int? = null,
        weeklyGoal: Int? = null,
        monthlyGoal: Int? = null,
        yearlyGoal: Int? = null
    ) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val created = repository.addCounter(
                    name = trimmedName,
                    initialIncrement = amount.coerceAtLeast(1),
                    incrementStep = incrementStep.coerceAtLeast(1),
                    dailyGoal = dailyGoal?.takeIf { it > 0 },
                    weeklyGoal = weeklyGoal?.takeIf { it > 0 },
                    monthlyGoal = monthlyGoal?.takeIf { it > 0 },
                    yearlyGoal = yearlyGoal?.takeIf { it > 0 }
                )
                _counters.value = _counters.value + CounterUiModel(
                    counter = created,
                    addedToday = 0,
                    addedThisWeek = 0,
                    addedThisMonth = 0,
                    addedThisYear = 0,
                    latestLog = null
                )
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun incrementCounter(counter: CloudCounter, amount: Int) {
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val result = repository.incrementCounter(counter.id, amount)
                val boundaries = periodBoundariesProvider()
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == counter.id) {
                        val ts = result.log.timestamp
                        val delta = if (result.idempotentReplay) 0 else result.log.amountChanged
                        item.copy(
                            counter = result.counter,
                            addedToday = item.addedToday + if (ts >= boundaries.dayStartMs) delta else 0,
                            addedThisWeek = item.addedThisWeek + if (ts >= boundaries.weekStartMs) delta else 0,
                            addedThisMonth = item.addedThisMonth + if (ts >= boundaries.monthStartMs) delta else 0,
                            addedThisYear = item.addedThisYear + if (ts >= boundaries.yearStartMs) delta else 0,
                            latestLog = result.log
                        )
                    } else {
                        item
                    }
                }
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun updateCounter(counter: CloudCounter, updateGoals: Boolean = false) {
        val normalized = counter.copy(
            lastIncrementAmount = counter.lastIncrementAmount.coerceAtLeast(1),
            incrementStep = counter.incrementStep.coerceAtLeast(1),
            dailyGoal = counter.dailyGoal?.takeIf { it > 0 },
            weeklyGoal = counter.weeklyGoal?.takeIf { it > 0 },
            monthlyGoal = counter.monthlyGoal?.takeIf { it > 0 },
            yearlyGoal = counter.yearlyGoal?.takeIf { it > 0 }
        )
        val previous = _counters.value
        _counters.value = previous.map { item ->
            if (item.counter.id == normalized.id) item.copy(counter = normalized) else item
        }
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val updated = repository.updateCounter(
                    counterId = normalized.id,
                    name = normalized.name,
                    lastIncrementAmount = normalized.lastIncrementAmount,
                    incrementStep = normalized.incrementStep,
                    isExpanded = normalized.isExpanded,
                    sortOrder = normalized.sortOrder,
                    dailyGoal = if (updateGoals) PatchField.Set(normalized.dailyGoal) else PatchField.Unchanged,
                    weeklyGoal = if (updateGoals) PatchField.Set(normalized.weeklyGoal) else PatchField.Unchanged,
                    monthlyGoal = if (updateGoals) PatchField.Set(normalized.monthlyGoal) else PatchField.Unchanged,
                    yearlyGoal = if (updateGoals) PatchField.Set(normalized.yearlyGoal) else PatchField.Unchanged
                )
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == normalized.id) item.copy(counter = updated) else item
                }
            } catch (e: Exception) {
                _counters.value = previous
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun undoLastIncrement(counter: CloudCounter) {
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val result = repository.undoLastIncrement(counter.id)
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == counter.id) {
                        item.copy(counter = result.counter)
                    } else {
                        item
                    }
                }
                loadCounters(showLoading = false)
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun deleteCounter(counter: CloudCounter) {
        val previous = _counters.value
        _counters.value = previous.filterNot { it.counter.id == counter.id }
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                repository.deleteCounter(counter.id)
            } catch (e: Exception) {
                _counters.value = previous
                _errorMessage.value = formatError(e)
            }
        }
    }

    private fun formatError(e: Exception): String = when (e) {
        is ApiClientException -> e.message
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Request failed"
    }

    companion object {
        fun defaultPeriodBoundaries(
            zoneId: ZoneId = ZoneId.systemDefault(),
            today: LocalDate = LocalDate.now(zoneId)
        ): PeriodBoundaries = computePeriodBoundaries(zoneId = zoneId, today = today)
    }
}
