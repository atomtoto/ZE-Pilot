package com.atom.zepilot.model

import com.atom.zepilot.core.Language
import com.atom.zepilot.core.LocalizedText
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** A number as shown, with its unit apart so that a tile can write it smaller. */
data class Quantity(val number: String, val unit: String? = null, val separator: String = NO_BREAK_SPACE) {
    val text: String get() = if (unit == null) number else number + separator + unit

    override fun toString(): String = text
}

/** The space that keeps a number and its unit on one line. */
const val NO_BREAK_SPACE = "\u00A0"

/** Writes numbers, units, durations and dates for the owner: language, and the units of the settings. */
class Formatter(
    locale: Locale,
    private val distanceUnit: DistanceUnit = DistanceUnit.KILOMETRES,
    private val temperatureUnit: TemperatureUnit = TemperatureUnit.CELSIUS,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    val language: Language = Language.of(locale.language)

    /** The app speaks English to those whose language it does not have: numbers follow. */
    private val locale: Locale = if (locale.language in setOf("en", "fr")) locale else Locale.ENGLISH

    fun text(text: LocalizedText): String = text.text(language)

    // Numbers

    fun number(value: Double, decimals: Int = 0): String {
        val format = NumberFormat.getNumberInstance(locale)
        format.minimumFractionDigits = decimals
        format.maximumFractionDigits = decimals
        // Without this, -0.02 becomes "-0".
        val isZero = (abs(value) * 10.0.pow(decimals)).roundToLong() == 0L
        return format.format(if (isZero) 0.0 else value)
    }

    fun number(value: Long): String = NumberFormat.getIntegerInstance(locale).format(value)

    /** With its sign, for a difference. */
    fun signed(value: Double, decimals: Int): String {
        val text = number(value, decimals)
        return if (value > 0 && text != number(0.0, decimals)) "+$text" else text
    }

    /** [unit] is a unit of the definition. Distances and temperatures follow the settings. */
    fun quantity(value: Double, unit: String?, decimals: Int = 0): Quantity =
        if (unit == "min") Quantity(duration(value * 60)) else converted(convert(value, unit), unit, decimals)

    /** For a number of a chart, which [convert] has already put in the unit of the settings. */
    fun converted(value: Double, unit: String?, decimals: Int = 0): Quantity {
        val shown = number(value, decimals)
        return when (unit) {
            null -> Quantity(shown)
            "%" -> if (isPercentSpaced) Quantity(shown, "%") else Quantity(shown, "%", separator = "")
            else -> Quantity(shown, unitName(unit, shown))
        }
    }

    /** The number in the unit of the settings, for a chart. */
    fun convert(value: Double, unit: String?): Double = when (unit) {
        "km", "km/h" -> if (isMiles) value / KILOMETRES_PER_MILE else value
        "kWh/100 km" -> if (isMiles) value * KILOMETRES_PER_MILE else value
        "°C" -> if (temperatureUnit == TemperatureUnit.FAHRENHEIT) value * 9 / 5 + 32 else value
        else -> value
    }

    /** The unit as shown. [number] is only needed for the units that have a plural. */
    fun unitName(unit: String, number: String = ""): String = when (unit) {
        "km" -> if (isMiles) "mi" else unit
        "km/h" -> if (isMiles) "mph" else unit
        "kWh/100 km" -> "kWh/100$NO_BREAK_SPACE" + if (isMiles) "mi" else "km"
        "°C" -> if (temperatureUnit == TemperatureUnit.FAHRENHEIT) "°F" else unit
        "rpm" -> if (language == Language.FRENCH) "tr/min" else unit
        "months" -> if (language == Language.FRENCH) "mois" else if (number == "1") "month" else unit
        else -> unit
    }

    private val isMiles: Boolean get() = distanceUnit == DistanceUnit.MILES
    private val isPercentSpaced: Boolean get() = language == Language.FRENCH

    // Time

    /** `2 h 05 min`, or `12 min`, or `45 s` under a minute. */
    fun duration(seconds: Double): String {
        val whole = seconds.roundToLong()
        val minutes = whole / 60
        return when {
            whole < 60 -> "$whole${NO_BREAK_SPACE}s".takeIf { whole > 0 } ?: "0${NO_BREAK_SPACE}min"
            minutes < 60 -> "$minutes${NO_BREAK_SPACE}min"
            else -> "${number(minutes / 60)}${NO_BREAK_SPACE}h$NO_BREAK_SPACE${twoDigits(minutes % 60)}${NO_BREAK_SPACE}min"
        }
    }

    /** A running clock: `4:05`, or `1:04:05`. */
    fun stopwatch(seconds: Long): String {
        val rest = twoDigits(seconds % 60)
        val minutes = seconds / 60
        return if (minutes < 60) "$minutes:$rest" else "${minutes / 60}:${twoDigits(minutes % 60)}:$rest"
    }

    private fun twoDigits(value: Long): String = value.toString().padStart(2, '0')

    fun time(date: Instant): String = format(date, DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM))

    fun dateAndTime(date: Instant): String =
        format(date, DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))

    /** For the name of a file, in the order of time and without signs that some systems refuse. */
    fun fileDate(date: Instant): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HHmmss", Locale.ROOT).withZone(zone).format(date)

    private fun format(date: Instant, formatter: DateTimeFormatter): String =
        formatter.withLocale(locale).withZone(zone).format(date)

    /** The space French puts before a colon, and none in English. */
    val colon: String get() = if (language == Language.FRENCH) "$NO_BREAK_SPACE: " else ": "

    private companion object {
        const val KILOMETRES_PER_MILE = 1.609344
    }
}
