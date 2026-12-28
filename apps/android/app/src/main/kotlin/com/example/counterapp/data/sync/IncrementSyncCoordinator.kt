package com.example.counterapp.data.sync

import com.example.counterapp.data.ApiClientException
import com.example.counterapp.data.CloudCounterRepository
import com.example.counterapp.data.CloudIncrementResult
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

sealed interface SyncStatus {
    data object Saved : SyncStatus
    data class Syncing(val pendingCount: Int) : SyncStatus
    data class PendingRetry(val pendingCount: Int, val lastError: String?) : SyncStatus
}

data class SyncedIncrementEvent(
    val item: PendingIncrement,
    val result: CloudIncrementResult
)

data class PermanentSyncError(
    val item: PendingIncrement,
    val statusCode: Int,
    val message: String
)

sealed interface CancelPendingOutcome {
    data class CancelledLocally(val cancelled: PendingIncrement) : CancelPendingOutcome
    data class InFlight(val item: PendingIncrement) : CancelPendingOutcome
    data object NonePending : CancelPendingOutcome
}

enum class ItemResolution {
    SYNCED,
    STILL_PENDING_UNSENT,
    EVICTED_PERMANENT_ERROR,
    UNKNOWN
}

fun defaultRetryBackoffMs(retryCount: Int): Long {
    val shift = (retryCount - 1).coerceIn(0, 4)
    val delayMs = 2_000L shl shift
    return delayMs.coerceAtMost(30_000L)
}

class IncrementSyncCoordinator(
    private val repository: CloudCounterRepository,
    private val store: PendingIncrementStore,
    private val scope: CoroutineScope,
    private val activeScopeProvider: (() -> String?)? = null,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val retryDelayMsProvider: (retryCount: Int) -> Long = ::defaultRetryBackoffMs,
    private val delayFn: suspend (Long) -> Unit = { delay(it) }
) {
    private data class ScopeRuntimeState(
        var isDraining: Boolean = false,
        var waitingRetry: Boolean = false,
        var lastError: String? = null
    )

    private val stateLock = Any()
    private val queue: MutableList<PendingIncrement> = store.loadAll().toMutableList()
    private val inFlightIds: MutableSet<String> = mutableSetOf()
    private val runtimeByScope: MutableMap<String, ScopeRuntimeState> = mutableMapOf()
    private val mutexByScope: MutableMap<String, Mutex> = mutableMapOf()
    private val activeDrainJobs: MutableMap<String, Job> = mutableMapOf()
    private val retryJobs: MutableMap<String, Job> = mutableMapOf()
    private val recentResolutions: LinkedHashMap<String, ItemResolution> = linkedMapOf()
    private val drainCompletionVersionByScope: MutableMap<String, Long> = mutableMapOf()

    private val _statusByScope = MutableStateFlow<Map<String, SyncStatus>>(emptyMap())

    private val _syncedEvents = MutableSharedFlow<SyncedIncrementEvent>(extraBufferCapacity = 64)
    val syncedEvents: SharedFlow<SyncedIncrementEvent> = _syncedEvents.asSharedFlow()

    private val _permanentErrors = MutableSharedFlow<PermanentSyncError>(extraBufferCapacity = 64)
    val permanentErrors: SharedFlow<PermanentSyncError> = _permanentErrors.asSharedFlow()

    init {
        synchronized(stateLock) {
            updateStatusesLocked()
        }
    }

    fun observeSyncStatus(scopeKey: String): Flow<SyncStatus> =
        _statusByScope.map { it[scopeKey] ?: SyncStatus.Saved }.distinctUntilChanged()

    fun getSyncStatus(scopeKey: String): SyncStatus =
        _statusByScope.value[scopeKey] ?: SyncStatus.Saved

    fun getPendingForScope(scopeKey: String): List<PendingIncrement> =
        synchronized(stateLock) {
            queue.filter { it.scopeKey == scopeKey }
        }

    fun getPendingForCounter(scopeKey: String, counterId: String): List<PendingIncrement> =
        synchronized(stateLock) {
            queue.filter { it.scopeKey == scopeKey && it.counterId == counterId }
        }

    fun getDrainCompletionVersion(scopeKey: String): Long =
        synchronized(stateLock) {
            drainCompletionVersionByScope[scopeKey] ?: 0L
        }

    /**
     * Persists a new increment durably BEFORE returning or dispatching HTTP,
     * then immediately triggers async drain for [scopeKey].
     */
    fun enqueue(
        scopeKey: String,
        counterId: String,
        amount: Int,
        timestampMs: Long = clock()
    ): PendingIncrement {
        val now = clock()
        val item = PendingIncrement(
            clientEventId = idGenerator(),
            scopeKey = scopeKey,
            counterId = counterId,
            amount = amount,
            timestampMs = timestampMs,
            createdAtMs = now
        )
        synchronized(stateLock) {
            queue.add(item)
            try {
                persistLocked()
            } catch (t: Throwable) {
                queue.removeAt(queue.lastIndex)
                updateStatusesLocked()
                throw t
            }
            val rt = runtimeStateLocked(scopeKey)
            rt.waitingRetry = false
            updateStatusesLocked()
        }
        flush(scopeKey)
        return item
    }

    /**
     * Cancels scheduled backoff retries for any scope other than [activeScopeKey].
     */
    fun cancelRetriesExcept(activeScopeKey: String?) {
        val jobsToCancel = synchronized(stateLock) {
            val iterator = retryJobs.entries.iterator()
            val list = mutableListOf<Job>()
            while (iterator.hasNext()) {
                val (key, job) = iterator.next()
                if (key != activeScopeKey) {
                    list.add(job)
                    iterator.remove()
                }
            }
            list
        }
        jobsToCancel.forEach { it.cancel() }
    }

    /**
     * Triggers an asynchronous single-flight FIFO drain for [scopeKey].
     * Returns the drain [Job] if a drain is active/started, or `null` if nothing to drain or scope is inactive.
     */
    fun flush(scopeKey: String): Job? {
        if (!isScopeAllowedToDrain(scopeKey)) {
            return null
        }

        val retryToCancel: Job?
        val existingOrNewJob: Job?
        synchronized(stateLock) {
            retryToCancel = retryJobs.remove(scopeKey)
            val hasPending = queue.any { it.scopeKey == scopeKey }
            val existing = activeDrainJobs[scopeKey]
            if (existing != null && existing.isActive) {
                existingOrNewJob = existing
            } else if (!hasPending) {
                val rt = runtimeStateLocked(scopeKey)
                rt.isDraining = false
                rt.waitingRetry = false
                rt.lastError = null
                updateStatusesLocked()
                existingOrNewJob = null
            } else {
                val rt = runtimeStateLocked(scopeKey)
                rt.waitingRetry = false
                rt.isDraining = true
                updateStatusesLocked()
                val job = scope.launch {
                    drainScope(scopeKey)
                }
                activeDrainJobs[scopeKey] = job
                existingOrNewJob = job
            }
        }
        retryToCancel?.cancel()
        return existingOrNewJob
    }

    /**
     * Triggers a flush for [scopeKey] and suspends until the current drain pass completes
     * (either draining the queue or stopping on a transient failure).
     */
    suspend fun flushAndAwait(scopeKey: String) {
        val job = flush(scopeKey)
        job?.join()
    }

    /**
     * Waits for an already-running drain pass on [scopeKey] without forcing a new retry.
     */
    suspend fun awaitCurrentDrain(scopeKey: String) {
        val job = synchronized(stateLock) { activeDrainJobs[scopeKey] }
        job?.join()
    }

    /**
     * Attempts to cancel the latest queued increment for ([scopeKey], [counterId]).
     * - If the latest queued item is not yet in-flight, removes it durably and returns [CancelPendingOutcome.CancelledLocally].
     * - If it is currently in-flight, returns [CancelPendingOutcome.InFlight] so the caller can await it.
     * - If none are queued for that counter, returns [CancelPendingOutcome.NonePending].
     */
    fun cancelLatestPendingForCounter(
        scopeKey: String,
        counterId: String
    ): CancelPendingOutcome = synchronized(stateLock) {
        val idx = queue.indexOfLast { it.scopeKey == scopeKey && it.counterId == counterId }
        if (idx < 0) {
            return@synchronized CancelPendingOutcome.NonePending
        }
        val latest = queue[idx]
        if (latest.clientEventId in inFlightIds) {
            return@synchronized CancelPendingOutcome.InFlight(latest)
        }
        queue.removeAt(idx)
        persistLocked()
        if (queue.none { it.scopeKey == scopeKey }) {
            retryJobs.remove(scopeKey)?.cancel()
            val rt = runtimeStateLocked(scopeKey)
            rt.waitingRetry = false
            rt.lastError = null
        }
        updateStatusesLocked()
        CancelPendingOutcome.CancelledLocally(latest)
    }

    /**
     * Cancels a specific pending increment if it is currently queued and not in-flight.
     */
    fun cancelSpecificUnsent(scopeKey: String, clientEventId: String): Boolean = synchronized(stateLock) {
        if (clientEventId in inFlightIds) return@synchronized false
        val idx = queue.indexOfFirst { it.scopeKey == scopeKey && it.clientEventId == clientEventId }
        if (idx < 0) return@synchronized false
        queue.removeAt(idx)
        persistLocked()
        if (queue.none { it.scopeKey == scopeKey }) {
            retryJobs.remove(scopeKey)?.cancel()
            val rt = runtimeStateLocked(scopeKey)
            rt.waitingRetry = false
            rt.lastError = null
        }
        updateStatusesLocked()
        true
    }

    fun getItemResolution(scopeKey: String, clientEventId: String): ItemResolution = synchronized(stateLock) {
        if (queue.any { it.scopeKey == scopeKey && it.clientEventId == clientEventId }) {
            return@synchronized ItemResolution.STILL_PENDING_UNSENT
        }
        recentResolutions[clientEventId] ?: ItemResolution.UNKNOWN
    }

    /**
     * Removes all pending increments for ([scopeKey], [counterId]) (e.g. when the counter is deleted).
     */
    fun dropPendingForCounter(scopeKey: String, counterId: String) {
        var retryToCancel: Job? = null
        synchronized(stateLock) {
            val removed = queue.removeAll { it.scopeKey == scopeKey && it.counterId == counterId }
            if (removed) {
                persistLocked()
            }
            if (queue.none { it.scopeKey == scopeKey }) {
                retryToCancel = retryJobs.remove(scopeKey)
                val rt = runtimeStateLocked(scopeKey)
                rt.waitingRetry = false
                rt.lastError = null
            }
            updateStatusesLocked()
        }
        retryToCancel?.cancel()
    }

    private fun isScopeAllowedToDrain(scopeKey: String): Boolean {
        val provider = activeScopeProvider ?: return true
        return provider() == scopeKey
    }

    private suspend fun drainScope(scopeKey: String) {
        val mutex = synchronized(stateLock) {
            mutexByScope.getOrPut(scopeKey) { Mutex() }
        }
        val currentJob = kotlin.coroutines.coroutineContext[Job]
        var activeInFlightId: String? = null
        var abnormalErrorMsg: String? = null
        try {
            mutex.withLock {
                while (true) {
                    if (!isScopeAllowedToDrain(scopeKey)) {
                        synchronized(stateLock) {
                            val rt = runtimeStateLocked(scopeKey)
                            rt.isDraining = false
                            if (activeDrainJobs[scopeKey] === currentJob) {
                                activeDrainJobs.remove(scopeKey)
                            }
                            updateStatusesLocked()
                        }
                        return
                    }

                    val nextItem = synchronized(stateLock) {
                        val item = queue.firstOrNull { it.scopeKey == scopeKey }
                        if (item == null) {
                            val rt = runtimeStateLocked(scopeKey)
                            rt.isDraining = false
                            rt.waitingRetry = false
                            rt.lastError = null
                            if (activeDrainJobs[scopeKey] === currentJob) {
                                activeDrainJobs.remove(scopeKey)
                            }
                            updateStatusesLocked()
                            null
                        } else {
                            val rt = runtimeStateLocked(scopeKey)
                            rt.isDraining = true
                            rt.waitingRetry = false
                            inFlightIds.add(item.clientEventId)
                            activeInFlightId = item.clientEventId
                            updateStatusesLocked()
                            item
                        }
                    } ?: return

                    val result = try {
                        store.awaitPendingWrites()
                        Result.success(
                            repository.incrementCounter(
                                counterId = nextItem.counterId,
                                amount = nextItem.amount,
                                timestampMs = nextItem.timestampMs,
                                idempotencyKey = nextItem.clientEventId
                            )
                        )
                    } catch (c: CancellationException) {
                        synchronized(stateLock) {
                            inFlightIds.remove(nextItem.clientEventId)
                            activeInFlightId = null
                            val rt = runtimeStateLocked(scopeKey)
                            rt.isDraining = false
                            if (activeDrainJobs[scopeKey] === currentJob) {
                                activeDrainJobs.remove(scopeKey)
                            }
                            updateStatusesLocked()
                        }
                        throw c
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }

                    if (result.isSuccess) {
                        val incrementResult = result.getOrThrow()
                        synchronized(stateLock) {
                            inFlightIds.remove(nextItem.clientEventId)
                            activeInFlightId = null
                            val removed = queue.removeAll { it.clientEventId == nextItem.clientEventId }
                            recordResolutionLocked(nextItem.clientEventId, ItemResolution.SYNCED)
                            bumpDrainCompletionVersionLocked(scopeKey)
                            if (removed) {
                                persistLocked()
                            }
                            val rt = runtimeStateLocked(scopeKey)
                            rt.lastError = null
                            if (queue.none { it.scopeKey == scopeKey }) {
                                rt.isDraining = false
                                rt.waitingRetry = false
                            }
                            updateStatusesLocked()
                        }
                        _syncedEvents.tryEmit(SyncedIncrementEvent(nextItem, incrementResult))
                    } else {
                        val error = result.exceptionOrNull()!!
                        if (isPermanentClientError(error)) {
                            val apiErr = error as ApiClientException
                            synchronized(stateLock) {
                                inFlightIds.remove(nextItem.clientEventId)
                                activeInFlightId = null
                                val removed = queue.removeAll { it.clientEventId == nextItem.clientEventId }
                                recordResolutionLocked(
                                    nextItem.clientEventId,
                                    ItemResolution.EVICTED_PERMANENT_ERROR
                                )
                                bumpDrainCompletionVersionLocked(scopeKey)
                                if (removed) {
                                    persistLocked()
                                }
                                val rt = runtimeStateLocked(scopeKey)
                                if (queue.none { it.scopeKey == scopeKey }) {
                                    rt.isDraining = false
                                    rt.waitingRetry = false
                                    rt.lastError = null
                                }
                                updateStatusesLocked()
                            }
                            _permanentErrors.tryEmit(
                                PermanentSyncError(
                                    item = nextItem,
                                    statusCode = apiErr.statusCode,
                                    message = apiErr.message
                                )
                            )
                            // Continue draining remaining queued items in FIFO order.
                        } else {
                            val errorMsg = formatError(error)
                            var retryCountForBackoff = 1
                            var shouldScheduleRetry = false
                            var shouldContinueDraining = false
                            synchronized(stateLock) {
                                inFlightIds.remove(nextItem.clientEventId)
                                activeInFlightId = null
                                val idx = queue.indexOfFirst { it.clientEventId == nextItem.clientEventId }
                                if (idx >= 0) {
                                    val updated = queue[idx].copy(
                                        retryCount = queue[idx].retryCount + 1,
                                        lastError = errorMsg
                                    )
                                    queue[idx] = updated
                                    retryCountForBackoff = updated.retryCount
                                    persistLocked()
                                    shouldScheduleRetry = true
                                    val rt = runtimeStateLocked(scopeKey)
                                    rt.isDraining = false
                                    rt.waitingRetry = true
                                    rt.lastError = errorMsg
                                    if (activeDrainJobs[scopeKey] === currentJob) {
                                        activeDrainJobs.remove(scopeKey)
                                    }
                                    updateStatusesLocked()
                                } else {
                                    val hasRemaining = queue.any { it.scopeKey == scopeKey }
                                    val rt = runtimeStateLocked(scopeKey)
                                    if (hasRemaining) {
                                        shouldContinueDraining = true
                                        updateStatusesLocked()
                                    } else {
                                        rt.isDraining = false
                                        rt.waitingRetry = false
                                        rt.lastError = null
                                        if (activeDrainJobs[scopeKey] === currentJob) {
                                            activeDrainJobs.remove(scopeKey)
                                        }
                                        updateStatusesLocked()
                                    }
                                }
                            }
                            if (shouldContinueDraining) {
                                continue
                            }
                            if (shouldScheduleRetry && isScopeAllowedToDrain(scopeKey)) {
                                scheduleRetry(scopeKey, retryCountForBackoff)
                            }
                            return
                        }
                    }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            abnormalErrorMsg = formatError(t)
        } finally {
            synchronized(stateLock) {
                activeInFlightId?.let { inFlightIds.remove(it) }
                val rt = runtimeStateLocked(scopeKey)
                rt.isDraining = false
                if (activeDrainJobs[scopeKey] === currentJob) {
                    activeDrainJobs.remove(scopeKey)
                }
                if (abnormalErrorMsg != null && queue.any { it.scopeKey == scopeKey }) {
                    rt.waitingRetry = true
                    rt.lastError = abnormalErrorMsg
                }
                updateStatusesLocked()
            }
        }
    }

    private fun scheduleRetry(scopeKey: String, retryCount: Int) {
        val backoffMs = retryDelayMsProvider(retryCount).coerceAtLeast(0L)
        val previous = synchronized(stateLock) {
            val prev = retryJobs.remove(scopeKey)
            val job = scope.launch {
                delayFn(backoffMs)
                if (isScopeAllowedToDrain(scopeKey)) {
                    flush(scopeKey)
                }
            }
            retryJobs[scopeKey] = job
            prev
        }
        previous?.cancel()
    }

    private fun isPermanentClientError(error: Throwable): Boolean {
        return error is ApiClientException && error.statusCode in PERMANENT_CLIENT_ERROR_CODES
    }

    private fun formatError(error: Throwable): String = when (error) {
        is ApiClientException -> error.message
        else -> error.message?.takeIf { it.isNotBlank() } ?: "Network error"
    }

    private fun runtimeStateLocked(scopeKey: String): ScopeRuntimeState =
        runtimeByScope.getOrPut(scopeKey) { ScopeRuntimeState() }

    private fun persistLocked() {
        store.saveAll(queue.toList())
    }

    private fun bumpDrainCompletionVersionLocked(scopeKey: String) {
        drainCompletionVersionByScope[scopeKey] =
            (drainCompletionVersionByScope[scopeKey] ?: 0L) + 1L
    }

    private fun recordResolutionLocked(clientEventId: String, resolution: ItemResolution) {
        recentResolutions[clientEventId] = resolution
        if (recentResolutions.size > MAX_RESOLUTION_HISTORY) {
            val oldest = recentResolutions.keys.firstOrNull()
            if (oldest != null) {
                recentResolutions.remove(oldest)
            }
        }
    }

    private fun updateStatusesLocked() {
        val allScopes = buildSet {
            addAll(runtimeByScope.keys)
            queue.forEach { add(it.scopeKey) }
        }
        val next = HashMap<String, SyncStatus>(allScopes.size)
        for (scopeKey in allScopes) {
            val items = queue.filter { it.scopeKey == scopeKey }
            val rt = runtimeByScope[scopeKey]
            next[scopeKey] = when {
                items.isEmpty() -> SyncStatus.Saved
                rt?.isDraining == true -> SyncStatus.Syncing(items.size)
                rt?.waitingRetry == true || items.any { it.retryCount > 0 || it.lastError != null } -> {
                    SyncStatus.PendingRetry(
                        pendingCount = items.size,
                        lastError = rt?.lastError ?: items.firstNotNullOfOrNull { it.lastError }
                    )
                }
                else -> SyncStatus.Syncing(items.size)
            }
        }
        _statusByScope.value = next
    }

    companion object {
        private val PERMANENT_CLIENT_ERROR_CODES = setOf(400, 403, 404, 409, 422)
        private const val MAX_RESOLUTION_HISTORY = 128
    }
}
