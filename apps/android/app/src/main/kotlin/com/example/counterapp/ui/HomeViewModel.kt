package com.example.counterapp.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounter
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.data.PatchField
import com.example.counterapp.data.sync.CancelPendingOutcome
import com.example.counterapp.data.sync.InMemoryPendingIncrementStore
import com.example.counterapp.data.sync.IncrementSyncCoordinator
import com.example.counterapp.data.sync.ItemResolution
import com.example.counterapp.data.sync.PendingIncrement
import com.example.counterapp.data.sync.SyncStatus
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModel(
    private val repository: CloudCounterRepository,
    private val periodBoundariesProvider: () -> PeriodBoundaries = { defaultPeriodBoundaries() },
    syncCoordinator: IncrementSyncCoordinator? = null,
    private val activeScopeKeyProvider: () -> String = { DEFAULT_SYNC_SCOPE },
    private val clock: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    private val coordinator: IncrementSyncCoordinator = syncCoordinator ?: IncrementSyncCoordinator(
        repository = repository,
        store = InMemoryPendingIncrementStore(),
        scope = viewModelScope,
        activeScopeProvider = { activeScopeKeyProvider() },
        clock = clock
    )

    private val _activeScopeKey = MutableStateFlow(activeScopeKeyProvider())
    private val lastServerLatestLogs = mutableMapOf<String, CloudEventLog?>()
    private val counterUpdateGeneration = mutableMapOf<String, Long>()
    private val counterConfirmedGeneration = mutableMapOf<String, Long>()
    private val counterRollbackBase = mutableMapOf<String, CloudCounter>()

    private val _counters = MutableStateFlow<List<CounterUiModel>>(emptyList())
    val counters: StateFlow<List<CounterUiModel>> = _counters.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    val syncStatus: StateFlow<SyncStatus> = _activeScopeKey
        .flatMapLatest { scopeKey -> coordinator.observeSyncStatus(scopeKey) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = coordinator.getSyncStatus(_activeScopeKey.value)
        )

    init {
        observeSyncCoordinatorEvents()
        refresh()
    }

    private fun observeSyncCoordinatorEvents() {
        viewModelScope.launch {
            coordinator.syncedEvents.collect { event ->
                val currentScope = activeScopeKeyProvider()
                if (event.item.scopeKey != currentScope) return@collect
                lastServerLatestLogs[event.item.counterId] = event.result.log

                if (event.result.idempotentReplay) {
                    // Reconcile server totals so an idempotent replay after a crash never double-counts.
                    loadCounters(showLoading = false)
                    return@collect
                }

                val remainingPending = coordinator.getPendingForCounter(currentScope, event.item.counterId)
                if (remainingPending.isEmpty()) {
                    val currentItem = _counters.value.firstOrNull { it.counter.id == event.item.counterId }
                    if (currentItem != null &&
                        currentItem.counter.currentCount != event.result.counter.currentCount
                    ) {
                        // Server count diverged from optimistic state (e.g. concurrent fetch overlap
                        // or multi-device edit): reconcile all 4 period totals from server truth.
                        loadCounters(showLoading = false, clearError = false)
                        return@collect
                    }
                    val pendingLogId = pendingLogIdFor(event.item.clientEventId)
                    _counters.value = _counters.value.map { item ->
                        if (item.counter.id == event.item.counterId) {
                            val nextLatestLog = if (
                                item.latestLog == null ||
                                item.latestLog.id == pendingLogId ||
                                event.result.log.timestamp >= item.latestLog.timestamp
                            ) {
                                event.result.log
                            } else {
                                item.latestLog
                            }
                            item.copy(
                                counter = item.counter.copy(
                                    currentCount = event.result.counter.currentCount,
                                    lastIncrementAmount = event.result.counter.lastIncrementAmount
                                ),
                                latestLog = nextLatestLog
                            )
                        } else {
                            item
                        }
                    }
                }
            }
        }

        viewModelScope.launch {
            coordinator.permanentErrors.collect { event ->
                val currentScope = activeScopeKeyProvider()
                if (event.item.scopeKey != currentScope) return@collect
                _errorMessage.value = event.message
                loadCounters(showLoading = false, clearError = false)
            }
        }
    }

    fun onScopeChanged(scopeKey: String) {
        _activeScopeKey.value = scopeKey
    }

    fun refresh() {
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        coordinator.flush(scopeKey)
        viewModelScope.launch {
            loadCounters(showLoading = true)
        }
    }

    fun retrySync() {
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        coordinator.flush(scopeKey)
    }

    private suspend fun loadCounters(
        showLoading: Boolean,
        clearError: Boolean = true,
        reconciliationAttempt: Int = 0
    ) {
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        if (showLoading) {
            _isLoading.value = true
        }
        if (clearError) {
            _errorMessage.value = null
        }
        var needsReconciliation = false
        try {
            withTimeoutOrNull(LOAD_DRAIN_WAIT_TIMEOUT_MS) {
                coordinator.awaitCurrentDrain(scopeKey)
            }
            val drainVersionBefore = coordinator.getDrainCompletionVersion(scopeKey)
            val pendingBeforeIds = coordinator
                .getPendingForScope(scopeKey)
                .map { it.clientEventId }
                .toSet()

            val boundaries = periodBoundariesProvider()
            val summaries = repository.fetchCounters(
                dayStartMs = boundaries.dayStartMs,
                weekStartMs = boundaries.weekStartMs,
                monthStartMs = boundaries.monthStartMs,
                yearStartMs = boundaries.yearStartMs
            )
            val drainVersionAfter = coordinator.getDrainCompletionVersion(scopeKey)
            val pendingAfter = coordinator.getPendingForScope(scopeKey)
            val pendingByCounter = pendingAfter.groupBy { it.counterId }

            lastServerLatestLogs.clear()
            _counters.value = summaries.map { summary ->
                lastServerLatestLogs[summary.counter.id] = summary.latestLog
                val baseModel = CounterUiModel(
                    counter = summary.counter,
                    addedToday = summary.addedToday,
                    addedThisWeek = summary.addedThisWeek,
                    addedThisMonth = summary.addedThisMonth,
                    addedThisYear = summary.addedThisYear,
                    latestLog = summary.latestLog
                )
                val pendingForCounter = pendingByCounter[summary.counter.id].orEmpty()
                pendingForCounter.fold(baseModel) { acc, pending ->
                    applyOptimisticIncrement(acc, pending, boundaries)
                }
            }

            val pendingRemovedMidFetch = pendingBeforeIds.any { id ->
                pendingAfter.none { it.clientEventId == id }
            }
            if ((drainVersionAfter != drainVersionBefore || pendingRemovedMidFetch) &&
                reconciliationAttempt < MAX_RECONCILIATION_ATTEMPTS
            ) {
                needsReconciliation = true
            }
        } catch (e: Exception) {
            _errorMessage.value = formatError(e)
        } finally {
            if (showLoading) {
                _isLoading.value = false
            }
        }

        if (needsReconciliation) {
            loadCounters(
                showLoading = false,
                clearError = false,
                reconciliationAttempt = reconciliationAttempt + 1
            )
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
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        val timestampMs = clock()
        val pending = try {
            coordinator.enqueue(
                scopeKey = scopeKey,
                counterId = counter.id,
                amount = amount,
                timestampMs = timestampMs
            )
        } catch (e: Exception) {
            _errorMessage.value = formatError(e)
            return
        }
        val boundaries = periodBoundariesProvider()
        _counters.value = _counters.value.map { item ->
            if (item.counter.id == counter.id) {
                applyOptimisticIncrement(item, pending, boundaries)
            } else {
                item
            }
        }
    }

    fun updateCounter(counter: CloudCounter, updateGoals: Boolean = false) {
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        val normalized = counter.copy(
            lastIncrementAmount = counter.lastIncrementAmount.coerceAtLeast(1),
            incrementStep = counter.incrementStep.coerceAtLeast(1),
            dailyGoal = counter.dailyGoal?.takeIf { it > 0 },
            weeklyGoal = counter.weeklyGoal?.takeIf { it > 0 },
            monthlyGoal = counter.monthlyGoal?.takeIf { it > 0 },
            yearlyGoal = counter.yearlyGoal?.takeIf { it > 0 }
        )
        val previousCounter = _counters.value.firstOrNull { it.counter.id == normalized.id }?.counter
        val generation = (counterUpdateGeneration[normalized.id] ?: 0L) + 1L
        counterUpdateGeneration[normalized.id] = generation
        if (previousCounter != null && !counterRollbackBase.containsKey(normalized.id)) {
            counterRollbackBase[normalized.id] = previousCounter
        }

        _counters.value = _counters.value.map { item ->
            if (item.counter.id == normalized.id) {
                item.copy(counter = normalized.copy(currentCount = item.counter.currentCount))
            } else {
                item
            }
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
                val lastConfirmed = counterConfirmedGeneration[normalized.id] ?: 0L
                if (generation > lastConfirmed) {
                    counterConfirmedGeneration[normalized.id] = generation
                    if (counterUpdateGeneration[normalized.id] != generation) {
                        counterRollbackBase[normalized.id] = updated
                    }
                }
                if (counterUpdateGeneration[normalized.id] != generation) {
                    return@launch
                }
                counterRollbackBase.remove(normalized.id)
                _counters.value = _counters.value.map { item ->
                    if (item.counter.id == normalized.id) {
                        // PATCH /counters/:id never modifies current_count; always preserve live in-memory count.
                        item.copy(counter = updated.copy(currentCount = item.counter.currentCount))
                    } else {
                        item
                    }
                }
            } catch (e: Exception) {
                if (counterUpdateGeneration[normalized.id] != generation) {
                    return@launch
                }
                val rollbackTarget = counterRollbackBase.remove(normalized.id) ?: previousCounter
                if (rollbackTarget != null) {
                    _counters.value = _counters.value.map { item ->
                        if (item.counter.id == normalized.id) {
                            item.copy(
                                counter = rollbackTarget.copy(currentCount = item.counter.currentCount)
                            )
                        } else {
                            item
                        }
                    }
                }
                _errorMessage.value = formatError(e)
            }
        }
    }

    fun undoLastIncrement(counter: CloudCounter) {
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        viewModelScope.launch {
            _errorMessage.value = null
            var shouldUndoOnServer = false
            var attempts = 0
            while (attempts < MAX_UNDO_LOCAL_ATTEMPTS) {
                attempts += 1
                when (val outcome = coordinator.cancelLatestPendingForCounter(scopeKey, counter.id)) {
                    is CancelPendingOutcome.CancelledLocally -> {
                        reverseOptimisticIncrement(counter.id, outcome.cancelled, scopeKey)
                        return@launch
                    }

                    is CancelPendingOutcome.InFlight -> {
                        coordinator.awaitCurrentDrain(scopeKey)
                        if (coordinator.cancelSpecificUnsent(scopeKey, outcome.item.clientEventId)) {
                            reverseOptimisticIncrement(counter.id, outcome.item, scopeKey)
                            return@launch
                        }
                        when (coordinator.getItemResolution(scopeKey, outcome.item.clientEventId)) {
                            ItemResolution.EVICTED_PERMANENT_ERROR -> {
                                return@launch
                            }

                            ItemResolution.STILL_PENDING_UNSENT -> {
                                // Item transiently re-entered flight before cancellation; loop to re-await.
                                continue
                            }

                            ItemResolution.SYNCED -> {
                                if (coordinator.getPendingForCounter(scopeKey, counter.id).isEmpty()) {
                                    shouldUndoOnServer = true
                                    break
                                } else {
                                    // Newer pending increment arrived while awaiting; cancel that instead of server /undo.
                                    continue
                                }
                            }

                            ItemResolution.UNKNOWN -> {
                                if (coordinator.getPendingForCounter(scopeKey, counter.id).isNotEmpty()) {
                                    continue
                                }
                                return@launch
                            }
                        }
                    }

                    CancelPendingOutcome.NonePending -> {
                        shouldUndoOnServer = true
                        break
                    }
                }
            }

            if (!shouldUndoOnServer) {
                return@launch
            }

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
        val scopeKey = activeScopeKeyProvider()
        _activeScopeKey.value = scopeKey
        val previous = _counters.value
        val removedIndex = previous.indexOfFirst { it.counter.id == counter.id }
        val removedItem = if (removedIndex >= 0) previous[removedIndex] else null
        _counters.value = previous.filterNot { it.counter.id == counter.id }
        viewModelScope.launch {
            _errorMessage.value = null
            try {
                repository.deleteCounter(counter.id)
                coordinator.dropPendingForCounter(scopeKey, counter.id)
            } catch (e: Exception) {
                if (removedItem != null && _counters.value.none { it.counter.id == counter.id }) {
                    val restored = _counters.value.toMutableList()
                    restored.add(removedIndex.coerceIn(0, restored.size), removedItem)
                    _counters.value = restored
                }
                _errorMessage.value = formatError(e)
            }
        }
    }

    private fun applyOptimisticIncrement(
        item: CounterUiModel,
        pending: PendingIncrement,
        boundaries: PeriodBoundaries
    ): CounterUiModel {
        val newCount = item.counter.currentCount + pending.amount
        val updatedCounter = item.counter.copy(
            currentCount = newCount,
            lastIncrementAmount = if (pending.amount > 0) pending.amount else item.counter.lastIncrementAmount
        )
        val ts = pending.timestampMs
        val delta = pending.amount
        val pendingLog = CloudEventLog(
            id = pendingLogIdFor(pending.clientEventId),
            counterId = item.counter.id,
            seq = Long.MAX_VALUE,
            timestamp = ts,
            amountChanged = delta,
            resultingCount = newCount
        )
        val nextLatestLog = if (item.latestLog == null || ts >= item.latestLog.timestamp) {
            pendingLog
        } else {
            item.latestLog
        }
        return item.copy(
            counter = updatedCounter,
            addedToday = item.addedToday + if (ts >= boundaries.dayStartMs) delta else 0,
            addedThisWeek = item.addedThisWeek + if (ts >= boundaries.weekStartMs) delta else 0,
            addedThisMonth = item.addedThisMonth + if (ts >= boundaries.monthStartMs) delta else 0,
            addedThisYear = item.addedThisYear + if (ts >= boundaries.yearStartMs) delta else 0,
            latestLog = nextLatestLog
        )
    }

    private fun reverseOptimisticIncrement(
        counterId: String,
        cancelled: PendingIncrement,
        scopeKey: String
    ) {
        val boundaries = periodBoundariesProvider()
        val remainingPending = coordinator.getPendingForCounter(scopeKey, counterId)
        val cancelledLogId = pendingLogIdFor(cancelled.clientEventId)
        _counters.value = _counters.value.map { item ->
            if (item.counter.id == counterId) {
                val newCount = item.counter.currentCount - cancelled.amount
                val ts = cancelled.timestampMs
                val delta = cancelled.amount
                val replacementLatestLog = when {
                    item.latestLog?.id != cancelledLogId -> item.latestLog
                    remainingPending.isNotEmpty() -> {
                        val prev = remainingPending.last()
                        CloudEventLog(
                            id = pendingLogIdFor(prev.clientEventId),
                            counterId = counterId,
                            seq = Long.MAX_VALUE,
                            timestamp = prev.timestampMs,
                            amountChanged = prev.amount,
                            resultingCount = newCount
                        )
                    }
                    else -> lastServerLatestLogs[counterId]
                }
                item.copy(
                    counter = item.counter.copy(currentCount = newCount),
                    addedToday = item.addedToday - if (ts >= boundaries.dayStartMs) delta else 0,
                    addedThisWeek = item.addedThisWeek - if (ts >= boundaries.weekStartMs) delta else 0,
                    addedThisMonth = item.addedThisMonth - if (ts >= boundaries.monthStartMs) delta else 0,
                    addedThisYear = item.addedThisYear - if (ts >= boundaries.yearStartMs) delta else 0,
                    latestLog = replacementLatestLog
                )
            } else {
                item
            }
        }
    }

    private fun pendingLogIdFor(clientEventId: String): String = "pending:$clientEventId"

    private fun formatError(e: Exception): String = when (e) {
        is ApiClientException -> e.message
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Request failed"
    }

    companion object {
        const val DEFAULT_SYNC_SCOPE = "default"
        private const val LOAD_DRAIN_WAIT_TIMEOUT_MS = 2_000L
        private const val MAX_RECONCILIATION_ATTEMPTS = 2
        private const val MAX_UNDO_LOCAL_ATTEMPTS = 5

        fun defaultPeriodBoundaries(
            zoneId: ZoneId = ZoneId.systemDefault(),
            today: LocalDate = LocalDate.now(zoneId)
        ): PeriodBoundaries = computePeriodBoundaries(zoneId = zoneId, today = today)
    }
}
