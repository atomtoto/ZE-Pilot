package com.atom.zepilot.model

import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.core.SignalIds
import com.atom.zepilot.core.VehicleVariant
import java.time.Instant
import java.util.Locale

/** The battery values read just now as a plain text, for a workshop or a buyer. */
class BatteryReport(
    private val values: ValueCatalog,
    private val layouts: Layouts,
    private val variant: VehicleVariant,
    private val formatter: Formatter,
    private val words: Words,
) {
    /** The texts of the app that the report needs. */
    data class Words(
        val title: String,
        val demo: String,
        val adapter: String,
        val layout: String,
        val calculated: String,
        val evidence: Map<EvidenceLevel?, String>,
    )

    /** [signals] gives the present value of a signal, or null. The [vin] is there only if the owner wants it. */
    fun text(
        date: Instant,
        appVersion: String,
        adapter: String,
        layoutName: String,
        vin: String?,
        isDemo: Boolean,
        signals: (String) -> Double?,
    ): String {
        val header = listOfNotNull(
            words.title,
            "ZE Pilot $appVersion",
            formatter.dateAndTime(date),
            if (isDemo) "${variant.name} (${words.demo})" else variant.name,
            pair(words.adapter, adapter),
            pair(words.layout, layoutName),
            vin,
        )
        val lines = values.of(ValueCategory.BATTERY).filterNot { it.isArray }.mapNotNull { info ->
            signals(info.id)?.let { line(info, it) }
        }
        val cells = (1..variant.cells).mapNotNull { number ->
            // Always with a point, so that a spreadsheet reads them in any language.
            signals("${SignalIds.CELL}.$number")?.let { "$number,${"%.3f".format(Locale.ROOT, it)}" }
        }
        val table = if (cells.isEmpty()) cells else listOf("cell,voltage_V") + cells
        return listOf(header, lines, table).filter { it.isNotEmpty() }
            .joinToString("\n\n", postfix = "\n") { it.joinToString("\n") }
    }

    private fun line(info: ValueInfo, value: Double): String {
        val shown = info.stateName(value, layouts)?.let(formatter::text)
            ?: formatter.quantity(value, info.unit, info.decimals(layouts)).text
        val reliability = if (info.isCalculated) words.calculated else words.evidence.getValue(info.evidence(variant, layouts))
        return "${pair(formatter.text(info.name), shown)} [$reliability]"
    }

    private fun pair(name: String, value: String) = name + formatter.colon + value
}
