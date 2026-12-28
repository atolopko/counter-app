package com.example.counterapp

import com.example.counterapp.data.CloudEventLog
import com.example.counterapp.ui.HistoryRange
import com.example.counterapp.ui.aggregateHistoryWindow
import com.example.counterapp.ui.computeHistoryWindow
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryBucketingTest {
    private val nyZone: ZoneId = ZoneId.of("America/New_York")
    private val utcZone: ZoneId = ZoneOffset.UTC
    private val usLocale: Locale = Locale.US

    private fun epochMs(
        year: Int,
        month: Int,
        day: Int,
        hour: Int,
        minute: Int,
        zone: ZoneId = nyZone
    ): Long = LocalDateTime.of(year, month, day, hour, minute)
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private fun log(
        id: String,
        timestamp: Long,
        amountChanged: Int,
        resultingCount: Int,
        seq: Long = 0L
    ): CloudEventLog = CloudEventLog(
        id = id,
        counterId = "c-1",
        seq = seq,
        timestamp = timestamp,
        amountChanged = amountChanged,
        resultingCount = resultingCount
    )

    @Test
    fun computeHistoryWindow_allFiveRangesAndLabels() {
        val today = LocalDate.of(2026, 12, 28)

        val day = computeHistoryWindow(HistoryRange.DAY, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2026, 12, 28), day.startDate)
        assertEquals(LocalDate.of(2026, 12, 28), day.endDate)
        assertEquals("Today · Dec 28, 2026", day.label)

        val week = computeHistoryWindow(HistoryRange.WEEK, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2026, 12, 22), week.startDate)
        assertEquals(LocalDate.of(2026, 12, 28), week.endDate)
        assertEquals("Dec 22 – Dec 28, 2026", week.label)

        val fourWeeks = computeHistoryWindow(HistoryRange.FOUR_WEEKS, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2026, 12, 1), fourWeeks.startDate)
        assertEquals(LocalDate.of(2026, 12, 28), fourWeeks.endDate)
        assertEquals("Dec 1 – Dec 28, 2026", fourWeeks.label)

        val quarter = computeHistoryWindow(HistoryRange.QUARTER, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2026, 9, 29), quarter.startDate)
        assertEquals(LocalDate.of(2026, 12, 28), quarter.endDate)
        assertEquals("Sep 29 – Dec 28, 2026", quarter.label)

        val year = computeHistoryWindow(HistoryRange.YEAR, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2026, 1, 1), year.startDate)
        assertEquals(LocalDate.of(2026, 12, 28), year.endDate)
        assertEquals("Jan – Dec 2026", year.label)

        // Verify ALL range is removed and exactly 5 ranges exist
        assertEquals(
            listOf("Day", "Week", "4W", "Qtr", "Year"),
            HistoryRange.entries.map { it.label }
        )
    }

    @Test
    fun computeHistoryWindow_negativeOffsetsAreContiguousAndNonOverlapping() {
        val today = LocalDate.of(2026, 3, 15)

        HistoryRange.entries.forEach { range ->
            val current = computeHistoryWindow(range, today, windowOffset = 0, zoneId = nyZone, locale = usLocale)
            val prev = computeHistoryWindow(range, today, windowOffset = -1, zoneId = nyZone, locale = usLocale)
            val prev2 = computeHistoryWindow(range, today, windowOffset = -2, zoneId = nyZone, locale = usLocale)

            assertEquals(
                "Range $range offset -1 should end immediately before offset 0",
                current.startDate,
                prev.endDate.plusDays(1)
            )
            assertEquals(
                "Range $range offset -1 endExclusiveMs should equal offset 0 startMs",
                current.startMs,
                prev.endExclusiveMs
            )
            assertEquals(
                "Range $range offset -2 should end immediately before offset -1",
                prev.startDate,
                prev2.endDate.plusDays(1)
            )
        }
    }

    @Test
    fun localTimezoneMidnightBoundary_eventAt2330NewYorkStaysOnLocalDayNotUtcNextDay() {
        // 2026-12-27 23:30 EST == 2026-12-28 04:30 UTC!
        // In America/New_York, this belongs to Dec 27, NOT Dec 28.
        val dec27LateLocalMs = epochMs(2026, 12, 27, 23, 30, nyZone)
        val dec28EarlyLocalMs = epochMs(2026, 12, 28, 0, 15, nyZone)
        val dec28LateLocalMs = epochMs(2026, 12, 28, 23, 45, nyZone)
        val dec29MidnightLocalMs = epochMs(2026, 12, 29, 0, 0, nyZone)

        // Sanity check that dec27LateLocalMs is indeed Dec 28 in UTC
        assertEquals(
            LocalDate.of(2026, 12, 28),
            java.time.Instant.ofEpochMilli(dec27LateLocalMs).atZone(utcZone).toLocalDate()
        )

        val logs = listOf(
            log("l-1", dec27LateLocalMs, amountChanged = 10, resultingCount = 10, seq = 1),
            log("l-2", dec28EarlyLocalMs, amountChanged = 5, resultingCount = 15, seq = 2),
            log("l-3", dec28LateLocalMs, amountChanged = 7, resultingCount = 22, seq = 3),
            log("l-4", dec29MidnightLocalMs, amountChanged = 100, resultingCount = 122, seq = 4)
        )

        // DAY window for Dec 28 in America/New_York:
        val dayWindow = computeHistoryWindow(
            HistoryRange.DAY,
            today = LocalDate.of(2026, 12, 28),
            zoneId = nyZone,
            locale = usLocale
        )
        val dayAgg = aggregateHistoryWindow(logs, dayWindow, zoneId = nyZone, locale = usLocale)

        // l-1 (Dec 27 23:30 NY) must be counted in openingCount, NOT in Dec 28 windowLogs!
        assertEquals(10, dayAgg.openingCount)
        // l-4 (Dec 29 00:00 NY) is exclusive end, must NOT be included!
        assertEquals(listOf("l-3", "l-2"), dayAgg.windowLogs.map { it.id })
        assertEquals(24, dayAgg.buckets.size)
        assertEquals(5, dayAgg.buckets[0].delta)
        assertEquals(15, dayAgg.buckets[0].closingCount)
        assertEquals(7, dayAgg.buckets[23].delta)
        assertEquals(22, dayAgg.buckets[23].closingCount)

        // WEEK window ending Dec 28 in America/New_York:
        val weekWindow = computeHistoryWindow(
            HistoryRange.WEEK,
            today = LocalDate.of(2026, 12, 28),
            zoneId = nyZone,
            locale = usLocale
        )
        val weekAgg = aggregateHistoryWindow(logs, weekWindow, zoneId = nyZone, locale = usLocale)
        assertEquals(7, weekAgg.buckets.size)
        val dec27Bucket = weekAgg.buckets.first { it.startDate == LocalDate.of(2026, 12, 27) }
        val dec28Bucket = weekAgg.buckets.first { it.startDate == LocalDate.of(2026, 12, 28) }
        assertEquals(10, dec27Bucket.delta)
        assertEquals(1, dec27Bucket.entryCount)
        assertEquals(12, dec28Bucket.delta)
        assertEquals(2, dec28Bucket.entryCount)
        assertEquals(22, dec28Bucket.closingCount)
    }

    @Test
    fun dstSpringForward_produces23HourlyBucketsAndAssignsLogsAccurately() {
        // 2026-03-08 in America/New_York: clocks jump 02:00 -> 03:00 (23-hour day)
        val springForwardDay = LocalDate.of(2026, 3, 8)
        val window = computeHistoryWindow(
            HistoryRange.DAY,
            today = springForwardDay,
            zoneId = nyZone,
            locale = usLocale
        )
        assertEquals(23L * 3_600_000L, window.endExclusiveMs - window.startMs)

        val beforeJumpMs = epochMs(2026, 3, 8, 1, 30, nyZone) // 01:30 EST
        val afterJumpMs = epochMs(2026, 3, 8, 3, 15, nyZone)  // 03:15 EDT
        val logs = listOf(
            log("l-1", beforeJumpMs, 5, 5, seq = 1),
            log("l-2", afterJumpMs, 8, 13, seq = 2)
        )

        val agg = aggregateHistoryWindow(logs, window, zoneId = nyZone, locale = usLocale)
        assertEquals(23, agg.buckets.size)
        assertEquals("01:00", agg.buckets[1].axisLabel)
        assertEquals(5, agg.buckets[1].delta)
        // Next bucket jumps directly to 03:00 EDT
        assertEquals("03:00", agg.buckets[2].axisLabel)
        assertEquals(8, agg.buckets[2].delta)
        assertEquals(13, agg.buckets.last().closingCount)
    }

    @Test
    fun dstFallBack_produces25HourlyBucketsAndDistinguishesRepeated1AmHours() {
        // 2026-11-01 in America/New_York: 01:00 occurs twice (EDT then EST, 25-hour day)
        val fallBackDay = LocalDate.of(2026, 11, 1)
        val window = computeHistoryWindow(
            HistoryRange.DAY,
            today = fallBackDay,
            zoneId = nyZone,
            locale = usLocale
        )
        assertEquals(25L * 3_600_000L, window.endExclusiveMs - window.startMs)

        val first130Ms = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, nyZone)
            .withEarlierOffsetAtOverlap()
            .toInstant()
            .toEpochMilli()
        val second130Ms = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, nyZone)
            .withLaterOffsetAtOverlap()
            .toInstant()
            .toEpochMilli()

        val logs = listOf(
            log("l-edt", first130Ms, 4, 4, seq = 1),
            log("l-est", second130Ms, 6, 10, seq = 2)
        )

        val agg = aggregateHistoryWindow(logs, window, zoneId = nyZone, locale = usLocale)
        assertEquals(25, agg.buckets.size)
        assertEquals("01:00", agg.buckets[1].axisLabel)
        assertEquals(4, agg.buckets[1].delta)
        assertEquals(listOf("l-edt"), agg.buckets[1].logs.map { it.id })

        assertEquals("01:00", agg.buckets[2].axisLabel)
        assertEquals(6, agg.buckets[2].delta)
        assertEquals(listOf("l-est"), agg.buckets[2].logs.map { it.id })
        assertEquals(10, agg.buckets.last().closingCount)
    }

    @Test
    fun fourWeeks_createsFourExactSevenDayBucketsAnchoredToEndDate() {
        val today = LocalDate.of(2026, 12, 28)
        val window = computeHistoryWindow(HistoryRange.FOUR_WEEKS, today, zoneId = nyZone, locale = usLocale)
        val logs = listOf(
            log("l-old", epochMs(2026, 11, 30, 20, 0), 50, 50, seq = 1),
            log("l-w1", epochMs(2026, 12, 2, 10, 0), 10, 60, seq = 2),
            log("l-w4a", epochMs(2026, 12, 22, 8, 0), 15, 75, seq = 3),
            log("l-w4b", epochMs(2026, 12, 28, 19, 0), 5, 80, seq = 4)
        )

        val agg = aggregateHistoryWindow(logs, window, zoneId = nyZone, locale = usLocale)
        assertEquals(50, agg.openingCount)
        assertEquals(4, agg.buckets.size)

        assertEquals(LocalDate.of(2026, 12, 1), agg.buckets[0].startDate)
        assertEquals(LocalDate.of(2026, 12, 7), agg.buckets[0].endDate)
        assertEquals("12/01", agg.buckets[0].axisLabel)
        assertEquals("Dec 1 – Dec 7", agg.buckets[0].periodLabel)
        assertEquals(10, agg.buckets[0].delta)
        assertEquals(50, agg.buckets[0].openingCount)
        assertEquals(60, agg.buckets[0].closingCount)

        // Middle two buckets are empty and carry forward closingCount = 60
        assertEquals(0, agg.buckets[1].delta)
        assertEquals(60, agg.buckets[1].openingCount)
        assertEquals(60, agg.buckets[1].closingCount)
        assertEquals(0, agg.buckets[2].delta)
        assertEquals(60, agg.buckets[2].openingCount)
        assertEquals(60, agg.buckets[2].closingCount)

        assertEquals(LocalDate.of(2026, 12, 22), agg.buckets[3].startDate)
        assertEquals(LocalDate.of(2026, 12, 28), agg.buckets[3].endDate)
        assertEquals("12/22", agg.buckets[3].axisLabel)
        assertEquals("Dec 22 – Dec 28", agg.buckets[3].periodLabel)
        assertEquals(20, agg.buckets[3].delta)
        assertEquals(60, agg.buckets[3].openingCount)
        assertEquals(80, agg.buckets[3].closingCount)
        assertEquals(2, agg.buckets[3].entryCount)

        // groupedLogRows: newest-first, empty buckets excluded
        assertEquals(2, agg.groupedLogRows.size)
        assertEquals("Dec 22 – Dec 28", agg.groupedLogRows[0].periodLabel)
        assertEquals("Dec 1 – Dec 7", agg.groupedLogRows[1].periodLabel)
    }

    @Test
    fun quarter_usesSevenDayBucketsAnchoredToEndWithPartialOldestBucket() {
        // 2026-03-15 -> startDate = 2025-12-16 (90 days = 12 * 7 + 6 days)
        val today = LocalDate.of(2026, 3, 15)
        val window = computeHistoryWindow(HistoryRange.QUARTER, today, zoneId = utcZone, locale = usLocale)
        assertEquals(LocalDate.of(2025, 12, 16), window.startDate)
        assertEquals(LocalDate.of(2026, 3, 15), window.endDate)

        val agg = aggregateHistoryWindow(emptyList(), window, zoneId = utcZone, locale = usLocale)
        assertEquals(13, agg.buckets.size)

        // Oldest bucket is partial 6 days: Dec 16 .. Dec 21
        assertEquals(LocalDate.of(2025, 12, 16), agg.buckets.first().startDate)
        assertEquals(LocalDate.of(2025, 12, 21), agg.buckets.first().endDate)
        assertEquals("Dec 16 – Dec 21", agg.buckets.first().periodLabel)

        // Newest bucket is full 7 days anchored to endDate: Mar 9 .. Mar 15
        assertEquals(LocalDate.of(2026, 3, 9), agg.buckets.last().startDate)
        assertEquals(LocalDate.of(2026, 3, 15), agg.buckets.last().endDate)
        assertEquals("Mar 9 – Mar 15", agg.buckets.last().periodLabel)

        // Also test 92-day quarter where partial oldest bucket is 1 single day (2026-07-01 .. 2026-09-30)
        val sep30Window = computeHistoryWindow(
            HistoryRange.QUARTER,
            today = LocalDate.of(2026, 9, 30),
            zoneId = utcZone,
            locale = usLocale
        )
        val sep30Agg = aggregateHistoryWindow(emptyList(), sep30Window, zoneId = utcZone, locale = usLocale)
        assertEquals(14, sep30Agg.buckets.size)
        assertEquals(LocalDate.of(2026, 7, 1), sep30Agg.buckets.first().startDate)
        assertEquals(LocalDate.of(2026, 7, 1), sep30Agg.buckets.first().endDate)
        assertEquals("Jul 1", sep30Agg.buckets.first().periodLabel)
    }

    @Test
    fun year_creates12MonthlyBucketsWithMonthLabels() {
        val today = LocalDate.of(2026, 3, 15)
        val window = computeHistoryWindow(HistoryRange.YEAR, today, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2025, 4, 1), window.startDate)
        assertEquals(LocalDate.of(2026, 3, 15), window.endDate)
        assertEquals("Apr 2025 – Mar 2026", window.label)

        val logs = listOf(
            log("l-pre", epochMs(2025, 3, 31, 23, 0), 100, 100, seq = 1),
            log("l-apr", epochMs(2025, 4, 10, 12, 0), 25, 125, seq = 2),
            log("l-mar", epochMs(2026, 3, 15, 18, 0), 30, 155, seq = 3)
        )

        val agg = aggregateHistoryWindow(logs, window, zoneId = nyZone, locale = usLocale)
        assertEquals(100, agg.openingCount)
        assertEquals(12, agg.buckets.size)
        assertEquals("Apr", agg.buckets.first().axisLabel)
        assertEquals("Apr 2025", agg.buckets.first().periodLabel)
        assertEquals(25, agg.buckets.first().delta)
        assertEquals(125, agg.buckets.first().closingCount)

        assertEquals("Mar", agg.buckets.last().axisLabel)
        assertEquals("Mar 2026", agg.buckets.last().periodLabel)
        assertEquals(30, agg.buckets.last().delta)
        assertEquals(155, agg.buckets.last().closingCount)

        assertEquals(listOf("Mar 2026", "Apr 2025"), agg.groupedLogRows.map { it.periodLabel })
    }

    @Test
    fun openingCountCarriesForwardAcrossEmptyBucketsAndNegativeDeltas() {
        val today = LocalDate.of(2026, 12, 28)
        val window = computeHistoryWindow(HistoryRange.WEEK, today, zoneId = nyZone, locale = usLocale)

        val logs = listOf(
            // Before window: two logs at same timestamp, tie-broken by seq
            log("l-0a", epochMs(2026, 12, 20, 10, 0), 20, 20, seq = 1),
            log("l-0b", epochMs(2026, 12, 20, 10, 0), 10, 30, seq = 2),
            // Dec 23: negative delta (-15 -> closing 15)
            log("l-1", epochMs(2026, 12, 23, 9, 0), -15, 15, seq = 3),
            // Dec 26: +5 and -5 -> net 0 delta, 2 entries, closing still 15
            log("l-2", epochMs(2026, 12, 26, 8, 0), 5, 20, seq = 4),
            log("l-3", epochMs(2026, 12, 26, 18, 0), -5, 15, seq = 5),
            // Dec 28: +10 -> closing 25
            log("l-4", epochMs(2026, 12, 28, 12, 0), 10, 25, seq = 6)
        )

        val agg = aggregateHistoryWindow(logs, window, zoneId = nyZone, locale = usLocale)
        assertEquals(30, agg.openingCount)

        // Dec 22 (empty): opening 30, delta 0, closing 30
        assertEquals(30, agg.buckets[0].openingCount)
        assertEquals(0, agg.buckets[0].delta)
        assertEquals(30, agg.buckets[0].closingCount)

        // Dec 23: opening 30, delta -15, closing 15
        assertEquals(30, agg.buckets[1].openingCount)
        assertEquals(-15, agg.buckets[1].delta)
        assertEquals(15, agg.buckets[1].closingCount)

        // Dec 24 & Dec 25 (empty): carry forward 15
        assertEquals(15, agg.buckets[2].openingCount)
        assertEquals(15, agg.buckets[2].closingCount)
        assertEquals(15, agg.buckets[3].openingCount)
        assertEquals(15, agg.buckets[3].closingCount)

        // Dec 26: net 0 delta with 2 entries -> STILL appears in groupedLogRows!
        assertEquals(15, agg.buckets[4].openingCount)
        assertEquals(0, agg.buckets[4].delta)
        assertEquals(15, agg.buckets[4].closingCount)
        assertEquals(2, agg.buckets[4].entryCount)

        // Dec 28: opening 15, delta +10, closing 25
        assertEquals(15, agg.buckets[6].openingCount)
        assertEquals(10, agg.buckets[6].delta)
        assertEquals(25, agg.buckets[6].closingCount)

        // groupedLogRows: newest-first (Dec 28, Dec 26, Dec 23), no empty days, no time-of-day
        assertEquals(3, agg.groupedLogRows.size)
        assertEquals(listOf("Mon, Dec 28", "Sat, Dec 26", "Wed, Dec 23"), agg.groupedLogRows.map { it.periodLabel })
        agg.groupedLogRows.forEach { row ->
            assertFalse("Grouped periodLabel must never contain time-of-day", row.periodLabel.contains(":"))
        }
        assertTrue(agg.groupedLogRows.all { it.entryCount > 0 })
    }

    @Test
    fun windowLabels_sameYearAndCrossYearAcrossAllRanges() {
        // Same-year scrolled labels
        val dec28 = LocalDate.of(2026, 12, 28)
        assertEquals(
            "Today · Dec 28, 2026",
            computeHistoryWindow(HistoryRange.DAY, dec28, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Yesterday · Dec 27, 2026",
            computeHistoryWindow(HistoryRange.DAY, dec28, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Fri, Dec 25, 2026",
            computeHistoryWindow(HistoryRange.DAY, dec28, windowOffset = -3, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Dec 15 – Dec 21, 2026",
            computeHistoryWindow(HistoryRange.WEEK, dec28, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Nov 3 – Nov 30, 2026",
            computeHistoryWindow(HistoryRange.FOUR_WEEKS, dec28, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Jun 29 – Sep 28, 2026",
            computeHistoryWindow(HistoryRange.QUARTER, dec28, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Jan – Dec 2025",
            computeHistoryWindow(HistoryRange.YEAR, dec28, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )

        // Cross-year labels
        val jan3 = LocalDate.of(2026, 1, 3)
        assertEquals(
            "Today · Jan 3, 2026",
            computeHistoryWindow(HistoryRange.DAY, jan3, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Yesterday · Dec 31, 2025",
            computeHistoryWindow(HistoryRange.DAY, LocalDate.of(2026, 1, 1), windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Wed, Dec 31, 2025",
            computeHistoryWindow(HistoryRange.DAY, jan3, windowOffset = -3, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Dec 28, 2025 – Jan 3, 2026",
            computeHistoryWindow(HistoryRange.WEEK, jan3, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Dec 21 – Dec 27, 2025",
            computeHistoryWindow(HistoryRange.WEEK, jan3, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Dec 7, 2025 – Jan 3, 2026",
            computeHistoryWindow(HistoryRange.FOUR_WEEKS, jan3, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Oct 4, 2025 – Jan 3, 2026",
            computeHistoryWindow(HistoryRange.QUARTER, jan3, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Feb 2025 – Jan 2026",
            computeHistoryWindow(HistoryRange.YEAR, jan3, windowOffset = 0, zoneId = nyZone, locale = usLocale).label
        )
        assertEquals(
            "Feb 2024 – Jan 2025",
            computeHistoryWindow(HistoryRange.YEAR, jan3, windowOffset = -1, zoneId = nyZone, locale = usLocale).label
        )
    }

    @Test
    fun leapYearBoundaries_stayContiguousAndFormatLabelsCleanly() {
        // Stepping back across Feb 29, 2024
        val mar1Leap = LocalDate.of(2024, 3, 1)
        val dayPrev = computeHistoryWindow(HistoryRange.DAY, mar1Leap, windowOffset = -1, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2024, 2, 29), dayPrev.startDate)
        assertEquals("Yesterday · Feb 29, 2024", dayPrev.label)

        val weekLeap = computeHistoryWindow(HistoryRange.WEEK, mar1Leap, windowOffset = 0, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2024, 2, 24), weekLeap.startDate)
        assertEquals("Feb 24 – Mar 1, 2024", weekLeap.label)

        val fourWeeksLeap = computeHistoryWindow(HistoryRange.FOUR_WEEKS, mar1Leap, windowOffset = 0, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2024, 2, 3), fourWeeksLeap.startDate)
        assertEquals("Feb 3 – Mar 1, 2024", fourWeeksLeap.label)

        // Quarter ending May 31, 2024 stepping back lands cleanly on Feb 29, 2024
        val may31Leap = LocalDate.of(2024, 5, 31)
        val q0 = computeHistoryWindow(HistoryRange.QUARTER, may31Leap, windowOffset = 0, zoneId = nyZone, locale = usLocale)
        val qPrev = computeHistoryWindow(HistoryRange.QUARTER, may31Leap, windowOffset = -1, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2024, 3, 1), q0.startDate)
        assertEquals(LocalDate.of(2024, 5, 31), q0.endDate)
        assertEquals("Mar 1 – May 31, 2024", q0.label)
        assertEquals(LocalDate.of(2023, 12, 1), qPrev.startDate)
        assertEquals(LocalDate.of(2024, 2, 29), qPrev.endDate)
        assertEquals("Dec 1, 2023 – Feb 29, 2024", qPrev.label)
        assertEquals(q0.startDate, qPrev.endDate.plusDays(1))

        // Year stepping back from Feb 15, 2025 ends on leap day Feb 29, 2024
        val feb15AfterLeap = LocalDate.of(2025, 2, 15)
        val y0 = computeHistoryWindow(HistoryRange.YEAR, feb15AfterLeap, windowOffset = 0, zoneId = nyZone, locale = usLocale)
        val yPrev = computeHistoryWindow(HistoryRange.YEAR, feb15AfterLeap, windowOffset = -1, zoneId = nyZone, locale = usLocale)
        assertEquals(LocalDate.of(2024, 3, 1), y0.startDate)
        assertEquals(LocalDate.of(2023, 3, 1), yPrev.startDate)
        assertEquals(LocalDate.of(2024, 2, 29), yPrev.endDate)
        assertEquals("Mar 2023 – Feb 2024", yPrev.label)
        assertEquals(y0.startDate, yPrev.endDate.plusDays(1))
        assertEquals(12, aggregateHistoryWindow(emptyList(), yPrev, zoneId = nyZone, locale = usLocale).buckets.size)
    }

    @Test
    fun dstTransitions_withNegativeOffsetsRemainContiguousAndAccurate() {
        // Spring forward (2026-03-08 in America/New_York) reached via negative offset
        val twoDaysAfterSpring = LocalDate.of(2026, 3, 10)
        val springWindow = computeHistoryWindow(
            HistoryRange.DAY,
            today = twoDaysAfterSpring,
            windowOffset = -2,
            zoneId = nyZone,
            locale = usLocale
        )
        assertEquals(LocalDate.of(2026, 3, 8), springWindow.startDate)
        assertEquals("Sun, Mar 8, 2026", springWindow.label)
        assertEquals(23L * 3_600_000L, springWindow.endExclusiveMs - springWindow.startMs)
        assertEquals(23, aggregateHistoryWindow(emptyList(), springWindow, zoneId = nyZone, locale = usLocale).buckets.size)

        // Fall back (2026-11-01 in America/New_York) reached via negative offset
        val twoDaysAfterFall = LocalDate.of(2026, 11, 3)
        val fallWindow = computeHistoryWindow(
            HistoryRange.DAY,
            today = twoDaysAfterFall,
            windowOffset = -2,
            zoneId = nyZone,
            locale = usLocale
        )
        assertEquals(LocalDate.of(2026, 11, 1), fallWindow.startDate)
        assertEquals("Sun, Nov 1, 2026", fallWindow.label)
        assertEquals(25L * 3_600_000L, fallWindow.endExclusiveMs - fallWindow.startMs)
        assertEquals(25, aggregateHistoryWindow(emptyList(), fallWindow, zoneId = nyZone, locale = usLocale).buckets.size)

        // Week window stepping across spring forward DST boundary stays contiguous in epoch millis
        val weekAfterDst = computeHistoryWindow(HistoryRange.WEEK, LocalDate.of(2026, 3, 14), windowOffset = 0, zoneId = nyZone, locale = usLocale)
        val weekBeforeDst = computeHistoryWindow(HistoryRange.WEEK, LocalDate.of(2026, 3, 14), windowOffset = -1, zoneId = nyZone, locale = usLocale)
        assertEquals(weekAfterDst.startMs, weekBeforeDst.endExclusiveMs)
        assertEquals("Mar 8 – Mar 14, 2026", weekAfterDst.label)
        assertEquals("Mar 1 – Mar 7, 2026", weekBeforeDst.label)
    }
}
