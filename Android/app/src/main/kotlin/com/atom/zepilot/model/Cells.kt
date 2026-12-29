package com.atom.zepilot.model

import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.SignalIds
import kotlin.math.abs

/** The voltages of the cells read just now, and how they compare. */
class Cells(
    val total: Int,
    /** V, by number. A cell that was not read is absent. */
    val voltages: Map<Int, Double>,
    /** The engine gives these only when every cell was read: the lowest of a few would mislead. */
    val average: Double?,
    val lowest: Int?,
    val highest: Int?,
) {
    /** V, negative below the average. */
    fun deviation(cell: Int): Double? {
        val voltage = voltages[cell] ?: return null
        return average?.let { voltage - it }
    }

    /**
     * The deviation that gets the strongest color. Never under 10 mV: on a healthy battery, the
     * noise of the measurement must not look like a fault.
     */
    val range: Double = maxOf(SMALLEST_RANGE, voltages.keys.maxOfOrNull { abs(deviation(it) ?: 0.0) } ?: 0.0)

    companion object {
        private const val SMALLEST_RANGE = 0.010

        /** [value] gives the present value of a signal, or null. */
        fun read(total: Int, value: (String) -> Double?) = Cells(
            total = total,
            voltages = buildMap {
                for (number in 1..total) value("${SignalIds.CELL}.$number")?.let { put(number, it) }
            },
            average = value(DerivedValues.CELL_AVERAGE),
            lowest = value(DerivedValues.CELL_MIN_INDEX)?.toInt(),
            highest = value(DerivedValues.CELL_MAX_INDEX)?.toInt(),
        )

        /** Columns that leave no hole in the last row, for cells at least [cellWidth] wide. */
        fun columns(total: Int, width: Float, cellWidth: Float): Int =
            (1..total).filter { total % it == 0 && it * cellWidth <= width }.maxOrNull() ?: 1
    }
}
