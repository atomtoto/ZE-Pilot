package com.atom.zepilot.core

import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

enum class ReadingStatus {
    VALID,

    /** The van answered "not available", or a value that cannot be right. */
    INVALID,

    /** This van does not have the request. */
    UNSUPPORTED,
}

/** One value received from the van, or calculated from such values. */
data class Reading(
    /** Signal id, with its number for an array element: `cell.12`. */
    val signalId: String,
    val value: Double? = null,
    val text: String? = null,
    val raw: Bytes = Bytes.EMPTY,
    val date: Instant,
    val status: ReadingStatus = ReadingStatus.VALID,
    /** How long after [date] the value may still be shown as current. */
    val freshFor: Duration,
) {
    /** Only a fresh reading may be shown as the current value. */
    fun isFresh(now: Instant): Boolean {
        // A date in the future means that the phone's clock was changed: the age is unknown.
        return status == ReadingStatus.VALID && date.durationUntil(now) in -CLOCK_MARGIN..freshFor
    }

    internal companion object {
        val CLOCK_MARGIN = 1.seconds
        val MINIMUM_FRESHNESS = 5.seconds

        /** A value may miss two updates before it is too old. */
        fun freshness(period: Duration): Duration = maxOf(period * 3, MINIMUM_FRESHNESS)
    }
}

/** Value of a signal if it is fresh, null otherwise. */
fun Map<String, Reading>.freshValue(signalId: String, now: Instant): Double? =
    this[signalId]?.takeIf { it.isFresh(now) }?.value

/** How often the van is asked. The slow rate saves the phone's battery. */
enum class RefreshRate(internal val factor: Int) {
    NORMAL(1),
    SLOW(3),
}
