package com.example.counterapp.data

data class CloudCounter(
    val id: String,
    val name: String,
    val currentCount: Int = 0,
    val lastIncrementAmount: Int = 10,
    val incrementStep: Int = 1,
    val dailyGoal: Int? = null,
    val weeklyGoal: Int? = null,
    val monthlyGoal: Int? = null,
    val yearlyGoal: Int? = null,
    val isExpanded: Boolean = true,
    val sortOrder: Int = 0
)

data class CloudEventLog(
    val id: String,
    val counterId: String,
    val seq: Long = 0L,
    val timestamp: Long,
    val amountChanged: Int,
    val resultingCount: Int
)

data class CloudCounterSummary(
    val counter: CloudCounter,
    val addedToday: Int = 0,
    val addedThisWeek: Int = 0,
    val addedThisMonth: Int = 0,
    val addedThisYear: Int = 0,
    val latestLog: CloudEventLog? = null
)

data class CloudIncrementResult(
    val counter: CloudCounter,
    val log: CloudEventLog,
    val idempotentReplay: Boolean = false
)

data class CloudUndoResult(
    val counter: CloudCounter,
    val undoneLog: CloudEventLog? = null
)

fun CounterDto.toCloudCounter(): CloudCounter = CloudCounter(
    id = id,
    name = name,
    currentCount = currentCount,
    lastIncrementAmount = lastIncrementAmount,
    incrementStep = incrementStep,
    dailyGoal = dailyGoal,
    weeklyGoal = weeklyGoal,
    monthlyGoal = monthlyGoal,
    yearlyGoal = yearlyGoal,
    isExpanded = isExpanded,
    sortOrder = sortOrder
)

fun EventLogDto.toCloudEventLog(): CloudEventLog = CloudEventLog(
    id = id,
    counterId = counterId,
    seq = seq,
    timestamp = timestampMs,
    amountChanged = amountChanged,
    resultingCount = resultingCount
)

fun CounterSummaryDto.toCloudSummary(): CloudCounterSummary = CloudCounterSummary(
    counter = CloudCounter(
        id = id,
        name = name,
        currentCount = currentCount,
        lastIncrementAmount = lastIncrementAmount,
        incrementStep = incrementStep,
        dailyGoal = dailyGoal,
        weeklyGoal = weeklyGoal,
        monthlyGoal = monthlyGoal,
        yearlyGoal = yearlyGoal,
        isExpanded = isExpanded,
        sortOrder = sortOrder
    ),
    addedToday = addedToday,
    addedThisWeek = addedThisWeek,
    addedThisMonth = addedThisMonth,
    addedThisYear = addedThisYear,
    latestLog = latestLog?.toCloudEventLog()
)
