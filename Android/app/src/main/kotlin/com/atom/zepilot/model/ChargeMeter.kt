package com.atom.zepilot.model

import com.atom.zepilot.core.Reading
import java.time.Instant

/**
 * Energy put into the battery by the charger since the connection, from the battery power.
 *
 * Only what was measured counts: over a longer gap than a reading stays valid, nobody knows.
 */
internal class ChargeMeter {
    private class Point(val date: Instant, val end: Instant, val power: Double)

    private var last: Point? = null

    /** kWh, null until two readings of a charge follow each other. */
    var energy: Double? = null
        private set

    /** [power] is the calculated battery power, negative while the battery fills. */
    fun add(power: Reading, isCharging: Boolean, now: Instant) {
        val value = power.value
        if (!isCharging || value == null || !power.isFresh(now)) {
            last = null
            return
        }
        last?.let {
            if (now > it.date && now <= it.end) {
                val hours = (now.toEpochMilli() - it.date.toEpochMilli()) / 3_600_000.0
                energy = (energy ?: 0.0) - (it.power + value) / 2 * hours
            }
        }
        last = Point(now, now.plusMillis(power.freshFor.inWholeMilliseconds), value)
    }
}
