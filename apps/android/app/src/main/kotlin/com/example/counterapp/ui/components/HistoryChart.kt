package com.example.counterapp.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class ChartMode(val label: String) {
    DELTA("Added"),
    CUMULATIVE("Total")
}

data class ChartBucketPoint(
    val label: String,
    val delta: Int,
    val cumulative: Int
)

data class ChartGoalLine(
    val label: String,
    val value: Int,
    val color: Color,
    val isPrimary: Boolean = false
)

data class ChartYAxisScale(
    val minY: Int,
    val maxY: Int,
    val ticks: List<Int>
)

/**
 * Computes window-scoped Y-axis bounds anchored to a mode-specific baseline:
 * - [ChartMode.DELTA] ("Added"): anchors at `0`, extending below `0` only if negative deltas exist.
 * - [ChartMode.CUMULATIVE] ("Total"): anchors at [openingCount] (the counter value at the end of
 *   the preceding period), extending lower only if negative edits dip below [openingCount].
 *
 * Bounds are expanded to include any [primaryGoalValues] so the matching timescale goal line is
 * always visible even before the user reaches it. Non-primary longer-timescale goals are
 * intentionally excluded here and clipped by [filterVisibleGoalLines].
 *
 * - When `rawMin < rawMax`, keeps `minY == rawMin` and `maxY == rawMax`.
 * - When `rawMin == rawMax` (flat or empty window), keeps `minY == rawMin` (never dipping below
 *   the anchor) and pads upward (`rawMax + pad`, guarded against [Int.MAX_VALUE] overflow) so
 *   `maxY > minY` and coordinate mapping never divides by zero.
 */
internal fun computeYAxisScale(
    values: List<Int>,
    mode: ChartMode,
    openingCount: Int = 0,
    primaryGoalValues: List<Int> = emptyList()
): ChartYAxisScale {
    val anchorMin = when (mode) {
        ChartMode.DELTA -> 0
        ChartMode.CUMULATIVE -> openingCount
    }

    var rawMin = anchorMin
    var rawMax = anchorMin
    for (v in values) {
        if (v < rawMin) rawMin = v
        if (v > rawMax) rawMax = v
    }
    for (goalValue in primaryGoalValues) {
        if (goalValue < rawMin) rawMin = goalValue
        if (goalValue > rawMax) rawMax = goalValue
    }

    val minY: Int
    val maxY: Int
    if (rawMin < rawMax) {
        minY = rawMin
        maxY = rawMax
    } else {
        val pad = if (rawMax == 0) {
            4L
        } else {
            maxOf(1L, abs(rawMax.toLong()) / 10L)
        }
        val paddedMax = (rawMax.toLong() + pad).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        if (paddedMax > rawMin) {
            minY = rawMin
            maxY = paddedMax
        } else {
            minY = (rawMin.toLong() - 1L).coerceAtLeast(Int.MIN_VALUE.toLong()).toInt()
            maxY = rawMax
        }
    }

    val ticks = buildYAxisTicks(minY, maxY)
    return ChartYAxisScale(minY = minY, maxY = maxY, ticks = ticks)
}

private fun buildYAxisTicks(minY: Int, maxY: Int): List<Int> {
    if (minY >= maxY) return listOf(minY)
    val span = maxY.toLong() - minY.toLong()
    if (span <= 4L) {
        return (minY..maxY).toList()
    }
    val intervals = 4
    val result = LinkedHashSet<Int>(intervals + 1)
    result.add(minY)
    for (i in 1 until intervals) {
        val tick = (minY.toLong() + (span.toDouble() * i / intervals).roundToLong())
            .coerceIn(minY.toLong(), maxY.toLong())
            .toInt()
        result.add(tick)
    }
    result.add(maxY)
    return result.toList()
}

/**
 * Returns only goal lines whose values fall within `[scale.minY, scale.maxY]`.
 * Out-of-range goals are clipped without altering the window-scoped Y-axis bounds.
 */
fun filterVisibleGoalLines(
    goalLines: List<ChartGoalLine>,
    scale: ChartYAxisScale
): List<ChartGoalLine> = goalLines.filter { it.value in scale.minY..scale.maxY }

/**
 * Selects up to `maxLabels` evenly spaced X-axis indices within `0 until pointCount`,
 * always including the first and last points when `pointCount >= 2` and `maxLabels >= 2`.
 */
fun computeXAxisLabelIndices(pointCount: Int, maxLabels: Int): Set<Int> {
    if (pointCount <= 0 || maxLabels <= 0) return emptySet()
    if (pointCount == 1 || maxLabels == 1) return setOf(0)
    if (pointCount <= maxLabels) return (0 until pointCount).toSet()

    val indices = LinkedHashSet<Int>(maxLabels)
    val lastIndex = pointCount - 1
    val intervals = maxLabels - 1
    for (i in 0 until maxLabels) {
        val idx = ((i.toDouble() * lastIndex) / intervals)
            .roundToInt()
            .coerceIn(0, lastIndex)
        indices.add(idx)
    }
    return indices
}

/**
 * Resolves vertical top positions for right-edge goal label pills so close goal values
 * do not overlap, while keeping all pills clamped within `[minTop, maxBottom]`.
 */
fun computeNonOverlappingPillTops(
    desiredTops: List<Float>,
    pillHeights: List<Float>,
    minTop: Float,
    maxBottom: Float,
    minGap: Float
): List<Float> {
    if (desiredTops.isEmpty()) return emptyList()
    val count = desiredTops.size
    val resolved = FloatArray(count)
    val sortedIndices = desiredTops.indices.sortedBy { desiredTops[it] }

    // Forward pass: place top-to-bottom and nudge colliding lower pills downward
    for (pos in sortedIndices.indices) {
        val idx = sortedIndices[pos]
        val height = pillHeights[idx]
        val maxTop = (maxBottom - height).coerceAtLeast(minTop)
        var top = desiredTops[idx].coerceIn(minTop, maxTop)
        if (pos > 0) {
            val prevIdx = sortedIndices[pos - 1]
            val minAllowed = resolved[prevIdx] + pillHeights[prevIdx] + minGap
            if (top < minAllowed) {
                top = minAllowed.coerceAtMost(maxTop)
            }
        }
        resolved[idx] = top
    }

    // Backward pass: if lower pills were clamped at maxBottom, nudge upper pills upward
    for (pos in sortedIndices.size - 2 downTo 0) {
        val idx = sortedIndices[pos]
        val nextIdx = sortedIndices[pos + 1]
        val maxAllowed = resolved[nextIdx] - minGap - pillHeights[idx]
        if (resolved[idx] > maxAllowed) {
            resolved[idx] = maxAllowed.coerceAtLeast(minTop)
        }
    }

    return resolved.toList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HistoryChart(
    points: List<ChartBucketPoint>,
    mode: ChartMode,
    modifier: Modifier = Modifier,
    openingCount: Int = 0,
    goalLines: List<ChartGoalLine> = emptyList()
) {
    if (points.isEmpty()) {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "No data for this period",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val numberFormat = remember { NumberFormat.getIntegerInstance() }
    val values = remember(points, mode) {
        when (mode) {
            ChartMode.DELTA -> points.map { it.delta }
            ChartMode.CUMULATIVE -> points.map { it.cumulative }
        }
    }
    val primaryGoalValues = remember(goalLines) {
        goalLines.filter { it.isPrimary }.map { it.value }
    }
    val scale = remember(values, mode, openingCount, primaryGoalValues) {
        computeYAxisScale(
            values = values,
            mode = mode,
            openingCount = openingCount,
            primaryGoalValues = primaryGoalValues
        )
    }
    val visibleGoals = remember(goalLines, scale) { filterVisibleGoalLines(goalLines, scale) }

    val textMeasurer = rememberTextMeasurer()
    val colorScheme = MaterialTheme.colorScheme
    val barPositiveColor = colorScheme.primary
    val barNegativeColor = colorScheme.error
    val lineColor = colorScheme.primary
    val areaTopColor = colorScheme.primary.copy(alpha = 0.22f)
    val areaBottomColor = colorScheme.primary.copy(alpha = 0.02f)
    val gridColor = colorScheme.outlineVariant.copy(alpha = 0.6f)
    val baselineColor = colorScheme.outline
    val axisLabelColor = colorScheme.onSurfaceVariant
    val surfaceColor = colorScheme.surface

    val axisTextStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        color = axisLabelColor
    )
    val goalBadgeStyle = MaterialTheme.typography.labelSmall.copy(
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium
    )

    Column(modifier = modifier) {
        if (visibleGoals.isNotEmpty()) {
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                visibleGoals.forEach { goal ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(10.dp)
                                .height(2.dp)
                                .background(goal.color, RoundedCornerShape(1.dp))
                        )
                        Text(
                            text = "${goal.label}: ${numberFormat.format(goal.value)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = goal.color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val tickLayouts = scale.ticks.map { tick ->
                tick to textMeasurer.measure(
                    text = numberFormat.format(tick),
                    style = axisTextStyle,
                    maxLines = 1
                )
            }
            val maxYLabelWidth = tickLayouts.maxOfOrNull { it.second.size.width }?.toFloat() ?: 0f
            val maxYLabelHeight = tickLayouts.maxOfOrNull { it.second.size.height }?.toFloat() ?: 0f

            val sampleXLayout = textMeasurer.measure(
                text = points.maxByOrNull { it.label.length }?.label ?: "00/00",
                style = axisTextStyle,
                maxLines = 1
            )
            val maxXLabelWidth = sampleXLayout.size.width.toFloat().coerceAtLeast(1f)
            val xLabelHeight = sampleXLayout.size.height.toFloat()

            val yLabelGap = 8.dp.toPx()
            val plotLeft = maxYLabelWidth + yLabelGap
            val rightPadding = 8.dp.toPx()
            val topPadding = maxOf(8.dp.toPx(), maxYLabelHeight / 2f + 2.dp.toPx())
            val bottomPadding = xLabelHeight + 8.dp.toPx()

            val plotWidth = (size.width - plotLeft - rightPadding).coerceAtLeast(1f)
            val plotHeight = (size.height - topPadding - bottomPadding).coerceAtLeast(1f)
            val plotRight = plotLeft + plotWidth
            val plotTop = topPadding
            val plotBottom = plotTop + plotHeight

            val ySpan = (scale.maxY.toLong() - scale.minY.toLong()).coerceAtLeast(1L).toFloat()
            fun yForValue(value: Int): Float {
                val fraction = ((value.toLong() - scale.minY.toLong()).toFloat() / ySpan)
                    .coerceIn(0f, 1f)
                return plotBottom - fraction * plotHeight
            }

            fun xForIndex(index: Int): Float {
                if (points.size <= 1) {
                    return plotLeft + plotWidth / 2f
                }
                return when (mode) {
                    ChartMode.DELTA -> {
                        val slotWidth = plotWidth / points.size.toFloat()
                        plotLeft + (index + 0.5f) * slotWidth
                    }
                    ChartMode.CUMULATIVE -> {
                        plotLeft + (index.toFloat() / (points.size - 1).toFloat()) * plotWidth
                    }
                }
            }

            // 1. Horizontal gridlines & right-aligned Y-axis labels
            val gridStrokeWidth = 1.dp.toPx()
            tickLayouts.forEach { (tick, layout) ->
                val y = yForValue(tick)
                drawLine(
                    color = gridColor,
                    start = Offset(plotLeft, y),
                    end = Offset(plotRight, y),
                    strokeWidth = gridStrokeWidth
                )
                val labelX = (plotLeft - yLabelGap - layout.size.width).coerceAtLeast(0f)
                val labelY = (y - layout.size.height / 2f)
                    .coerceIn(0f, (size.height - layout.size.height).coerceAtLeast(0f))
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(labelX, labelY)
                )
            }

            // 2. Baseline (explicit y = 0 when in range, or bottom/top axis in delta mode)
            val zeroInRange = 0 in scale.minY..scale.maxY
            val baselineStrokeWidth = 1.25.dp.toPx()
            if (zeroInRange) {
                val zeroY = yForValue(0)
                drawLine(
                    color = baselineColor,
                    start = Offset(plotLeft, zeroY),
                    end = Offset(plotRight, zeroY),
                    strokeWidth = baselineStrokeWidth
                )
            } else if (mode == ChartMode.DELTA) {
                val axisY = if (scale.minY > 0) plotBottom else plotTop
                drawLine(
                    color = baselineColor,
                    start = Offset(plotLeft, axisY),
                    end = Offset(plotRight, axisY),
                    strokeWidth = baselineStrokeWidth
                )
            }

            // 3. Primary data series
            when (mode) {
                ChartMode.DELTA -> {
                    val slotWidth = plotWidth / points.size.toFloat()
                    val maxAllowedWidth = (slotWidth - minOf(2.dp.toPx(), slotWidth * 0.25f))
                        .coerceAtLeast(2.dp.toPx())
                    val barWidth = (slotWidth * 0.65f)
                        .coerceIn(2.dp.toPx(), 32.dp.toPx())
                        .coerceAtMost(maxAllowedWidth)
                    val cornerRadius = minOf(4.dp.toPx(), barWidth / 2f)
                    val minVisibleHeight = 2.dp.toPx()

                    val baselineY = when {
                        zeroInRange -> yForValue(0)
                        scale.minY > 0 -> plotBottom
                        else -> plotTop
                    }

                    points.forEachIndexed { index, point ->
                        val delta = point.delta
                        if (zeroInRange && delta == 0) {
                            return@forEachIndexed
                        }

                        val centerX = xForIndex(index)
                        val left = centerX - barWidth / 2f
                        val right = centerX + barWidth / 2f
                        val valueY = yForValue(delta)

                        if (delta >= 0) {
                            val rawHeight = (baselineY - valueY).coerceAtLeast(0f)
                            val height = maxOf(rawHeight, minVisibleHeight)
                            val top = (baselineY - height).coerceAtLeast(plotTop)
                            val r = minOf(cornerRadius, (baselineY - top) / 2f)
                            val path = Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        rect = Rect(left, top, right, baselineY),
                                        topLeft = CornerRadius(r, r),
                                        topRight = CornerRadius(r, r),
                                        bottomLeft = CornerRadius.Zero,
                                        bottomRight = CornerRadius.Zero
                                    )
                                )
                            }
                            drawPath(path = path, color = barPositiveColor)
                        } else {
                            val rawHeight = (valueY - baselineY).coerceAtLeast(0f)
                            val height = maxOf(rawHeight, minVisibleHeight)
                            val bottom = (baselineY + height).coerceAtMost(plotBottom)
                            val r = minOf(cornerRadius, (bottom - baselineY) / 2f)
                            val path = Path().apply {
                                addRoundRect(
                                    RoundRect(
                                        rect = Rect(left, baselineY, right, bottom),
                                        topLeft = CornerRadius.Zero,
                                        topRight = CornerRadius.Zero,
                                        bottomLeft = CornerRadius(r, r),
                                        bottomRight = CornerRadius(r, r)
                                    )
                                )
                            }
                            drawPath(path = path, color = barNegativeColor)
                        }
                    }
                }

                ChartMode.CUMULATIVE -> {
                    val offsets = points.mapIndexed { index, point ->
                        Offset(xForIndex(index), yForValue(point.cumulative))
                    }

                    if (offsets.size >= 2) {
                        val linePath = Path().apply {
                            moveTo(offsets.first().x, offsets.first().y)
                            for (i in 1 until offsets.size) {
                                lineTo(offsets[i].x, offsets[i].y)
                            }
                        }

                        val areaPath = Path().apply {
                            moveTo(offsets.first().x, plotBottom)
                            for (offset in offsets) {
                                lineTo(offset.x, offset.y)
                            }
                            lineTo(offsets.last().x, plotBottom)
                            close()
                        }

                        drawPath(
                            path = areaPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(areaTopColor, areaBottomColor),
                                startY = plotTop,
                                endY = plotBottom
                            )
                        )

                        drawPath(
                            path = linePath,
                            color = lineColor,
                            style = Stroke(
                                width = 2.5.dp.toPx(),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }

                    if (offsets.size <= 16) {
                        val haloRadius = 4.5.dp.toPx()
                        val dotRadius = 3.dp.toPx()
                        offsets.forEach { pointOffset ->
                            drawCircle(
                                color = surfaceColor,
                                radius = haloRadius,
                                center = pointOffset
                            )
                            drawCircle(
                                color = lineColor,
                                radius = dotRadius,
                                center = pointOffset
                            )
                        }
                    }
                }
            }

            // 4. Visible goal reference lines (dashed line + collision-avoiding right-edge label pills)
            if (visibleGoals.isNotEmpty()) {
                val dashEffect = PathEffect.dashPathEffect(
                    intervals = floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                    phase = 0f
                )
                val goalStrokeWidth = 1.5.dp.toPx()
                val pillPadH = 4.dp.toPx()
                val pillPadV = 2.dp.toPx()
                val pillRadius = 4.dp.toPx()
                val pillMinGap = 2.dp.toPx()

                val preparedPills = visibleGoals.map { goal ->
                    val goalY = yForValue(goal.value)
                    drawLine(
                        color = goal.color,
                        start = Offset(plotLeft, goalY),
                        end = Offset(plotRight, goalY),
                        strokeWidth = goalStrokeWidth,
                        pathEffect = dashEffect
                    )
                    val badgeText = goal.label.ifBlank { numberFormat.format(goal.value) }
                    val badgeLayout = textMeasurer.measure(
                        text = badgeText,
                        style = goalBadgeStyle.copy(color = goal.color),
                        maxLines = 1
                    )
                    val pillWidth = badgeLayout.size.width + pillPadH * 2f
                    val pillHeight = badgeLayout.size.height + pillPadV * 2f
                    val desiredTop = (goalY - pillHeight / 2f)
                        .coerceIn(plotTop, (plotBottom - pillHeight).coerceAtLeast(plotTop))
                    Triple(badgeLayout, Size(pillWidth, pillHeight), desiredTop)
                }

                val placedTops = computeNonOverlappingPillTops(
                    desiredTops = preparedPills.map { it.third },
                    pillHeights = preparedPills.map { it.second.height },
                    minTop = plotTop,
                    maxBottom = plotBottom,
                    minGap = pillMinGap
                )

                preparedPills.forEachIndexed { index, (badgeLayout, pillSize, _) ->
                    val pillLeft = (plotRight - pillSize.width - 2.dp.toPx()).coerceAtLeast(plotLeft)
                    val pillTop = placedTops[index]

                    drawRoundRect(
                        color = surfaceColor.copy(alpha = 0.9f),
                        topLeft = Offset(pillLeft, pillTop),
                        size = pillSize,
                        cornerRadius = CornerRadius(pillRadius, pillRadius)
                    )
                    drawText(
                        textLayoutResult = badgeLayout,
                        topLeft = Offset(pillLeft + pillPadH, pillTop + pillPadV)
                    )
                }
            }

            // 5. Thinned X-axis labels
            val minLabelStep = maxXLabelWidth + 10.dp.toPx()
            val maxLabels = (plotWidth / minLabelStep).toInt().coerceIn(2, 7)
            val visibleIndices = computeXAxisLabelIndices(points.size, maxLabels)
            val xLabelTop = plotBottom + 6.dp.toPx()

            visibleIndices.forEach { index ->
                val layout = textMeasurer.measure(
                    text = points[index].label,
                    style = axisTextStyle,
                    maxLines = 1
                )
                val centerX = xForIndex(index)
                val maxLeft = (size.width - layout.size.width).coerceAtLeast(plotLeft)
                val drawX = (centerX - layout.size.width / 2f).coerceIn(plotLeft, maxLeft)
                drawText(
                    textLayoutResult = layout,
                    topLeft = Offset(drawX, xLabelTop)
                )
            }
        }
    }
}
