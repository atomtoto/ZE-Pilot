package com.atom.zepilot.ui.battery

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.model.Cells
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.theme.AppColors
import com.atom.zepilot.ui.theme.appColors
import com.atom.zepilot.ui.theme.tabular
import kotlin.math.abs

/** The color of a cell: how far it is from the average, and on which side. */
private fun AppColors.of(deviation: Double, range: Double): Color =
    lerp(average, if (deviation < 0) below else above, (abs(deviation) / range).toFloat().coerceIn(0f, 1f))

/** Every cell, colored by its distance to the average. A finger on it chooses one. */
@Composable
internal fun CellMap(cells: Cells, selected: Int?, onSelect: (Int) -> Unit, description: String) {
    val colors = MaterialTheme.appColors
    val ink = MaterialTheme.colorScheme.onSurface
    val empty = MaterialTheme.colorScheme.outlineVariant
    val select by rememberUpdatedState(onSelect)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = Cells.columns(cells.total, maxWidth.value, cellWidth = 34f)
        val rows = cells.total / columns
        val cellHeight = (maxWidth / columns * 0.72f).coerceIn(24.dp, 40.dp)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(cellHeight * rows)
                .semantics { contentDescription = description }
                .pointerInput(columns, rows) {
                    detectTapGestures { select(cellAt(it, columns, rows)) }
                }
                .pointerInput(columns, rows) {
                    // Sideways only: up and down still scrolls the screen.
                    detectHorizontalDragGestures { change, _ -> select(cellAt(change.position, columns, rows)) }
                },
        ) {
            val slot = Size(size.width / columns, size.height / rows)
            val gap = 2.dp.toPx()
            for (cell in 1..cells.total) {
                val index = cell - 1
                val corner = Offset(index % columns * slot.width + gap / 2, index / columns * slot.height + gap / 2)
                val tile = Size(slot.width - gap, slot.height - gap)
                val radius = CornerRadius(4.dp.toPx())
                if (cell in cells.voltages) {
                    drawRoundRect(colors.of(cells.deviation(cell) ?: 0.0, cells.range), corner, tile, radius)
                } else {
                    drawRoundRect(empty, corner, tile, radius, Stroke(1.dp.toPx()))
                }
                val center = Offset(corner.x + tile.width / 2, corner.y + tile.height / 2)
                if (cell == cells.lowest) drawArrow(center, isUp = false, colors.onCell)
                if (cell == cells.highest) drawArrow(center, isUp = true, colors.onCell)
                if (cell == selected) drawRoundRect(ink, corner, tile, radius, Stroke(2.dp.toPx()))
            }
        }
    }
}

private fun PointerInputScope.cellAt(position: Offset, columns: Int, rows: Int): Int {
    val column = (position.x / size.width * columns).toInt().coerceIn(0, columns - 1)
    val row = (position.y / size.height * rows).toInt().coerceIn(0, rows - 1)
    return row * columns + column + 1
}

/** Marks the extremes for those who do not see the colors. */
private fun DrawScope.drawArrow(center: Offset, isUp: Boolean, color: Color) {
    val half = 5.dp.toPx()
    val tip = if (isUp) -half else half
    drawPath(
        Path().apply {
            moveTo(center.x, center.y + tip)
            lineTo(center.x - half, center.y - tip * 0.8f)
            lineTo(center.x + half, center.y - tip * 0.8f)
            close()
        },
        color,
    )
}

/** What the colors mean. */
@Composable
internal fun CellLegend(cells: Cells) {
    val formatter = LocalFormatter.current
    val colors = MaterialTheme.appColors
    val range = formatter.quantity(cells.range * 1000, "mV").text
    Column(Modifier.clearAndSetSemantics { }, Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(8.dp)
                .background(Brush.horizontalGradient(listOf(colors.below, colors.average, colors.above)), CircleShape),
        )
        Row(Modifier.fillMaxWidth()) {
            val style = MaterialTheme.typography.labelMedium.tabular()
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Text("−$range", Modifier.weight(1f), color, style = style)
            Text(stringResource(R.string.battery_average), Modifier.weight(1f), color, style = style, textAlign = TextAlign.Center)
            Text("+$range", Modifier.weight(1f), color, style = style, textAlign = TextAlign.End)
        }
    }
}

/** The same distances as bars, in the order of the numbers. */
@Composable
internal fun CellBars(cells: Cells, selected: Int?, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.appColors
    val line = MaterialTheme.colorScheme.outline
    val ink = MaterialTheme.colorScheme.onSurface
    val select by rememberUpdatedState(onSelect)
    val total = cells.total
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(96.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f))
            // The map above says the same.
            .clearAndSetSemantics { }
            .pointerInput(total) { detectTapGestures { select(cellAt(it, total, rows = 1)) } }
            .pointerInput(total) {
                detectHorizontalDragGestures { change, _ -> select(cellAt(change.position, total, rows = 1)) }
            },
    ) {
        val slot = size.width / total
        val gap = minOf(2.dp.toPx(), slot / 3)
        val middle = size.height / 2
        for (cell in 1..total) {
            val deviation = cells.deviation(cell) ?: continue
            val length = (abs(deviation) / cells.range).toFloat() * (middle - 1.dp.toPx())
            val left = (cell - 1) * slot + gap / 2
            val top = if (deviation < 0) middle else middle - length
            val color = if (cell == selected) ink else if (deviation < 0) colors.below else colors.above
            drawRect(color, Offset(left, top), Size(slot - gap, length))
        }
        drawLine(line, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
    }
}
