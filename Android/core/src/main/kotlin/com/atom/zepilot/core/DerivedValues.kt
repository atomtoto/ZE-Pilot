package com.atom.zepilot.core

import java.time.Instant

/** A value the app calculates, described like a signal so that both are shown the same way. */
data class DerivedSignal(val id: String, val name: LocalizedText, val unit: String?, val decimals: Int)

/** Values calculated from fresh readings only, and only as fresh as the oldest of them. */
object DerivedValues {
    const val POWER = "derived.power"
    const val CELL_MIN = "derived.cell.min"
    const val CELL_MAX = "derived.cell.max"
    const val CELL_AVERAGE = "derived.cell.average"
    const val CELL_DELTA = "derived.cell.delta"
    const val CELL_MIN_INDEX = "derived.cell.minIndex"
    const val CELL_MAX_INDEX = "derived.cell.maxIndex"
    const val CELL_SUM = "derived.cell.sum"
    const val CELL_COUNT = "derived.cell.count"

    val signals: List<DerivedSignal> = listOf(
        DerivedSignal(POWER, LocalizedText("Battery power", "Puissance de la batterie"), "kW", 1),
        DerivedSignal(CELL_MIN, LocalizedText("Lowest cell", "Cellule la plus basse"), "V", 3),
        DerivedSignal(CELL_MAX, LocalizedText("Highest cell", "Cellule la plus haute"), "V", 3),
        DerivedSignal(CELL_AVERAGE, LocalizedText("Average cell", "Moyenne des cellules"), "V", 3),
        DerivedSignal(CELL_DELTA, LocalizedText("Difference between cells", "Écart entre les cellules"), "V", 3),
        DerivedSignal(CELL_MIN_INDEX, LocalizedText("Lowest cell number", "Numéro de la cellule la plus basse"), null, 0),
        DerivedSignal(CELL_MAX_INDEX, LocalizedText("Highest cell number", "Numéro de la cellule la plus haute"), null, 0),
        DerivedSignal(CELL_SUM, LocalizedText("Sum of the cells", "Somme des cellules"), "V", 1),
        DerivedSignal(CELL_COUNT, LocalizedText("Cells read", "Cellules lues"), null, 0),
    )

    fun signal(id: String): DerivedSignal? = signals.firstOrNull { it.id == id }

    /** Signals needed to calculate the derived value [id]. Empty for anything else. */
    internal fun inputs(id: String): List<String> = when (signal(id)?.id) {
        null -> emptyList()
        POWER -> listOf(SignalIds.BATTERY_VOLTAGE, SignalIds.BATTERY_CURRENT)
        else -> listOf(SignalIds.CELL)
    }

    /** What can be calculated at [now] from the latest [readings], keyed by signal id. */
    fun calculate(readings: Map<String, Reading>, variant: VehicleVariant, now: Instant): List<Reading> =
        listOfNotNull(power(readings, now)) + cells(readings, variant.cells, now)

    /** Positive when the van uses energy, negative when braking or charging fills the battery. */
    private fun power(readings: Map<String, Reading>, now: Instant): Reading? {
        val voltage = readings.fresh(SignalIds.BATTERY_VOLTAGE, now) ?: return null
        val current = readings.fresh(SignalIds.BATTERY_CURRENT, now) ?: return null
        val volts = voltage.value ?: return null
        val amperes = current.value ?: return null
        return derived(POWER, -volts * amperes / 1000, listOf(voltage, current))
    }

    /** The extremes mean something only when no cell is missing. */
    private fun cells(readings: Map<String, Reading>, expected: Int, now: Instant): List<Reading> {
        val cells = (1..expected).mapNotNull { number ->
            val reading = readings.fresh("${SignalIds.CELL}.$number", now)
            reading?.value?.let { Cell(number, it, reading) }
        }
        if (cells.isEmpty()) return emptyList()
        val inputs = cells.map { it.reading }
        val count = derived(CELL_COUNT, cells.size.toDouble(), inputs)
        if (cells.size < expected) return listOf(count)
        val lowest = cells.minBy { it.volts }
        val highest = cells.maxBy { it.volts }
        val sum = cells.sumOf { it.volts }
        return listOf(
            derived(CELL_MIN, lowest.volts, inputs),
            derived(CELL_MAX, highest.volts, inputs),
            derived(CELL_AVERAGE, sum / cells.size, inputs),
            derived(CELL_DELTA, highest.volts - lowest.volts, inputs),
            derived(CELL_MIN_INDEX, lowest.number.toDouble(), inputs),
            derived(CELL_MAX_INDEX, highest.number.toDouble(), inputs),
            derived(CELL_SUM, sum, inputs),
            count,
        )
    }

    private class Cell(val number: Int, val volts: Double, val reading: Reading)

    private fun Map<String, Reading>.fresh(id: String, now: Instant): Reading? = this[id]?.takeIf { it.isFresh(now) }

    /** Dated from its oldest input, and stale as soon as one of them is. */
    private fun derived(id: String, value: Double, inputs: List<Reading>): Reading {
        val date = inputs.minOf { it.date }
        val expiry = inputs.minOf { it.date + it.freshFor }
        return Reading(id, value = value, date = date, freshFor = date.durationUntil(expiry))
    }
}
