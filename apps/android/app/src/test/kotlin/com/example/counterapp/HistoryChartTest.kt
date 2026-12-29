package com.example.counterapp

import androidx.compose.ui.graphics.Color
import com.example.counterapp.ui.components.ChartGoalLine
import com.example.counterapp.ui.components.ChartMode
import com.example.counterapp.ui.components.ChartYAxisScale
import com.example.counterapp.ui.components.computeNonOverlappingPillTops
import com.example.counterapp.ui.components.computeXAxisLabelIndices
import com.example.counterapp.ui.components.computeYAxisScale
import com.example.counterapp.ui.components.filterVisibleGoalLines
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryChartTest {

    @Test
    fun computeYAxisScale_deltaModeAlwaysAnchorsAtZeroOrLowerForNegativeValues() {
        // All-positive buckets still anchor minY at 0, never at the lowest positive bucket
        val allPositive = computeYAxisScale(
            values = listOf(10, 20, 30),
            mode = ChartMode.DELTA
        )
        assertEquals(0, allPositive.minY)
        assertEquals(30, allPositive.maxY)
        assertEquals(0, allPositive.ticks.first())
        assertEquals(30, allPositive.ticks.last())
        assertStrictlyIncreasing(allPositive.ticks)

        // Mixed negative & positive deltas drop minY below 0 so negative bars render cleanly
        val mixedSign = computeYAxisScale(
            values = listOf(-5, 10, 20),
            mode = ChartMode.DELTA
        )
        assertEquals(-5, mixedSign.minY)
        assertEquals(20, mixedSign.maxY)
        assertEquals(-5, mixedSign.ticks.first())
        assertEquals(20, mixedSign.ticks.last())
        assertStrictlyIncreasing(mixedSign.ticks)

        // All-negative deltas keep 0 as the upper anchor baseline
        val allNegative = computeYAxisScale(
            values = listOf(-20, -10, -5),
            mode = ChartMode.DELTA
        )
        assertEquals(-20, allNegative.minY)
        assertEquals(0, allNegative.maxY)
        assertEquals(-20, allNegative.ticks.first())
        assertEquals(0, allNegative.ticks.last())
        assertStrictlyIncreasing(allNegative.ticks)

        // Delta mode ignores openingCount (always anchors at 0)
        val withOpeningCount = computeYAxisScale(
            values = listOf(10, 20, 30),
            mode = ChartMode.DELTA,
            openingCount = 500
        )
        assertEquals(0, withOpeningCount.minY)
        assertEquals(30, withOpeningCount.maxY)
    }

    @Test
    fun computeYAxisScale_deltaModeFlatAllZeroWithAndWithoutPrimaryGoal() {
        val allZeroNoGoal = computeYAxisScale(
            values = listOf(0, 0, 0),
            mode = ChartMode.DELTA
        )
        assertEquals(0, allZeroNoGoal.minY)
        assertEquals(4, allZeroNoGoal.maxY)
        assertEquals(listOf(0, 1, 2, 3, 4), allZeroNoGoal.ticks)

        val allZeroWithGoal = computeYAxisScale(
            values = listOf(0, 0, 0),
            mode = ChartMode.DELTA,
            primaryGoalValues = listOf(50)
        )
        assertEquals(0, allZeroWithGoal.minY)
        assertEquals(50, allZeroWithGoal.maxY)
        assertEquals(0, allZeroWithGoal.ticks.first())
        assertEquals(50, allZeroWithGoal.ticks.last())
        assertStrictlyIncreasing(allZeroWithGoal.ticks)

        val emptyDelta = computeYAxisScale(
            values = emptyList(),
            mode = ChartMode.DELTA
        )
        assertEquals(0, emptyDelta.minY)
        assertEquals(4, emptyDelta.maxY)
        assertEquals(listOf(0, 1, 2, 3, 4), emptyDelta.ticks)
    }

    @Test
    fun computeYAxisScale_cumulativeModeAnchorsAtOpeningCount() {
        // First bucket already climbed above openingCount -> minY must still be openingCount (1200)
        val climbedFirstBucket = computeYAxisScale(
            values = listOf(1225, 1250, 1275),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1200
        )
        assertEquals(1200, climbedFirstBucket.minY)
        assertEquals(1275, climbedFirstBucket.maxY)
        assertEquals(1200, climbedFirstBucket.ticks.first())
        assertEquals(1275, climbedFirstBucket.ticks.last())
        assertStrictlyIncreasing(climbedFirstBucket.ticks)

        // Exact window starting at openingCount
        val startsAtOpening = computeYAxisScale(
            values = listOf(1200, 1215, 1240, 1260),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1200
        )
        assertEquals(1200, startsAtOpening.minY)
        assertEquals(1260, startsAtOpening.maxY)
        assertEquals(listOf(1200, 1215, 1230, 1245, 1260), startsAtOpening.ticks)

        // Negative edit dips below openingCount -> minY drops to include lowest value
        val dippedBelowOpening = computeYAxisScale(
            values = listOf(490, 510),
            mode = ChartMode.CUMULATIVE,
            openingCount = 500
        )
        assertEquals(490, dippedBelowOpening.minY)
        assertEquals(510, dippedBelowOpening.maxY)
        assertEquals(490, dippedBelowOpening.ticks.first())
        assertEquals(510, dippedBelowOpening.ticks.last())
        assertStrictlyIncreasing(dippedBelowOpening.ticks)
    }

    @Test
    fun computeYAxisScale_cumulativeModeFlatAndEdgeCasesPadUpwardWithoutDippingBelowOpening() {
        // Flat window at openingCount 500 without primary goal -> minY stays 500, pads upward to 550
        val flat500 = computeYAxisScale(
            values = listOf(500, 500),
            mode = ChartMode.CUMULATIVE,
            openingCount = 500
        )
        assertEquals(500, flat500.minY)
        assertTrue(flat500.maxY > 500)
        assertEquals(550, flat500.maxY)
        assertEquals(500, flat500.ticks.first())
        assertEquals(550, flat500.ticks.last())
        assertStrictlyIncreasing(flat500.ticks)

        // Small non-zero flat window (pad = max(1, 3 / 10) = 1 -> 3..4)
        val flat3 = computeYAxisScale(
            values = listOf(3, 3),
            mode = ChartMode.CUMULATIVE,
            openingCount = 3
        )
        assertEquals(3, flat3.minY)
        assertEquals(4, flat3.maxY)
        assertEquals(listOf(3, 4), flat3.ticks)

        // Negative flat window pads upward without dipping below openingCount (-100..-90)
        val flatNeg = computeYAxisScale(
            values = listOf(-100, -100),
            mode = ChartMode.CUMULATIVE,
            openingCount = -100
        )
        assertEquals(-100, flatNeg.minY)
        assertEquals(-90, flatNeg.maxY)
        assertEquals(-100, flatNeg.ticks.first())
        assertEquals(-90, flatNeg.ticks.last())
        assertStrictlyIncreasing(flatNeg.ticks)

        // Single value equal to openingCount
        val singleValue = computeYAxisScale(
            values = listOf(42),
            mode = ChartMode.CUMULATIVE,
            openingCount = 42
        )
        assertEquals(42, singleValue.minY)
        assertTrue(singleValue.maxY > 42)
        assertStrictlyIncreasing(singleValue.ticks)

        // Int.MAX_VALUE overflow guard does not wrap around or divide by zero
        val maxIntFlat = computeYAxisScale(
            values = listOf(Int.MAX_VALUE),
            mode = ChartMode.CUMULATIVE,
            openingCount = Int.MAX_VALUE
        )
        assertTrue(maxIntFlat.maxY > maxIntFlat.minY)
        assertEquals(Int.MAX_VALUE, maxIntFlat.maxY)
        assertStrictlyIncreasing(maxIntFlat.ticks)

        // Tight non-flat spans: ticks are deduplicated and strictly increasing
        val span1 = computeYAxisScale(
            values = listOf(10, 11),
            mode = ChartMode.CUMULATIVE,
            openingCount = 10
        )
        assertEquals(listOf(10, 11), span1.ticks)

        val span2 = computeYAxisScale(
            values = listOf(10, 12),
            mode = ChartMode.CUMULATIVE,
            openingCount = 10
        )
        assertEquals(listOf(10, 11, 12), span2.ticks)

        val span3 = computeYAxisScale(
            values = listOf(10, 13),
            mode = ChartMode.CUMULATIVE,
            openingCount = 10
        )
        assertEquals(listOf(10, 11, 12, 13), span3.ticks)
    }

    @Test
    fun computeYAxisScale_expandsForPrimaryGoalValuesAndHandlesFlatEdgeCases() {
        // Unreached primary goal in Total mode expands maxY while keeping minY = openingCount
        val totalScale = computeYAxisScale(
            values = listOf(1200, 1210),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1200,
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1200, totalScale.minY)
        assertEquals(1250, totalScale.maxY)
        assertStrictlyIncreasing(totalScale.ticks)

        // Unreached primary goal in Added bar mode expands maxY while keeping minY = 0
        val deltaScale = computeYAxisScale(
            values = listOf(5, 20),
            mode = ChartMode.DELTA,
            primaryGoalValues = listOf(50)
        )
        assertEquals(0, deltaScale.minY)
        assertEquals(50, deltaScale.maxY)
        assertStrictlyIncreasing(deltaScale.ticks)

        // Surpassed primary goal below openingCount expands minY so it stays visible
        val belowMinScale = computeYAxisScale(
            values = listOf(100, 110, 120),
            mode = ChartMode.CUMULATIVE,
            openingCount = 100,
            primaryGoalValues = listOf(50)
        )
        assertEquals(50, belowMinScale.minY)
        assertEquals(120, belowMinScale.maxY)
        assertStrictlyIncreasing(belowMinScale.ticks)

        // Flat non-zero opening baseline (no taps yet today) + Daily primary target -> 1200..1250
        val flatBaselineWithGoal = computeYAxisScale(
            values = listOf(1200, 1200, 1200),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1200,
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1200, flatBaselineWithGoal.minY)
        assertEquals(1250, flatBaselineWithGoal.maxY)
        assertStrictlyIncreasing(flatBaselineWithGoal.ticks)

        // Flat window exactly equal to primary goal -> keeps minY = 1250 and pads upward
        val flatEqualToGoal = computeYAxisScale(
            values = listOf(1250, 1250),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1250,
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1250, flatEqualToGoal.minY)
        assertEquals(1375, flatEqualToGoal.maxY)
        assertTrue(1250 in flatEqualToGoal.ticks)
        assertStrictlyIncreasing(flatEqualToGoal.ticks)
    }

    @Test
    fun computeYAxisScale_andFilterVisibleGoalLines_includesPrimaryAndClipsOutOfRangeSecondary() {
        val goalLines = listOf(
            ChartGoalLine(label = "Daily", value = 1250, color = Color.Blue, isPrimary = true),
            ChartGoalLine(label = "Weekly", value = 1240, color = Color.Green, isPrimary = false),
            ChartGoalLine(label = "Monthly", value = 1600, color = Color.Yellow, isPrimary = false),
            ChartGoalLine(label = "Yearly", value = 5000, color = Color.Magenta, isPrimary = false)
        )

        val primaryValues = goalLines.filter { it.isPrimary }.map { it.value }
        val scale = computeYAxisScale(
            values = listOf(1200, 1208, 1215),
            mode = ChartMode.CUMULATIVE,
            openingCount = 1200,
            primaryGoalValues = primaryValues
        )

        // Scale expands to include primary Daily (1250), NOT Monthly (1600) or Yearly (5000)
        assertEquals(1200, scale.minY)
        assertEquals(1250, scale.maxY)

        // Visible goals include primary Daily (1250) and in-range secondary Weekly (1240),
        // while clipping out-of-range Monthly (1600) and Yearly (5000)
        val visible = filterVisibleGoalLines(goalLines, scale)
        assertEquals(listOf("Daily", "Weekly"), visible.map { it.label })
    }

    @Test
    fun filterVisibleGoalLines_clipsOutOfRangeGoalsAndPreservesBounds() {
        val scale = ChartYAxisScale(minY = 1200, maxY = 1260, ticks = listOf(1200, 1215, 1230, 1245, 1260))
        val goals = listOf(
            ChartGoalLine("Below", 1199, Color.Red),
            ChartGoalLine("AtMin", 1200, Color.Green),
            ChartGoalLine("Inside", 1235, Color.Blue),
            ChartGoalLine("AtMax", 1260, Color.Yellow),
            ChartGoalLine("Above", 1500, Color.Cyan)
        )

        val visible = filterVisibleGoalLines(goals, scale)

        assertEquals(listOf("AtMin", "Inside", "AtMax"), visible.map { it.label })
        assertEquals(1200, scale.minY)
        assertEquals(1260, scale.maxY)
    }

    @Test
    fun filterVisibleGoalLines_handlesNegativeScaleAndEmptyList() {
        val negScale = ChartYAxisScale(minY = -20, maxY = -5, ticks = listOf(-20, -15, -10, -5))
        val goals = listOf(
            ChartGoalLine("TooLow", -25, Color.Red),
            ChartGoalLine("InRange", -10, Color.Green),
            ChartGoalLine("ZeroAbove", 0, Color.Blue)
        )

        assertEquals(listOf("InRange"), filterVisibleGoalLines(goals, negScale).map { it.label })
        assertTrue(filterVisibleGoalLines(emptyList(), negScale).isEmpty())
    }

    @Test
    fun computeXAxisLabelIndices_handlesVariousPointCountsWithoutOutOfBoundsOrOverflow() {
        assertEquals(emptySet<Int>(), computeXAxisLabelIndices(pointCount = 0, maxLabels = 6))
        assertEquals(emptySet<Int>(), computeXAxisLabelIndices(pointCount = 7, maxLabels = 0))
        assertEquals(setOf(0), computeXAxisLabelIndices(pointCount = 1, maxLabels = 6))
        assertEquals(setOf(0), computeXAxisLabelIndices(pointCount = 10, maxLabels = 1))
        assertEquals(setOf(0, 9), computeXAxisLabelIndices(pointCount = 10, maxLabels = 2))
        assertEquals(setOf(0, 1, 2, 3), computeXAxisLabelIndices(pointCount = 4, maxLabels = 7))
        assertEquals(setOf(0, 1, 2, 3, 4, 5, 6), computeXAxisLabelIndices(pointCount = 7, maxLabels = 7))

        for (count in listOf(12, 13, 24, 25)) {
            val indices = computeXAxisLabelIndices(pointCount = count, maxLabels = 6)
            assertTrue("Expected <= 6 labels for count=$count, got $indices", indices.size <= 6)
            assertTrue("Expected start index 0 for count=$count", 0 in indices)
            assertTrue("Expected end index ${count - 1} for count=$count", (count - 1) in indices)
            assertTrue(
                "All indices must be in 0 until $count, got $indices",
                indices.all { it in 0 until count }
            )
        }
    }

    @Test
    fun computeNonOverlappingPillTops_separatesCollidingPillsAndClampsWithinPlotBounds() {
        // Two overlapping pills in the middle -> second nudged below first
        val mid = computeNonOverlappingPillTops(
            desiredTops = listOf(40f, 44f),
            pillHeights = listOf(16f, 16f),
            minTop = 0f,
            maxBottom = 120f,
            minGap = 2f
        )
        assertEquals(40f, mid[0], 0.01f)
        assertEquals(58f, mid[1], 0.01f)

        // Two colliding pills at the bottom edge -> first nudged upward so both stay in bounds
        val bottom = computeNonOverlappingPillTops(
            desiredTops = listOf(104f, 104f),
            pillHeights = listOf(16f, 16f),
            minTop = 0f,
            maxBottom = 120f,
            minGap = 2f
        )
        assertEquals(86f, bottom[0], 0.01f)
        assertEquals(104f, bottom[1], 0.01f)
        assertTrue(bottom[0] >= 0f && bottom[1] + 16f <= 120f)
    }

    private fun assertStrictlyIncreasing(ticks: List<Int>) {
        assertTrue("Expected at least 2 ticks, got $ticks", ticks.size >= 2)
        for (i in 1 until ticks.size) {
            assertTrue(
                "Expected strictly increasing ticks, got $ticks",
                ticks[i] > ticks[i - 1]
            )
        }
    }
}
