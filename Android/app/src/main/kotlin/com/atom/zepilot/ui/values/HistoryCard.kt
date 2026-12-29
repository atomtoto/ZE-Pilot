package com.atom.zepilot.ui.values

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.SignalKind
import com.atom.zepilot.model.Sample
import com.atom.zepilot.model.SignalStore
import com.atom.zepilot.model.ValueInfo
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.ChartPoint
import com.atom.zepilot.ui.components.ChartScale
import com.atom.zepilot.ui.components.ChartSeries
import com.atom.zepilot.ui.components.LineChart
import com.atom.zepilot.ui.components.name
import com.atom.zepilot.ui.theme.tabular
import java.time.Instant
import kotlin.math.pow

/** The numbers of the last ten minutes. */
@Composable
internal fun HistoryCard(info: ValueInfo, id: String) {
    if (info.kind != SignalKind.NUMBER) return
    val app = LocalApp.current
    val formatter = LocalFormatter.current
    val store = app.signals[id]
    val history = store.history
    val decimals = info.decimals(app.layouts)
    // In the unit shown, so that the lines of the chart fall on round numbers.
    val series = remember(history, formatter) { series(history) { formatter.convert(it, info.unit) } }
    var moment by remember(id) { mutableStateOf<Double?>(null) }
    CardColumn(padding = 16.dp, spacing = 8.dp) {
        Text(
            stringResource(R.string.value_last_minutes),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        val lowest = series.lowest
        val highest = series.highest
        if (!series.isDrawable || lowest == null || highest == null) {
            Text(
                stringResource(R.string.value_collecting),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
            return@CardColumn
        }
        fun text(value: Double) = formatter.converted(value, info.unit, decimals).text
        val extremes = stringResource(R.string.value_lowest) + formatter.colon + text(lowest.y) + "\n" +
            stringResource(R.string.value_highest) + formatter.colon + text(highest.y)
        val end = history.last().date.seconds
        val start = maxOf(history.first().date.seconds, end - SignalStore.HISTORY.seconds)
        val cursor = moment?.let { series.nearest(it, within = 30.0) }
        Text(
            if (cursor == null) extremes else "${formatter.time(cursor.date)}\n${text(cursor.y)}",
            style = MaterialTheme.typography.bodyMedium.tabular(),
        )
        LineChart(
            series = series,
            start = start,
            end = end,
            scale = ChartScale.around(lowest.y, highest.y, smallestStep = 10.0.pow(-decimals)),
            label = { formatter.number(it, decimals) },
            startLabel = "−" + formatter.duration(end - start),
            endLabel = if (store.isFresh) stringResource(R.string.value_now) else formatter.time(history.last().date),
            cursor = cursor,
            onCursor = { moment = it },
            description = "${name(info, id)}. $extremes",
        )
    }
}

private fun series(history: List<Sample>, convert: (Double) -> Double): ChartSeries =
    ChartSeries.of(history.map { ChartPoint(it.date.seconds, convert(it.value)) }) { index ->
        // The number before was already too old: nobody knows what happened in between.
        history[index].date > history[index - 1].end
    }

private val Instant.seconds: Double get() = toEpochMilli() / 1000.0
private val ChartPoint.date: Instant get() = Instant.ofEpochMilli((x * 1000).toLong())
