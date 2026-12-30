package com.atom.zepilot.ui.battery

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.atom.zepilot.R
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.ReadingStatus
import com.atom.zepilot.core.RequestDefinition
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.core.distinctValues
import com.atom.zepilot.model.AppModel
import com.atom.zepilot.model.Cells
import com.atom.zepilot.model.ChargeLog
import com.atom.zepilot.model.ValueCatalog
import com.atom.zepilot.model.ValueCategory
import com.atom.zepilot.model.ValueIds
import com.atom.zepilot.model.ValueInfo
import com.atom.zepilot.ui.LocalApp
import com.atom.zepilot.ui.LocalFormatter
import com.atom.zepilot.ui.components.CardColumn
import com.atom.zepilot.ui.components.Demand
import com.atom.zepilot.ui.components.FactRow
import com.atom.zepilot.ui.components.InfoRow
import com.atom.zepilot.ui.components.NO_VALUE
import com.atom.zepilot.ui.components.Note
import com.atom.zepilot.ui.components.RowDivider
import com.atom.zepilot.ui.components.SectionTitle
import com.atom.zepilot.ui.components.Shown
import com.atom.zepilot.ui.components.TabScreen
import com.atom.zepilot.ui.components.TileGrid
import com.atom.zepilot.ui.components.ValueRow
import com.atom.zepilot.ui.components.ValueTile
import com.atom.zepilot.ui.components.name
import com.atom.zepilot.ui.components.quantity
import com.atom.zepilot.ui.components.shown
import com.atom.zepilot.ui.textOf
import com.atom.zepilot.ui.theme.tabular

private val TILES = mapOf(
    SignalIds.BATTERY_SOC to R.drawable.ic_battery_full,
    ValueIds.HEALTH to R.drawable.ic_health_and_safety,
    ValueIds.ENERGY to R.drawable.ic_bolt,
    DerivedValues.POWER to R.drawable.ic_speed,
)
private val SUMMARY = listOf(
    SignalIds.BATTERY_VOLTAGE, SignalIds.BATTERY_CURRENT,
    ValueIds.INSULATION, ValueIds.INSULATION_RESISTANCE, ValueIds.CONTACTORS,
)
private val TEMPERATURES = listOf(
    SignalIds.BATTERY_TEMPERATURE, ValueIds.WARMEST, ValueIds.MODULE_MIN, ValueIds.MODULE_MEAN, ValueIds.MODULE_MAX,
)

/** All the values of the battery, shown here or not: the report lists them. */
internal fun batteryDemand(values: ValueCatalog): Set<String> =
    values.of(ValueCategory.BATTERY).map { it.id }.toSet() + ValueIds.BATTERY_LIMITS + ValueIds.BATTERY_COUNTERS + ChargeLog.IDS

@Composable
fun BatteryScreen(onConnection: () -> Unit, onValue: (String) -> Unit) {
    val app = LocalApp.current
    var isReporting by rememberSaveable { mutableStateOf(false) }
    Demand(remember(app.values) { batteryDemand(app.values) })
    TabScreen(
        title = stringResource(R.string.tab_battery),
        onConnection = onConnection,
        actions = {
            if (app.isLive) {
                IconButton({ isReporting = true }) {
                    Icon(painterResource(R.drawable.ic_share), stringResource(R.string.battery_report))
                }
            }
        },
    ) {
        section(R.string.battery_summary) {
            TileGrid(TILES.keys.mapNotNull { app.values[it] }, Modifier.padding(bottom = 4.dp)) { info, modifier ->
                ValueTile(info, TILES.getValue(info.id), modifier) { onValue(info.id) }
            }
            Rows(SUMMARY, onValue) { BatteryType() }
        }
        section(R.string.battery_cells) { CellsCard(app, onValue) }
        section(R.string.battery_temperatures) { Temperatures(onValue) }
        section(R.string.battery_limits) { Rows(ValueIds.BATTERY_LIMITS, onValue) }
        section(R.string.battery_counters) { Rows(ValueIds.BATTERY_COUNTERS, onValue) }
        section(R.string.battery_history) { LastCharges() }
    }
    if (isReporting) BatteryReportSheet { isReporting = false }
}

private fun LazyListScope.section(title: Int, content: @Composable () -> Unit) {
    item(key = title) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionTitle(stringResource(title))
            content()
        }
    }
}

/**
 * What this van cannot give is left out: the list of all values says why. A value two computers
 * agree on appears once.
 */
@Composable
private fun Rows(ids: List<String>, onValue: (String) -> Unit, header: @Composable () -> Unit = {}) {
    val app = LocalApp.current
    val values = ids.mapNotNull { app.values[it] }.filter {
        it.isProvided(app.layouts) && app.signals[it.id].reading?.status != ReadingStatus.UNSUPPORTED
    }
    val distinct = app.definition.distinctValues(values.map { it.id }) { app.signals[it].value }
    CardColumn {
        header()
        for (info in values.filter { it.id in distinct.ids }) {
            val computer = if (info.id in distinct.differing) computerName(info) else null
            ValueRow(info, detail = computer) { onValue(info.id) }
        }
    }
}

@Composable
private fun computerName(info: ValueInfo): String? {
    val app = LocalApp.current
    val request = info.origins(app.layouts).firstOrNull()?.source as? RequestDefinition ?: return null
    return app.definition.ecu(request.ecu)?.let { textOf(it.name) }
}

/** The version of the battery computer. Until it is known, the values that depend on it are missing. */
@Composable
private fun BatteryType() {
    val app = LocalApp.current
    if (ValueIds.BATTERY_ECU !in app.layouts) return
    val layout = app.definition.ecu(ValueIds.BATTERY_ECU)?.layout(app.layouts[ValueIds.BATTERY_ECU])
    FactRow(
        stringResource(R.string.battery_layout),
        layout?.let { textOf(it.name) } ?: stringResource(R.string.battery_layout_unknown),
    )
}

@Composable
private fun CellsCard(app: AppModel, onValue: (String) -> Unit) {
    val formatter = LocalFormatter.current
    val cells = Cells.read(app.variant.cells) { app.signals[it].value }
    var selected by rememberSaveable { mutableStateOf<Int?>(null) }
    if (cells.voltages.isEmpty()) {
        CardColumn(padding = 16.dp) {
            Text(stringResource(R.string.battery_cells_waiting), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    CardColumn(padding = 16.dp, spacing = 12.dp) {
        val extremes = extremes(cells)
        if (extremes.isNotEmpty()) {
            TileGrid(extremes, tileWidth = 140.dp) { (name, value), modifier -> Fact(name, value, modifier) }
        }
        Text(
            stringResource(R.string.battery_cell_map),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        val count = stringResource(R.string.battery_cells_count, cells.voltages.size, cells.total)
        val chosen = selected?.takeIf { it in cells.voltages }
        Text(
            if (chosen == null) count else describe(cells, chosen),
            style = MaterialTheme.typography.bodyMedium.tabular(),
        )
        CellMap(
            cells, chosen, onSelect = { selected = it },
            description = (listOf(count) + extremes.map { (name, value) -> "$name${formatter.colon}$value" }).joinToString(". "),
        )
        if (cells.average != null) {
            CellLegend(cells)
            CellBars(cells, chosen) { selected = it }
        }
        Note(stringResource(R.string.battery_cell_order), inset = 0.dp)
    }
    CardColumn {
        app.values[SignalIds.CELL]?.let { ValueRow(it) { onValue(it.id) } }
    }
}

/** Nothing until every cell is known. The arrows are those of the map. */
@Composable
private fun extremes(cells: Cells): List<Pair<String, String>> {
    val average = cells.average ?: return emptyList()
    val lowest = cells.lowest ?: return emptyList()
    val highest = cells.highest ?: return emptyList()
    val spread = shown(DerivedValues.CELL_DELTA)
    return listOf(
        stringResource(R.string.battery_spread) to spread.text,
        stringResource(R.string.battery_average) to LocalFormatter.current.quantity(average, "V", decimals = 3).text,
        "${stringResource(R.string.battery_lowest_cell)} ▼" to "${stringResource(R.string.battery_cell_n, lowest)}, ${volts(cells, lowest)}",
        "${stringResource(R.string.battery_highest_cell)} ▲" to "${stringResource(R.string.battery_cell_n, highest)}, ${volts(cells, highest)}",
    )
}

@Composable
private fun volts(cells: Cells, cell: Int): String =
    cells.voltages[cell]?.let { LocalFormatter.current.quantity(it, "V", decimals = 3).text } ?: NO_VALUE

/** The number of a cell, its voltage, and its distance to the average. */
@Composable
private fun describe(cells: Cells, cell: Int): String {
    val deviation = cells.deviation(cell)?.let {
        val millivolts = "${LocalFormatter.current.signed(it * 1000, 0)}\u00A0mV"
        stringResource(R.string.battery_cell_deviation, millivolts)
    }
    return listOfNotNull(stringResource(R.string.battery_cell_n, cell), volts(cells, cell), deviation).joinToString(", ")
}

@Composable
private fun Fact(name: String, value: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) { }) {
        Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium.tabular())
    }
}

@Composable
private fun Temperatures(onValue: (String) -> Unit) {
    val app = LocalApp.current
    val sensors = app.values[ValueIds.MODULE]
    val known = sensors?.elementIds(app.layouts).orEmpty().filter { app.signals[it].isFresh }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Rows(TEMPERATURES, onValue)
        if (sensors != null && known.isNotEmpty()) {
            CardColumn(onClick = { onValue(sensors.id) }, padding = 16.dp, spacing = 12.dp) {
                Text(textOf(sensors.name), style = MaterialTheme.typography.titleSmall)
                TileGrid(known, tileWidth = 88.dp) { id, modifier -> Fact(name(sensors, id), shown(sensors, id).text, modifier) }
            }
        }
    }
}

/** The charges the van remembers, the newest first. */
@Composable
private fun LastCharges() {
    val app = LocalApp.current
    val charges = ChargeLog.read { app.signals[it].value }
    if (charges.isEmpty()) {
        val oldest = "${ChargeLog.ODOMETER}.1"
        val isEmpty = app.signals[oldest].reading?.status == ReadingStatus.INVALID
        val reason = (shown(oldest) as? Shown.Missing)?.reason
        CardColumn(padding = 16.dp) {
            Text(
                stringResource(if (isEmpty || reason == null) R.string.battery_history_empty else reason),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    CardColumn {
        charges.forEachIndexed { index, charge ->
            if (index > 0) RowDivider()
            ChargeRow(charge)
        }
    }
    // The distances come from this counter, not from the one on the dashboard.
    app.values[ValueIds.MOTOR_ODOMETER]?.let { counter ->
        counter.note(app.layouts)?.let { Note("${textOf(counter.name)}${LocalFormatter.current.colon}${textOf(it)}") }
    }
}

@Composable
private fun ChargeRow(charge: ChargeLog.Charge) {
    val formatter = LocalFormatter.current
    val app = LocalApp.current

    @Composable
    fun text(id: String, value: Double?): String? = value?.let { quantity(app.values[id] ?: return null, it).text }
    val title = listOfNotNull(text(ChargeLog.SOC, charge.soc), text(ChargeLog.TYPE, charge.type))
    val lines = listOfNotNull(
        text(ChargeLog.END, charge.end),
        text(ChargeLog.DURATION, charge.duration)?.let { stringResource(R.string.battery_history_duration, it) },
        text(ChargeLog.TEMPERATURE, charge.temperature)?.let {
            "${stringResource(R.string.set_temperature)}${formatter.colon}$it"
        },
        charge.distance?.let { stringResource(R.string.battery_history_since, formatter.quantity(it, "km").text) },
    )
    InfoRow(title.joinToString(", "), icon = R.drawable.ic_history, supporting = lines.joinToString("\n"))
}
