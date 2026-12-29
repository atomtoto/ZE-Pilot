package com.atom.zepilot.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit

/**
 * Turns the latest readings into CSV, one row per second.
 *
 * Each row goes to [output] at once and whole, so that a crash loses one second at most. Dots,
 * UTC and no locale: the file must open the same everywhere.
 */
class RecordingWriter(
    definition: VehicleDefinition,
    private val variant: VehicleVariant,
    val start: Instant,
    private val output: (String) -> Unit,
) {
    val columns: List<RecordingColumn> = RecordingColumn.all(definition)

    /** The values to ask for while recording: give them to [VehicleMonitor.setDemand]. */
    val demand: Set<String> get() = columns.map { it.signalId }.toSet()

    private val summaryBuilder = RecordingSummaryBuilder()
    private var lastSecond = -1L

    /** Figures so far. */
    val summary: RecordingSummary get() = summaryBuilder.build()

    init {
        output(Csv.line(listOf(TIME, ELAPSED) + columns.map { it.title }))
    }

    /** Writes a row, unless this second already has one. Returns whether it did. */
    fun write(readings: Map<String, Reading>, now: Instant): Boolean {
        val elapsed = start.durationUntil(now)
        val second = (elapsed + EARLINESS).inWholeSeconds
        if (elapsed.isNegative() || second <= lastSecond) return false
        lastSecond = second

        val known = readings + DerivedValues.calculate(readings, variant, now).associateBy { it.signalId }
        val values = columns.mapNotNull { column -> known.freshValue(column.signalId, now)?.let { column.signalId to it } }
            .toMap()
        val elapsedSeconds = elapsed.toDouble(DurationUnit.SECONDS)
        val fields = listOf(now.truncatedTo(ChronoUnit.MILLIS).toString(), number(elapsedSeconds)) +
            columns.map { column -> values[column.signalId]?.let(::number).orEmpty() }
        output(Csv.line(fields))
        summaryBuilder.add(elapsedSeconds, values)
        return true
    }

    /** Six decimals are finer than any signal, and hide the noise of binary fractions. */
    private fun number(value: Double): String {
        val rounded = BigDecimal(value).setScale(DECIMALS, RoundingMode.HALF_EVEN)
        return if (rounded.signum() == 0) "0" else rounded.stripTrailingZeros().toPlainString()
    }

    internal companion object {
        const val TIME = "time_iso8601"
        const val ELAPSED = "elapsed_s"
        private const val DECIMALS = 6

        /** A timer that fires a little before the second must not lose its row. */
        private val EARLINESS = 200.milliseconds
    }
}
