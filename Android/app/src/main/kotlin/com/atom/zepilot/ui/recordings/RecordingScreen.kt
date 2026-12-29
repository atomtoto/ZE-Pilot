package com.atom.zepilot.ui.recordings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.Recording
import com.atom.zepilot.core.RecordingMetadata
import com.atom.zepilot.core.RecordingRow
import com.atom.zepilot.core.RecordingSummary
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.model.Formatter
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.ChartPoint
import com.atom.zepilot.ui.components.ChartScale
import com.atom.zepilot.ui.components.ChartSeries
import com.atom.zepilot.ui.components.DemoBadge
import com.atom.zepilot.ui.components.DetailScreen
import com.atom.zepilot.ui.components.FigureRow
import com.atom.zepilot.ui.components.LineChart
import com.atom.zepilot.ui.components.Message
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.shareCsv
import com.atom.zepilot.ui.theme.tabular
import kotlin.math.pow
import kotlinx.coroutines.launch

/** Null while loading: a long recording takes a moment. */
private class Loaded(val recording: Recording?)

/** A recording, to look at again and to share. */
@Composable
fun RecordingScreen(id: String, onBack: () -> Unit) {
    val recorder = LocalApp.current.recorder
    val formatter = LocalFormatter.current
    // The list changes with the name.
    val listed = recorder.recordings?.firstOrNull { it.id == id }
    val loaded by produceState<Loaded?>(null, id) { value = Loaded(recorder.load(id)) }
    var moment by remember(id) { mutableStateOf<Double?>(null) }
    val recording = loaded?.recording
    val metadata = listed ?: recording?.metadata
    DetailScreen(
        title = metadata?.let { title(it, formatter) }.orEmpty(),
        onBack = onBack,
        actions = {
            if (metadata != null) {
                ShareButton(id, "ZE Pilot ${formatter.fileDate(metadata.start)}.csv")
                RecordingMenu(metadata, recorder, onDeleted = onBack)
            }
        },
    ) {
        when {
            loaded == null -> item { CircularProgressIndicator() }
            recording == null -> item {
                Message(R.drawable.ic_error, stringResource(R.string.rec_unreadable))
            }
            else -> {
                item(key = "summary") { SummaryCard(metadata ?: recording.metadata) }
                val rows = recording.table.rows
                if (rows.all { it.values.isEmpty() }) {
                    item(key = "noData") { Message(R.drawable.ic_monitoring, stringResource(R.string.rec_no_data)) }
                }
                for (curve in CURVES) {
                    item(key = curve.signalId) { CurveCard(curve, rows, moment) { moment = it } }
                }
            }
        }
    }
}

@Composable
private fun ShareButton(id: String, fileName: String) {
    val recorder = LocalApp.current.recorder
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    IconButton({ scope.launch { context.shareCsv(recorder.file(id), fileName) } }) {
        Icon(painterResource(R.drawable.ic_share), stringResource(R.string.rec_share))
    }
}

/** Shorter, the consumption would be the one of the first metres. */
private const val SHORTEST_DISTANCE = 1.0

/** What the calculated speed leaves when the van did not move. */
private const val STANDSTILL = 0.05

@Composable
private fun SummaryCard(metadata: RecordingMetadata) {
    val formatter = LocalFormatter.current
    val summary = metadata.summary
    val used = summary.energyUsed
    val recovered = summary.energyRecovered
    val distance = summary.distance
    // Standing still, energy only comes from the charger.
    val isCharge = recovered != null && recovered > (used ?: 0.0) && (distance ?: 0.0) < STANDSTILL
    val consumption = if (used != null && distance != null && distance >= SHORTEST_DISTANCE) {
        (used - (recovered ?: 0.0)) / distance * 100
    } else {
        null
    }
    val figures = listOf(
        R.string.rec_duration to formatter.duration(summary.duration),
        R.string.rec_distance to distance?.let { formatter.quantity(it, "km", 1).text },
        R.string.rec_soc to socChange(summary, formatter),
        R.string.rec_used to used?.let { formatter.quantity(it, "kWh", 2).text },
        (if (isCharge) R.string.rec_added else R.string.rec_recovered) to recovered?.let { formatter.quantity(it, "kWh", 2).text },
        R.string.rec_consumption to consumption?.let { formatter.quantity(it, "kWh/100 km", 1).text },
        R.string.rec_max_power to summary.maxPower?.let { formatter.quantity(it, "kW", 1).text },
        R.string.rec_max_speed to summary.maxSpeed?.let { formatter.quantity(it, "km/h").text },
        R.string.rec_temperature to temperatures(summary, formatter),
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Bottom) {
            SectionTitle(stringResource(R.string.rec_summary))
            if (metadata.isDemo) DemoBadge()
        }
        // Without a name, the date is already the title.
        if (metadata.name != null) Note(formatter.dateAndTime(metadata.start))
        CardColumn {
            for ((name, value) in figures) if (value != null) FigureRow(stringResource(name), value)
        }
        Note(stringResource(R.string.rec_calculated))
    }
}

private fun temperatures(summary: RecordingSummary, formatter: Formatter): String? {
    val lowest = summary.minBatteryTemperature ?: return null
    val highest = summary.maxBatteryTemperature ?: return null
    val low = formatter.quantity(lowest, "°C").text
    val high = formatter.quantity(highest, "°C").text
    return if (low == high) low else "$low – $high"
}

/** A value drawn from the recording. */
private class Curve(val signalId: String, val title: Int, val unit: String, val decimals: Int)

private val CURVES = listOf(
    Curve(SignalIds.BATTERY_SOC, R.string.rec_soc, "%", 1),
    Curve(DerivedValues.POWER, R.string.rec_power, "kW", 1),
    Curve(SignalIds.SPEED, R.string.rec_speed, "km/h", 0),
    Curve(SignalIds.BATTERY_TEMPERATURE, R.string.rec_temperature, "°C", 0),
)

/** Every curve has the same time axis, and a finger on one shows the same moment on all. */
@Composable
private fun CurveCard(curve: Curve, rows: List<RecordingRow>, moment: Double?, onMoment: (Double?) -> Unit) {
    val formatter = LocalFormatter.current
    val series = remember(rows, curve, formatter) { series(rows, curve, formatter) }
    val lowest = series.lowest
    val highest = series.highest
    if (!series.isDrawable || lowest == null || highest == null) return
    fun text(value: Double) = formatter.converted(value, curve.unit, curve.decimals).text
    val extremes = stringResource(R.string.value_lowest) + formatter.colon + text(lowest.y) + ", " +
        stringResource(R.string.value_highest) + formatter.colon + text(highest.y)
    val cursor = moment?.let { series.nearest(it, within = 5.0) }
    val name = stringResource(curve.title)
    CardColumn(padding = 16.dp, spacing = 8.dp) {
        Text(name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        Text(
            if (cursor == null) extremes else "${formatter.stopwatch(cursor.x.toLong())}${formatter.colon}${text(cursor.y)}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium.tabular(),
        )
        LineChart(
            series = series,
            start = 0.0,
            end = rows.last().elapsed,
            scale = ChartScale.around(lowest.y, highest.y, smallestStep = 10.0.pow(-curve.decimals)),
            label = { formatter.number(it, curve.decimals) },
            startLabel = formatter.stopwatch(0),
            endLabel = formatter.stopwatch(rows.last().elapsed.toLong()),
            cursor = cursor,
            onCursor = onMoment,
            description = "$name. $extremes",
        )
    }
}

/** Over a longer gap than this, in seconds, nobody knows what happened. */
private const val LONGEST_GAP = 5.0

private fun series(rows: List<RecordingRow>, curve: Curve, formatter: Formatter): ChartSeries {
    val points = rows.mapNotNull { row ->
        row.values[curve.signalId]?.let { ChartPoint(row.elapsed, formatter.convert(it, curve.unit)) }
    }
    return ChartSeries.of(points) { points[it].x - points[it - 1].x > LONGEST_GAP }
}
