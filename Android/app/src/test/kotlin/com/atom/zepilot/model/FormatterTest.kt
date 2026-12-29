package com.atom.zepilot.model

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class FormatterTest {
    private val utc = ZoneId.of("UTC")
    private val english = Formatter(Locale.US, zone = utc)
    private val french = Formatter(Locale.FRANCE, zone = utc)

    /** Written with ordinary spaces here, so that a test can be read. */
    private fun plain(text: String) = text.replace('\u00A0', ' ').replace('\u202F', ' ')

    @Test
    fun writesNumbersInTheOwnersLanguage() {
        assertEquals("12,345.7", english.number(12345.678, 1))
        assertEquals("12 345,7", plain(french.number(12345.678, 1)))
        assertEquals("0.0", english.number(-0.04, 1))
        assertEquals("-0.1", english.number(-0.06, 1))
        assertEquals("+3", english.signed(3.0, 0))
        assertEquals("-3", english.signed(-3.0, 0))
        assertEquals("0", english.signed(0.4, 0))
    }

    @Test
    fun keepsANumberAndItsUnitTogether() {
        assertEquals("3.952\u00A0V", english.quantity(3.952, "V", 3).text)
        assertEquals("72%", english.quantity(72.0, "%").text)
        assertEquals("72\u00A0%", french.quantity(72.0, "%").text)
        assertEquals("3", english.quantity(3.0, null).text)
    }

    @Test
    fun namesTheUnitsThatHaveATranslation() {
        assertEquals("3,000 rpm", plain(english.quantity(3000.0, "rpm").text))
        assertEquals("3 000 tr/min", plain(french.quantity(3000.0, "rpm").text))
        assertEquals("1 month", plain(english.quantity(1.0, "months").text))
        assertEquals("7 months", plain(english.quantity(7.0, "months").text))
        assertEquals("1 mois", plain(french.quantity(1.0, "months").text))
        assertEquals("15.2 kWh/100 km", plain(english.quantity(15.2, "kWh/100 km", 1).text))
    }

    @Test
    fun convertsToTheUnitsOfTheSettings() {
        val formatter = Formatter(Locale.UK, DistanceUnit.MILES, TemperatureUnit.FAHRENHEIT, utc)
        assertEquals("100 mi", plain(formatter.quantity(160.9344, "km").text))
        assertEquals("50 mph", plain(formatter.quantity(80.4672, "km/h").text))
        assertEquals("16.1 kWh/100 mi", plain(formatter.quantity(10.0, "kWh/100 km", 1).text))
        assertEquals("68 °F", plain(formatter.quantity(20.0, "°C").text))
        assertEquals("the others stay", "400 V", plain(formatter.quantity(400.0, "V").text))
    }

    @Test
    fun writesTheConvertedNumbersOfACurveLikeTheOthers() {
        val formatter = Formatter(Locale.UK, DistanceUnit.MILES, zone = utc)
        assertEquals("50 mph", plain(formatter.converted(formatter.convert(80.4672, "km/h"), "km/h").text))
        assertEquals("71.9%", formatter.converted(71.9, "%", 1).text)
        assertEquals("71,9 %", plain(french.converted(71.9, "%", 1).text))
    }

    @Test
    fun namesFilesInTheOrderOfTime() {
        assertEquals("2026-12-29T173845", french.fileDate(Instant.parse("2026-12-29T17:38:45Z")))
    }

    @Test
    fun writesDurations() {
        assertEquals("2 h 05 min", plain(english.quantity(125.0, "min").text))
        assertEquals("45 min", plain(english.quantity(45.0, "min").text))
        assertEquals("0 min", plain(english.duration(0.0)))
        assertEquals("45 s", plain(english.duration(45.0)))
        assertEquals("1 h 00 min", plain(french.duration(3600.0)))
        assertEquals("0:07", english.stopwatch(7))
        assertEquals("1:02:03", english.stopwatch(3723))
    }

    /** The texts of the app are then in English: numbers must not be in a third language. */
    @Test
    fun speaksEnglishToTheOthers() {
        val german = Formatter(Locale.GERMANY, zone = utc)
        assertEquals("1,234.5", german.number(1234.5, 1))
        assertEquals("72%", german.quantity(72.0, "%").text)
    }

    @Test
    fun writesDates() {
        val date = Instant.parse("2026-03-05T14:07:09Z")
        assertEquals("5 mars 2026", french.dateAndTime(date).take(11))
        assertEquals("14:07:09", french.time(date))
        assertEquals("2:07:09 PM", plain(english.time(date)))
    }
}
