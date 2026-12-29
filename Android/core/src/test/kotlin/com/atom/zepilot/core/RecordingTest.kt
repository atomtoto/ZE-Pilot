package com.atom.zepilot.core

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

class RecordingTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val definition = Protocol.definition
    private val start = Instant.parse("2026-01-01T12:00:00Z")

    private fun readings(now: Instant, vararg values: Pair<String, Double>): Map<String, Reading> =
        values.associate { (id, value) -> id to Reading(id, value = value, date = now, freshFor = 5.seconds) }

    private fun summary(vararg rows: Pair<Double, Map<String, Double>>) =
        RecordingSummaryBuilder().apply { rows.forEach { (elapsed, values) -> add(elapsed, values) } }.build()

    // CSV

    @Test
    fun recordsTheNumbersThatAreAlwaysReadThenTheOthers() {
        val columns = RecordingColumn.all(definition).map { it.signalId }
        assertEquals("battery.soc", columns.first())
        assertEquals(
            listOf(
                "derived.power", "derived.cell.min", "derived.cell.max", "charge.mainsPower",
                "motor.torque", "motor.statorTemperature", "lbc.soc",
            ),
            columns.takeLast(7),
        )
        assertTrue("vehicle.speed" in columns)
        assertFalse("a state is not a number", "vehicle.key" in columns)
        assertFalse("not always read", "battery.soh" in columns)
        assertEquals(columns.distinct(), columns)
        assertEquals("all of them must be asked for", columns.toSet(), RecordingWriter(definition, Protocol.ze33, start) {}.demand)
    }

    @Test
    fun writesTheSameFileWhateverTheLanguageOfThePhone() {
        val initial = Locale.getDefault()
        try {
            for (locale in listOf(Locale.US, Locale.FRANCE, Locale.forLanguageTag("ar-EG"))) {
                Locale.setDefault(locale)
                val text = StringBuilder()
                val writer = RecordingWriter(definition, Protocol.ze33, start, text::append)
                val now = start.plusMillis(1500)
                writer.write(readings(now, "battery.soc" to 69.06, "battery.temperature" to -5.0), now)
                val (header, row) = text.toString().split("\r\n")
                assertTrue(header, header.startsWith("time_iso8601,elapsed_s,battery.soc (%),battery.voltage (V),"))
                assertTrue(row, row.startsWith("2026-01-01T12:00:01.500Z,1.5,69.06,,"))
                assertTrue(row, ",-5," in row)
            }
        } finally {
            Locale.setDefault(initial)
        }
    }

    @Test
    fun writesOneRowPerSecondWithFreshValuesOnly() {
        val text = StringBuilder()
        val writer = RecordingWriter(definition, Protocol.ze33, start, text::append)
        val old = readings(start, "vehicle.speed" to 50.0)
        val written = (0L..10_000L step 250).count { writer.write(old, start.plusMillis(it)) }
        assertEquals(11, written)
        val rows = RecordingReader.parse(text.toString())!!.rows
        assertEquals((0..10).map { it.toDouble() }, rows.map { it.elapsed })
        assertEquals(50.0, rows[5].values["vehicle.speed"]!!, 0.0)
        assertNull(rows[6].values["vehicle.speed"])
    }

    /** A timer that fires a little early must not lose a second. */
    @Test
    fun writesOneRowPerSecondWithAnUnsteadyTimer() {
        val text = StringBuilder()
        val writer = RecordingWriter(definition, Protocol.ze33, start, text::append)
        val written = listOf(0L, 990, 2010, 2400, 2990, 4000).count { offset ->
            val now = start.plusMillis(offset)
            writer.write(readings(now, SignalIds.SPEED to 36.0), now)
        }
        assertEquals("the one at 2.4 s is not a new second", 5, written)
    }

    @Test
    fun quotesOnlyWhatNeedsIt() {
        val fields = listOf("plain", "a,b", "say \"hi\"", "two\r\nlines", "")
        val line = Csv.line(fields)
        assertEquals("plain,\"a,b\",\"say \"\"hi\"\"\",\"two\r\nlines\",\r\n", line)
        assertEquals(listOf(fields), Csv.parse(line))
    }

    @Test
    fun refusesAnotherFile() {
        assertNull(RecordingReader.parse(""))
        assertNull(RecordingReader.parse("name,value\r\n1,2\r\n"))
    }

    // Summary

    @Test
    fun integratesTheTwoSignsOfThePowerApart() {
        val power = DerivedValues.POWER
        val summary = summary(0.0 to mapOf(power to 10.0), 2.0 to mapOf(power to 10.0), 4.0 to mapOf(power to -10.0))
        // 2 s at 10 kW, then 1 s falling to zero and 1 s down to -10 kW.
        assertEquals(25.0 / 3600, summary.energyUsed!!, 1e-12)
        assertEquals(5.0 / 3600, summary.energyRecovered!!, 1e-12)
        assertEquals(10.0, summary.maxPower!!, 0.0)
        assertEquals(-10.0, summary.minPower!!, 0.0)
    }

    @Test
    fun leavesOutLongGaps() {
        val speed = SignalIds.SPEED
        val summary = summary(0.0 to mapOf(speed to 36.0), 5.0 to mapOf(speed to 36.0), 11.0 to mapOf(speed to 36.0))
        assertEquals(0.05, summary.distance!!, 1e-12)
        assertEquals(11.0, summary.duration, 0.0)
        assertNull(summary.energyUsed)
        assertEquals(RecordingSummary(), summary())
    }

    /** Nothing was measured between them: that is not zero. */
    @Test
    fun integratesNothingFromLonelyValues() {
        val single = summary(0.0 to mapOf(SignalIds.SPEED to 36.0, DerivedValues.POWER to 5.0))
        assertNull(single.distance)
        assertNull(single.energyUsed)
        assertNull(single.energyRecovered)
        val apart = summary(0.0 to mapOf(SignalIds.SPEED to 36.0), 60.0 to mapOf(SignalIds.SPEED to 36.0))
        assertNull(apart.distance)
        assertEquals(36.0, apart.maxSpeed!!, 0.0)
    }

    @Test
    fun matchesTheSimulatedDrive() {
        val builder = RecordingSummaryBuilder()
        for (second in 0..600) {
            val values = SimulatedValues.at(second.toDouble(), SimulatedScenario.DRIVING, Protocol.ze33).numbers
            val power = -values.getValue(SignalIds.BATTERY_VOLTAGE) * values.getValue(SignalIds.BATTERY_CURRENT) / 1000
            builder.add(second.toDouble(), values + (DerivedValues.POWER to power))
        }
        val summary = builder.build()
        val end = SimulatedValues.at(600.0, SimulatedScenario.DRIVING, Protocol.ze33).numbers
        assertEquals(end.getValue("vehicle.odometer") - 48213, summary.distance!!, 0.01)
        assertEquals(72.0, summary.startSoc!!, 0.0)
        assertEquals(64.0, summary.endSoc!!, 1e-9)
        assertTrue(summary.energyRecovered!! > 0 && summary.energyUsed!! > summary.energyRecovered)
        assertTrue(summary.maxSpeed!! in 60.0..81.0)
    }

    // Store

    private fun store() = RecordingStore(folder.root, definition)

    private suspend fun record(store: RecordingStore, seconds: Int): ActiveRecording {
        val recording = store.start(Protocol.ze22, isDemo = true, start)
        for (second in 0..seconds) {
            val now = start.plusSeconds(second.toLong())
            recording.record(readings(now, SignalIds.SPEED to 36.0, SignalIds.BATTERY_SOC to 80.0 - second), now)
        }
        return recording
    }

    @Test
    fun keepsRenamesAndDeletesRecordings() = runTest {
        val store = store()
        assertEquals(emptyList<RecordingMetadata>(), store.list())
        val recording = record(store, seconds = 10)
        assertEquals("a recording in progress is not listed", emptyList<RecordingMetadata>(), store.list())
        val metadata = recording.finish()!!
        assertEquals(10.0, metadata.duration, 0.0)
        assertEquals(0.1, metadata.summary.distance!!, 1e-9)
        assertEquals(70.0, metadata.summary.endSoc!!, 0.0)
        assertEquals("ze22" to true, metadata.variantId to metadata.isDemo)

        val reopened = store()
        assertEquals(listOf(metadata), reopened.list())
        assertEquals(11, reopened.load(metadata.id)!!.table.rows.size)
        assertEquals("To work", reopened.rename(metadata.id, "  To work ")?.name)
        assertEquals("To work", store().list().single().name)
        assertNull(reopened.rename(metadata.id, " ")!!.name)
        reopened.delete(metadata.id)
        assertEquals(emptyList<RecordingMetadata>(), reopened.list())
        assertNull(reopened.load(metadata.id))
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test
    fun aRecordingDeletedMeanwhileDoesNotComeBack() = runTest {
        val store = store()
        val recording = record(store, seconds = 3)
        store.delete(recording.id)
        assertNull(recording.finish())
        assertEquals(emptyList<RecordingMetadata>(), store.list())
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test
    fun recoversARecordingCutShort() = runTest {
        val recording = record(store(), seconds = 10)
        // The app was killed while writing the last row.
        val file = store().file(recording.id)
        val text = file.readText()
        file.writeText(text.dropLast(9))

        val recovered = store().list().single()
        assertEquals(9.0, recovered.duration, 0.0)
        assertEquals(71.0, recovered.summary.endSoc!!, 0.0)
        assertEquals(0.09, recovered.summary.distance!!, 1e-9)
        assertEquals("ze22" to true, recovered.variantId to recovered.isDemo)
        assertEquals("completed once and for all", recovered, store().list().single())
    }

    @Test
    fun listsARecordingCutShortEvenWhenThePhoneIsFull() = runTest {
        val id = record(store(), seconds = 10).id
        // Nothing can be written over a directory.
        folder.root.resolve("$id.tmp").mkdir()
        assertEquals(listOf(id), store().list().map { it.id })
        folder.root.resolve("$id.tmp").delete()
        assertEquals(10.0, store().list().single().duration, 0.0)
    }

    @Test
    fun recoversARecordingWithoutDescription() = runTest {
        val id = record(store(), seconds = 3).also { it.finish() }.id
        folder.root.resolve("$id.json").writeText("{\"id\": ")
        val recovered = store().list().single()
        assertEquals(start, recovered.start)
        assertNull(recovered.variantId)
        assertEquals(3.0, recovered.duration, 0.0)
    }
}
