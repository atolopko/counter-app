package com.example.counterapp.ui

import com.example.counterapp.data.CloudEventLog
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class HistoryRange(val label: String) {
    DAY("Day"),
    WEEK("Week"),
    FOUR_WEEKS("4W"),
    QUARTER("Qtr"),
    YEAR("Year")
}

data class HistoryWindow(
    val range: HistoryRange,
    val startDate: LocalDate,
    val endDate: LocalDate,
    val startMs: Long,
    val endExclusiveMs: Long,
    val label: String
)

data class HistoryBucket(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val axisLabel: String,
    val periodLabel: String,
    val delta: Int,
    val openingCount: Int,
    val closingCount: Int,
    val entryCount: Int,
    /** Chronologically ordered (oldest-to-newest) logs falling within this bucket. */
    val logs: List<CloudEventLog>
)

data class HistoryWindowAggregation(
    val window: HistoryWindow,
    val openingCount: Int,
    /** Individual logs inside `[window.startMs, window.endExclusiveMs)`, sorted newest-first. */
    val windowLogs: List<CloudEventLog>,
    /** Chronological (oldest-to-newest) buckets covering the window, including 0-delta buckets. */
    val buckets: List<HistoryBucket>,
    /** Newest-first non-empty buckets for the grouped bottom event log list. */
    val groupedLogRows: List<HistoryBucket>
)

fun computeHistoryWindow(
    range: HistoryRange,
    today: LocalDate,
    windowOffset: Int = 0,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault()
): HistoryWindow {
    val stepsBack = (-windowOffset.coerceAtMost(0)).toLong()
    val (startDate, endDate) = when (range) {
        HistoryRange.DAY -> {
            val day = today.minusDays(stepsBack)
            day to day
        }

        HistoryRange.WEEK -> {
            val end = today.minusDays(stepsBack * 7L)
            val start = end.minusDays(6L)
            start to end
        }

        HistoryRange.FOUR_WEEKS -> {
            val end = today.minusDays(stepsBack * 28L)
            val start = end.minusDays(27L)
            start to end
        }

        HistoryRange.QUARTER -> {
            val end = today.minusMonths(stepsBack * 3L)
            val start = today.minusMonths((stepsBack + 1L) * 3L).plusDays(1L)
            start to end
        }

        HistoryRange.YEAR -> {
            val endMonth = YearMonth.from(today).minusMonths(stepsBack * 12L)
            val start = endMonth.minusMonths(11L).atDay(1)
            val end = if (stepsBack == 0L) today else endMonth.atEndOfMonth()
            start to end
        }
    }

    val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    val endExclusiveMs = endDate.plusDays(1L).atStartOfDay(zoneId).toInstant().toEpochMilli()
    val label = formatWindowLabel(range, startDate, endDate, today, locale)

    return HistoryWindow(
        range = range,
        startDate = startDate,
        endDate = endDate,
        startMs = startMs,
        endExclusiveMs = endExclusiveMs,
        label = label
    )
}

/**
 * Returns the cumulative count from the last log strictly before [date]'s local midnight
 * when ordered by `(timestamp, seq, id)`, or `0` if no such log exists.
 */
fun closingCountBefore(
    date: LocalDate,
    allLogs: List<CloudEventLog>,
    zoneId: ZoneId = ZoneId.systemDefault()
): Int {
    if (allLogs.isEmpty()) return 0
    val cutoffMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
    return allLogs
        .asSequence()
        .filter { it.timestamp < cutoffMs }
        .maxWithOrNull(compareBy<CloudEventLog>({ it.timestamp }, { it.seq }, { it.id }))
        ?.resultingCount ?: 0
}

fun aggregateHistoryWindow(
    allLogs: List<CloudEventLog>,
    window: HistoryWindow,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault()
): HistoryWindowAggregation {
    val sortedAsc = allLogs.sortedWith(
        compareBy<CloudEventLog>({ it.timestamp }, { it.seq }, { it.id })
    )
    val openingCount = sortedAsc.lastOrNull { it.timestamp < window.startMs }?.resultingCount ?: 0
    val windowLogsAsc = sortedAsc.filter {
        it.timestamp >= window.startMs && it.timestamp < window.endExclusiveMs
    }
    val windowLogs = windowLogsAsc.asReversed()

    val bucketSpecs = buildBucketSpecs(window, zoneId, locale)
    var logIndex = 0
    var runningCount = openingCount

    val buckets = bucketSpecs.map { spec ->
        val bucketLogs = mutableListOf<CloudEventLog>()
        while (logIndex < windowLogsAsc.size && windowLogsAsc[logIndex].timestamp < spec.endExclusiveMs) {
            bucketLogs.add(windowLogsAsc[logIndex])
            logIndex++
        }
        val delta = bucketLogs.sumOf { it.amountChanged }
        val bucketOpening = runningCount
        val bucketClosing = bucketLogs.lastOrNull()?.resultingCount ?: runningCount
        runningCount = bucketClosing

        HistoryBucket(
            startDate = spec.startDate,
            endDate = spec.endDate,
            axisLabel = spec.axisLabel,
            periodLabel = spec.periodLabel,
            delta = delta,
            openingCount = bucketOpening,
            closingCount = bucketClosing,
            entryCount = bucketLogs.size,
            logs = bucketLogs
        )
    }

    val groupedLogRows = buckets.filter { it.entryCount > 0 }.asReversed()

    return HistoryWindowAggregation(
        window = window,
        openingCount = openingCount,
        windowLogs = windowLogs,
        buckets = buckets,
        groupedLogRows = groupedLogRows
    )
}

private data class BucketSpec(
    val startDate: LocalDate,
    val endDate: LocalDate,
    val startMs: Long,
    val endExclusiveMs: Long,
    val axisLabel: String,
    val periodLabel: String
)

private fun buildBucketSpecs(
    window: HistoryWindow,
    zoneId: ZoneId,
    locale: Locale
): List<BucketSpec> = when (window.range) {
    HistoryRange.DAY -> buildHourlyBucketSpecs(window, zoneId, locale)
    HistoryRange.WEEK -> buildDailyBucketSpecs(window, zoneId, locale)
    HistoryRange.FOUR_WEEKS, HistoryRange.QUARTER -> buildSevenDayBucketSpecs(window, zoneId, locale)
    HistoryRange.YEAR -> buildMonthlyBucketSpecs(window, zoneId, locale)
}

private fun buildHourlyBucketSpecs(
    window: HistoryWindow,
    zoneId: ZoneId,
    locale: Locale
): List<BucketSpec> {
    val hourFormatter = DateTimeFormatter.ofPattern("HH:mm", locale)
    val specs = mutableListOf<BucketSpec>()
    var current = window.startDate.atStartOfDay(zoneId)
    val endExclusiveMs = window.endExclusiveMs

    while (current.toInstant().toEpochMilli() < endExclusiveMs) {
        val next = current.plusHours(1L)
        val startMs = current.toInstant().toEpochMilli()
        val nextMs = minOf(next.toInstant().toEpochMilli(), endExclusiveMs)
        val axisLabel = current.format(hourFormatter)
        val periodLabel = "$axisLabel – ${next.format(hourFormatter)}"
        specs.add(
            BucketSpec(
                startDate = window.startDate,
                endDate = window.endDate,
                startMs = startMs,
                endExclusiveMs = nextMs,
                axisLabel = axisLabel,
                periodLabel = periodLabel
            )
        )
        current = next
    }
    return specs
}

private fun buildDailyBucketSpecs(
    window: HistoryWindow,
    zoneId: ZoneId,
    locale: Locale
): List<BucketSpec> {
    val axisFormatter = DateTimeFormatter.ofPattern("MM/dd", locale)
    val periodFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", locale)
    val specs = mutableListOf<BucketSpec>()
    var day = window.startDate
    while (!day.isAfter(window.endDate)) {
        val startMs = day.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusiveMs = day.plusDays(1L).atStartOfDay(zoneId).toInstant().toEpochMilli()
        specs.add(
            BucketSpec(
                startDate = day,
                endDate = day,
                startMs = startMs,
                endExclusiveMs = endExclusiveMs,
                axisLabel = day.format(axisFormatter),
                periodLabel = day.format(periodFormatter)
            )
        )
        day = day.plusDays(1L)
    }
    return specs
}

private fun buildSevenDayBucketSpecs(
    window: HistoryWindow,
    zoneId: ZoneId,
    locale: Locale
): List<BucketSpec> {
    val axisFormatter = DateTimeFormatter.ofPattern("MM/dd", locale)
    val dateFormatter = DateTimeFormatter.ofPattern("MMM d", locale)
    val spans = mutableListOf<Pair<LocalDate, LocalDate>>()
    var bucketEnd = window.endDate

    while (!bucketEnd.isBefore(window.startDate)) {
        val candidateStart = bucketEnd.minusDays(6L)
        val bucketStart = if (candidateStart.isBefore(window.startDate)) {
            window.startDate
        } else {
            candidateStart
        }
        spans.add(bucketStart to bucketEnd)
        bucketEnd = bucketStart.minusDays(1L)
    }
    spans.reverse()

    return spans.map { (bucketStart, bucketEndDate) ->
        val startMs = bucketStart.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusiveMs = bucketEndDate.plusDays(1L).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val periodLabel = if (bucketStart == bucketEndDate) {
            bucketStart.format(dateFormatter)
        } else {
            "${bucketStart.format(dateFormatter)} – ${bucketEndDate.format(dateFormatter)}"
        }
        BucketSpec(
            startDate = bucketStart,
            endDate = bucketEndDate,
            startMs = startMs,
            endExclusiveMs = endExclusiveMs,
            axisLabel = bucketStart.format(axisFormatter),
            periodLabel = periodLabel
        )
    }
}

private fun buildMonthlyBucketSpecs(
    window: HistoryWindow,
    zoneId: ZoneId,
    locale: Locale
): List<BucketSpec> {
    val axisFormatter = DateTimeFormatter.ofPattern("MMM", locale)
    val periodFormatter = DateTimeFormatter.ofPattern("MMM yyyy", locale)
    val startMonth = YearMonth.from(window.startDate)
    val endMonth = YearMonth.from(window.endDate)
    val specs = mutableListOf<BucketSpec>()
    var currentMonth = startMonth

    while (!currentMonth.isAfter(endMonth)) {
        val monthFirst = currentMonth.atDay(1)
        val monthLast = currentMonth.atEndOfMonth()
        val bucketStart = if (monthFirst.isBefore(window.startDate)) window.startDate else monthFirst
        val bucketEnd = if (monthLast.isAfter(window.endDate)) window.endDate else monthLast
        val startMs = bucketStart.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endExclusiveMs = bucketEnd.plusDays(1L).atStartOfDay(zoneId).toInstant().toEpochMilli()
        specs.add(
            BucketSpec(
                startDate = bucketStart,
                endDate = bucketEnd,
                startMs = startMs,
                endExclusiveMs = endExclusiveMs,
                axisLabel = currentMonth.format(axisFormatter),
                periodLabel = currentMonth.format(periodFormatter)
            )
        )
        currentMonth = currentMonth.plusMonths(1L)
    }
    return specs
}

private fun formatWindowLabel(
    range: HistoryRange,
    startDate: LocalDate,
    endDate: LocalDate,
    today: LocalDate,
    locale: Locale
): String = when (range) {
    HistoryRange.DAY -> {
        val monthDayYear = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
        when (endDate) {
            today -> "Today · ${endDate.format(monthDayYear)}"
            today.minusDays(1L) -> "Yesterday · ${endDate.format(monthDayYear)}"
            else -> endDate.format(DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", locale))
        }
    }
    HistoryRange.WEEK, HistoryRange.FOUR_WEEKS, HistoryRange.QUARTER -> {
        val monthDay = DateTimeFormatter.ofPattern("MMM d", locale)
        val monthDayYear = DateTimeFormatter.ofPattern("MMM d, yyyy", locale)
        if (startDate.year == endDate.year) {
            "${startDate.format(monthDay)} – ${endDate.format(monthDayYear)}"
        } else {
            "${startDate.format(monthDayYear)} – ${endDate.format(monthDayYear)}"
        }
    }

    HistoryRange.YEAR -> {
        val startMonth = YearMonth.from(startDate)
        val endMonth = YearMonth.from(endDate)
        val monthOnly = DateTimeFormatter.ofPattern("MMM", locale)
        val monthYear = DateTimeFormatter.ofPattern("MMM yyyy", locale)
        if (startMonth.year == endMonth.year) {
            "${startMonth.format(monthOnly)} – ${endMonth.format(monthYear)}"
        } else {
            "${startMonth.format(monthYear)} – ${endMonth.format(monthYear)}"
        }
    }
}
