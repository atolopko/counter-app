package com.example.counterapp

import androidx.compose.ui.graphics.Color
import com.example.counterapp.ui.components.ChartGoalLine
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
    fun computeYAxisScale_usesExactWindowBoundsWithoutForcingZero() {
        val scale = computeYAxisScale(
            values = listOf(1200, 1215, 1240, 1260)
        )

        assertEquals(1200, scale.minY)
        assertEquals(1260, scale.maxY)
        assertEquals(listOf(1200, 1215, 1230, 1245, 1260), scale.ticks)
    }

    @Test
    fun computeYAxisScale_usesExactWindowBoundsForPositiveMixedAndNegative() {
        val allPositive = computeYAxisScale(
            values = listOf(5, 10, 25)
        )
        assertEquals(5, allPositive.minY)
        assertEquals(25, allPositive.maxY)
        assertEquals(5, allPositive.ticks.first())
        assertEquals(25, allPositive.ticks.last())
        assertStrictlyIncreasing(allPositive.ticks)

        val withZero = computeYAxisScale(
            values = listOf(0, 0, 10, 25)
        )
        assertEquals(0, withZero.minY)
        assertEquals(25, withZero.maxY)
        assertEquals(0, withZero.ticks.first())
        assertEquals(25, withZero.ticks.last())
        assertStrictlyIncreasing(withZero.ticks)

        val mixedSign = computeYAxisScale(
            values = listOf(-15, 0, 10)
        )
        assertEquals(-15, mixedSign.minY)
        assertEquals(10, mixedSign.maxY)
        assertEquals(-15, mixedSign.ticks.first())
        assertEquals(10, mixedSign.ticks.last())
        assertStrictlyIncreasing(mixedSign.ticks)

        val allNegative = computeYAxisScale(
            values = listOf(-20, -10, -5)
        )
        assertEquals(-20, allNegative.minY)
        assertEquals(-5, allNegative.maxY)
        assertEquals(-20, allNegative.ticks.first())
        assertEquals(-5, allNegative.ticks.last())
        assertStrictlyIncreasing(allNegative.ticks)
    }

    @Test
    fun computeYAxisScale_flatAndEdgeCasesNeverDivideByZeroAndProduceValidTicks() {
        // Empty list
        val emptyScale = computeYAxisScale(emptyList())
        assertEquals(0, emptyScale.minY)
        assertEquals(4, emptyScale.maxY)
        assertEquals(listOf(0, 1, 2, 3, 4), emptyScale.ticks)

        // All-zero flat window
        val allZero = computeYAxisScale(listOf(0, 0, 0))
        assertEquals(0, allZero.minY)
        assertEquals(4, allZero.maxY)
        assertEquals(listOf(0, 1, 2, 3, 4), allZero.ticks)

        // Non-zero flat window (e.g. historical count 500 with 0 new entries)
        val flat500 = computeYAxisScale(listOf(500, 500, 500))
        assertEquals(450, flat500.minY)
        assertEquals(550, flat500.maxY)
        assertEquals(listOf(450, 475, 500, 525, 550), flat500.ticks)

        // Small non-zero flat window (pad = max(1, 3 / 10) = 1)
        val flat3 = computeYAxisScale(listOf(3, 3))
        assertEquals(2, flat3.minY)
        assertEquals(4, flat3.maxY)
        assertEquals(listOf(2, 3, 4), flat3.ticks)

        // Negative flat window
        val flatNeg = computeYAxisScale(listOf(-100, -100))
        assertEquals(-110, flatNeg.minY)
        assertEquals(-90, flatNeg.maxY)
        assertEquals(listOf(-110, -105, -100, -95, -90), flatNeg.ticks)

        // Single value
        val singleValue = computeYAxisScale(listOf(42))
        assertTrue(singleValue.minY < 42)
        assertTrue(singleValue.maxY > 42)
        assertTrue(42 in singleValue.ticks)
        assertStrictlyIncreasing(singleValue.ticks)

        // Tight non-flat spans: ticks are deduplicated and strictly increasing
        val span1 = computeYAxisScale(listOf(10, 11))
        assertEquals(listOf(10, 11), span1.ticks)

        val span2 = computeYAxisScale(listOf(10, 12))
        assertEquals(listOf(10, 11, 12), span2.ticks)

        val span3 = computeYAxisScale(listOf(10, 13))
        assertEquals(listOf(10, 11, 12, 13), span3.ticks)
    }

    @Test
    fun computeYAxisScale_expandsForPrimaryGoalValuesAndHandlesFlatEdgeCases() {
        // Unreached primary goal in Total mode expands maxY without forcing 0
        val totalScale = computeYAxisScale(
            values = listOf(1200, 1205, 1210),
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1200, totalScale.minY)
        assertEquals(1250, totalScale.maxY)
        assertStrictlyIncreasing(totalScale.ticks)

        // Unreached primary goal in Added bar mode expands maxY
        val deltaScale = computeYAxisScale(
            values = listOf(0, 5, 20),
            primaryGoalValues = listOf(50)
        )
        assertEquals(0, deltaScale.minY)
        assertEquals(50, deltaScale.maxY)
        assertStrictlyIncreasing(deltaScale.ticks)

        // Surpassed primary goal below window min expands minY so it stays visible
        val belowMinScale = computeYAxisScale(
            values = listOf(100, 110, 120),
            primaryGoalValues = listOf(50)
        )
        assertEquals(50, belowMinScale.minY)
        assertEquals(120, belowMinScale.maxY)
        assertStrictlyIncreasing(belowMinScale.ticks)

        // Flat all-zero window + primary goal -> cleanly 0..50
        val flatZeroWithGoal = computeYAxisScale(
            values = listOf(0, 0, 0),
            primaryGoalValues = listOf(50)
        )
        assertEquals(0, flatZeroWithGoal.minY)
        assertEquals(50, flatZeroWithGoal.maxY)
        assertStrictlyIncreasing(flatZeroWithGoal.ticks)

        // Flat non-zero opening baseline (no taps yet today) + Daily primary target -> 1200..1250
        val flatBaselineWithGoal = computeYAxisScale(
            values = listOf(1200, 1200, 1200),
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1200, flatBaselineWithGoal.minY)
        assertEquals(1250, flatBaselineWithGoal.maxY)
        assertStrictlyIncreasing(flatBaselineWithGoal.ticks)

        // Flat window exactly equal to primary goal -> symmetric padding around 1250
        val flatEqualToGoal = computeYAxisScale(
            values = listOf(1250, 1250),
            primaryGoalValues = listOf(1250)
        )
        assertEquals(1125, flatEqualToGoal.minY)
        assertEquals(1375, flatEqualToGoal.maxY)
        assertTrue(1250 in flatEqualToGoal.ticks)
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
