package com.atom.zepilot.core

import kotlinx.serialization.Serializable

/** Figures of a whole recording. A figure whose signal was never known is null. */
@Serializable
data class RecordingSummary(
    /** Seconds between the first and the last row. */
    val duration: Double = 0.0,
    val startSoc: Double? = null,
    val endSoc: Double? = null,
    /** km, from the speed. */
    val distance: Double? = null,
    /** kWh taken from the battery. */
    val energyUsed: Double? = null,
    /** kWh put back by braking or charging. */
    val energyRecovered: Double? = null,
    val maxPower: Double? = null,
    val minPower: Double? = null,
    val maxSpeed: Double? = null,
    val minBatteryTemperature: Double? = null,
    val maxBatteryTemperature: Double? = null,
)

/** Builds a [RecordingSummary] row by row, the same way while recording and when reading back. */
internal class RecordingSummaryBuilder {
    private var duration = 0.0
    private var firstSoc: Double? = null
    private var lastSoc: Double? = null
    private val speed = Track()
    private val power = Track()
    private val temperature = Track()

    fun add(elapsed: Double, values: Map<String, Double>) {
        duration = elapsed
        values[SignalIds.BATTERY_SOC]?.let {
            firstSoc = firstSoc ?: it
            lastSoc = it
        }
        values[SignalIds.SPEED]?.let { speed.add(elapsed, it) }
        values[DerivedValues.POWER]?.let { power.add(elapsed, it) }
        values[SignalIds.BATTERY_TEMPERATURE]?.let { temperature.add(elapsed, it) }
    }

    fun build() = RecordingSummary(
        duration = duration,
        startSoc = firstSoc,
        endSoc = lastSoc,
        distance = speed.positive?.div(SECONDS_PER_HOUR),
        energyUsed = power.positive?.div(SECONDS_PER_HOUR),
        energyRecovered = power.negative?.div(SECONDS_PER_HOUR),
        maxPower = power.max,
        minPower = power.min,
        maxSpeed = speed.max,
        minBatteryTemperature = temperature.min,
        maxBatteryTemperature = temperature.max,
    )

    /** Extremes and trapezoid integrals of one value, with its two signs kept apart. */
    private class Track {
        private var last: Pair<Double, Double>? = null
        private var isIntegrated = false
        private var positiveArea = 0.0
        private var negativeArea = 0.0

        var min: Double? = null
            private set
        var max: Double? = null
            private set

        /** Null when there is nothing to integrate: "not known" is not zero. */
        val positive: Double? get() = positiveArea.takeIf { isIntegrated }
        val negative: Double? get() = negativeArea.takeIf { isIntegrated }

        fun add(time: Double, value: Double) {
            min = minOf(min ?: value, value)
            max = maxOf(max ?: value, value)
            last?.let { (lastTime, lastValue) ->
                val step = time - lastTime
                // Over a longer gap nobody knows what happened.
                if (step > 0 && step <= LONGEST_GAP) integrate(lastValue, value, step)
            }
            last = time to value
        }

        private fun integrate(from: Double, to: Double, step: Double) {
            isIntegrated = true
            if (from * to >= 0) {
                addArea((from + to) / 2 * step)
            } else {
                val crossing = step * from / (from - to)
                addArea(from / 2 * crossing)
                addArea(to / 2 * (step - crossing))
            }
        }

        private fun addArea(area: Double) {
            if (area >= 0) positiveArea += area else negativeArea -= area
        }
    }

    private companion object {
        const val SECONDS_PER_HOUR = 3600.0
        const val LONGEST_GAP = 5.0
    }
}
