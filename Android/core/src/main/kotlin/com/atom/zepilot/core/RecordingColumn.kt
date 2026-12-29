package com.atom.zepilot.core

import java.time.Instant

/** A column of a recording: a signal or a derived value, with the unit written in the header. */
data class RecordingColumn(val signalId: String, val unit: String?) {
    internal val title: String get() = if (unit == null) signalId else "$signalId ($unit)"

    internal companion object {
        /** Recorded after the values that are always read, when they happen to be known. */
        private val EXTRAS = listOf(
            DerivedValues.POWER, DerivedValues.CELL_MIN, DerivedValues.CELL_MAX,
            "charge.mainsPower", "motor.torque", "motor.statorTemperature", "lbc.soc",
        )

        private val TITLE = Regex("(\\S+)(?: \\((.*)\\))?")

        fun all(definition: VehicleDefinition): List<RecordingColumn> {
            val always = definition.requests.filter { it.demand == Demand.ALWAYS }
                .flatMap { it.signals }
                .filter { it.kind == SignalKind.NUMBER && !it.isArray }
                .map { it.id }
            return (always + EXTRAS).distinct().map { id ->
                RecordingColumn(id, DerivedValues.signal(id)?.unit ?: definition.signal(id)?.unit)
            }
        }

        fun parse(title: String): RecordingColumn? = TITLE.matchEntire(title)?.let { match ->
            RecordingColumn(match.groupValues[1], match.groupValues[2].ifEmpty { null })
        }
    }
}

/** One second of a recording. A value that was not fresh at that moment is absent. */
data class RecordingRow(val date: Instant, val elapsed: Double, val values: Map<String, Double>)
