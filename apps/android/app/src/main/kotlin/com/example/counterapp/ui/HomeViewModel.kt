package com.example.counterapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import java.util.Calendar
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CounterUiModel(
    val counter: CloudCounter,
    val addedToday: Int,
    val latestLog: CloudEventLog? = null
)

fun parsePositiveStep(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it > 0 }

fun adjustIncrementByStep(currentAmount: Int, step: Int, deltaSign: Int): Int {
    val safeStep = step.coerceAtLeast(1).toLong()
    val sign = deltaSign.coerceIn(-1, 1).toLong()
    val next = currentAmount.toLong() + (sign * safeStep)
    return next.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
}

class HomeViewModel(
    private val repository: CloudCounterRepository,
    private val dayStartMsProvider: () -> Long = { defaultMidnightTodayMs() }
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
            val summaries = repository.fetchCounters(dayStartMsProvider())
            _counters.value = summaries.map { summary ->
                CounterUiModel(
                    counter = summary.counter,
                    addedToday = summary.addedToday,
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

    fun addCounter(name: String, amount: Int, incrementStep: Int = 1) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val created = repository.addCounter(
                    name = trimmedName,
                    initialIncrement = amount.coerceAtLeast(1),
                    incrementStep = incrementStep.coerceAtLeast(1)
                )
                _counters.value = _counters.value + CounterUiModel(
                    counter = created,
                    addedToday = 0,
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
                val dayStartMs = dayStartMsProvider()
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == counter.id) {
                        val todayDelta = if (!result.idempotentReplay && result.log.timestamp >= dayStartMs) {
                            result.log.amountChanged
                        } else {
                            0
                        }
                        item.copy(
                            counter = result.counter,
                            addedToday = item.addedToday + todayDelta,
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

    fun updateCounter(counter: CloudCounter) {
        val normalized = counter.copy(
            lastIncrementAmount = counter.lastIncrementAmount.coerceAtLeast(1),
            incrementStep = counter.incrementStep.coerceAtLeast(1)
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
                    sortOrder = normalized.sortOrder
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
        fun defaultMidnightTodayMs(): Long {
            val calendar = Calendar.getInstance()
            calendar.set(Calendar.HOUR_OF_DAY, 0)
            calendar.set(Calendar.MINUTE, 0)
            calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            return calendar.timeInMillis
        }
    }
}
