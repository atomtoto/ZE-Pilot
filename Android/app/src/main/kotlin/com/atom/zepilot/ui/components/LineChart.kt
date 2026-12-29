package com.atom.zepilot.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular

/**
 * One value over time, from [start] to [end]. A finger on it chooses the moment [cursor]: the screen
 * writes what it was, above the chart where the finger does not hide it.
 */
@Composable
fun LineChart(
    series: ChartSeries,
    start: Double,
    end: Double,
    scale: ChartScale,
    label: (Double) -> String,
    startLabel: String,
    endLabel: String,
    cursor: ChartPoint?,
    onCursor: (Double?) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
    height: Dp = 160.dp,
) {
    val measurer = rememberTextMeasurer()
    val text = MaterialTheme.typography.labelSmall.tabular().copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val line = MaterialTheme.appColors.line
    val grid = MaterialTheme.colorScheme.outlineVariant
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val density = LocalDensity.current
    val labels = remember(scale, label, text, density) { scale.ticks.map { measurer.measure(label(it), text) } }
    val gutter = (labels.maxOfOrNull { it.size.width } ?: 0) + with(density) { 8.dp.toPx() }
    val drawn = remember(series, start, end) { series.thinned(start, end, SLICES) }

    // The gestures live longer than the numbers under them.
    val currentCursor by rememberUpdatedState(cursor)
    val currentOnCursor by rememberUpdatedState(onCursor)
    val moment by rememberUpdatedState { x: Float, width: Int ->
        start + (end - start) * ((x - gutter) / (width - gutter)).coerceIn(0f, 1f)
    }
    val lineHeight = with(density) { text.lineHeight.toDp() }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height + lineHeight * 1.5f)
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                detectTapGestures { currentOnCursor(if (currentCursor == null) moment(it.x, size.width) else null) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ -> currentOnCursor(moment(change.position.x, size.width)) }
            },
    ) {
        val plot = Plot(gutter, text.lineHeight.toPx() / 2, size.width, size.height - text.lineHeight.toPx() * 1.5f, start, end, scale)
        scale.ticks.forEachIndexed { index, tick ->
            val y = plot.y(tick)
            drawLine(grid, Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx())
            val label = labels[index]
            drawText(label, topLeft = Offset(plot.left - 8.dp.toPx() - label.size.width, y - label.size.height / 2))
        }
        drawTimes(measurer, text, startLabel, endLabel, plot)
        drawSeries(drawn, plot, line)
        if (cursor != null) drawCursor(cursor, plot, line, ink)
    }
}

/** Where the numbers fall on the canvas. */
private class Plot(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    private val start: Double,
    private val end: Double,
    private val scale: ChartScale,
) {
    fun x(value: Double): Float =
        if (end <= start) left else left + ((value - start) / (end - start)).toFloat() * (right - left)

    fun y(value: Double): Float =
        bottom - ((value - scale.bottom) / (scale.top - scale.bottom)).toFloat() * (bottom - top)

    fun offset(point: ChartPoint) = Offset(x(point.x), y(point.y))
}

private fun DrawScope.drawTimes(measurer: TextMeasurer, style: TextStyle, start: String, end: String, plot: Plot) {
    val top = size.height - style.lineHeight.toPx()
    drawText(measurer.measure(start, style), topLeft = Offset(plot.left, top))
    val last = measurer.measure(end, style)
    drawText(last, topLeft = Offset(plot.right - last.size.width, top))
}

private fun DrawScope.drawSeries(series: ChartSeries, plot: Plot, color: Color) {
    for (run in series.runs) {
        if (run.size == 1) {
            drawCircle(color, 2.dp.toPx(), plot.offset(run.single()))
            continue
        }
        val path = Path()
        run.forEachIndexed { index, point ->
            val (x, y) = plot.offset(point)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

private fun DrawScope.drawCursor(point: ChartPoint, plot: Plot, color: Color, ink: Color) {
    val center = plot.offset(point)
    drawLine(ink, Offset(center.x, plot.top), Offset(center.x, plot.bottom), 1.dp.toPx())
    drawCircle(ink, 7.dp.toPx(), center)
    drawCircle(color, 5.dp.toPx(), center)
}

/** More slices than a phone has room for would draw the same line. */
private const val SLICES = 300
