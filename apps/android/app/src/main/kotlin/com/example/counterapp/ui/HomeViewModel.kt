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

enum class DataTransferFormat {
    JSON,
    TEXT
}

data class CounterUiModel(
    val counter: CloudCounter,
    val addedToday: Int,
    val latestLog: CloudEventLog? = null
)

data class ExportDataPayload(
    val format: DataTransferFormat,
    val content: String
)

sealed class ImportStatus {
    object Idle : ImportStatus()
    data class Success(val results: Map<String, Int>) : ImportStatus()
    data class Error(val message: String) : ImportStatus()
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

    private val _importStatus = MutableStateFlow<ImportStatus>(ImportStatus.Idle)
    val importStatus: StateFlow<ImportStatus> = _importStatus.asStateFlow()

    private val _exportPayload = MutableStateFlow<ExportDataPayload?>(null)
    val exportPayload: StateFlow<ExportDataPayload?> = _exportPayload.asStateFlow()

    private val _isExporting = MutableStateFlow(false)
    val isExporting: StateFlow<Boolean> = _isExporting.asStateFlow()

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

    fun addCounter(name: String, amount: Int) {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val created = repository.addCounter(trimmedName, amount.coerceAtLeast(1))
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
        val previous = _counters.value
        _counters.value = previous.map { item ->
            if (item.counter.id == counter.id) item.copy(counter = counter) else item
        }
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                val updated = repository.updateCounter(
                    counterId = counter.id,
                    name = counter.name,
                    lastIncrementAmount = counter.lastIncrementAmount.coerceAtLeast(1),
                    isExpanded = counter.isExpanded,
                    sortOrder = counter.sortOrder
                )
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == counter.id) item.copy(counter = updated) else item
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

    fun importData(content: String, format: DataTransferFormat = DataTransferFormat.JSON) {
        viewModelScope.launch {
            try {
                val results = when (format) {
                    DataTransferFormat.JSON -> repository.importLosslessJson(content)
                    DataTransferFormat.TEXT -> repository.importLegacyText(content)
                }
                _importStatus.value = ImportStatus.Success(results)
                loadCounters(showLoading = false)
            } catch (e: Exception) {
                _importStatus.value = ImportStatus.Error(formatError(e))
            }
        }
    }

    fun clearImportStatus() {
        _importStatus.value = ImportStatus.Idle
    }

    fun exportData(format: DataTransferFormat = DataTransferFormat.JSON) {
        viewModelScope.launch {
            _isExporting.value = true
            _errorMessage.value = null
            try {
                val content = when (format) {
                    DataTransferFormat.JSON -> repository.exportLosslessJson()
                    DataTransferFormat.TEXT -> repository.exportLegacyText()
                }
                _exportPayload.value = ExportDataPayload(format = format, content = content)
            } catch (e: Exception) {
                _errorMessage.value = formatError(e)
            } finally {
                _isExporting.value = false
            }
        }
    }

    fun clearExportPayload() {
        _exportPayload.value = null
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
