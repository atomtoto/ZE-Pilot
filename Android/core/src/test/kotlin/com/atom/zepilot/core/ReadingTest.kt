package com.atom.zepilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class ReadingTest {
    private val now = Instant.parse("2026-01-01T12:00:00Z")

    private fun reading(id: String, value: Double, age: Long = 0, freshFor: Duration = 15.seconds) =
        id to Reading(id, value = value, date = now.minusSeconds(age), freshFor = freshFor)

    private fun cells(count: Int, age: (Int) -> Long = { 0 }) =
        (1..count).associate { reading("cell.$it", 3.9 + it * 0.001, age(it), 60.seconds) }

    private fun derived(readings: Map<String, Reading>) =
        DerivedValues.calculate(readings, Protocol.ze33, now).associateBy { it.signalId }

    @Test
    fun aReadingIsCurrentForThreePeriodsAndFiveSecondsAtLeast() {
        assertEquals(15.seconds, Reading.freshness(5.seconds))
        assertEquals(5.seconds, Reading.freshness(1.seconds))
        val reading = reading("a", 1.0).second
        assertTrue(reading.isFresh(now.plusSeconds(15)))
        assertFalse("the clock was set back", reading.isFresh(now.minusSeconds(60)))
        assertFalse(reading.isFresh(now.plusSeconds(16)))
        assertFalse("the clock was set back", reading.isFresh(now.minusSeconds(60)))
        assertFalse(reading.copy(status = ReadingStatus.INVALID).isFresh(now))
    }

    @Test
    fun thePowerIsAsOldAsItsOldestInput() {
        val power = derived(mapOf(reading("battery.voltage", 380.0, age = 4), reading("battery.current", -50.0, age = 1, freshFor = 5.seconds)))
            .getValue(DerivedValues.POWER)
        assertEquals(now.minusSeconds(4), power.date)
        assertTrue(power.isFresh(now.plusSeconds(4)))
        assertFalse("the current is too old by then", power.isFresh(now.plusSeconds(5)))
        assertTrue(derived(mapOf(reading("battery.voltage", 380.0, age = 20), reading("battery.current", -50.0))).isEmpty())
    }

    @Test
    fun theExtremesNeedEveryCell() {
        val all = derived(cells(96))
        assertEquals(3.901, all.getValue(DerivedValues.CELL_MIN).value!!, 1e-9)
        assertEquals(3.996, all.getValue(DerivedValues.CELL_MAX).value!!, 1e-9)
        assertEquals(0.095, all.getValue(DerivedValues.CELL_DELTA).value!!, 1e-9)
        assertEquals(3.9485, all.getValue(DerivedValues.CELL_AVERAGE).value!!, 1e-9)
        assertEquals(1.0, all.getValue(DerivedValues.CELL_MIN_INDEX).value!!, 0.0)
        assertEquals(96.0, all.getValue(DerivedValues.CELL_MAX_INDEX).value!!, 0.0)
        assertEquals(379.056, all.getValue(DerivedValues.CELL_SUM).value!!, 1e-6)

        val stale = derived(cells(96) { if (it == 40) 61 else 0 })
        assertEquals(setOf(DerivedValues.CELL_COUNT), stale.keys)
        assertEquals(95.0, stale.getValue(DerivedValues.CELL_COUNT).value!!, 0.0)
        assertTrue(derived(emptyMap()).isEmpty())
    }

    @Test
    fun everyDerivedValueIsDescribed() {
        val described = DerivedValues.signals.map { it.id }.toSet()
        val calculated = derived(cells(96) + reading("battery.voltage", 1.0) + reading("battery.current", 1.0)).keys
        assertEquals(described, calculated)
    }

    @Test
    fun theActivityComesFromFreshValuesOnly() {
        fun activity(vararg readings: Pair<String, Reading>) = VehicleActivity.of(readings.toMap(), now)
        val on = reading("vehicle.key", 1.0)
        val off = reading("vehicle.key", 0.0)
        assertEquals(VehicleActivity.UNKNOWN, activity())
        assertEquals(VehicleActivity.CHARGING, activity(reading("charge.mode", 1.0), off))
        assertEquals(VehicleActivity.CHARGING, activity(reading("charge.mode", 3.0)))
        assertEquals(VehicleActivity.CHARGING, activity(reading("charge.status", 3.0), reading("charge.mode", 0.0)))
        assertEquals(VehicleActivity.DRIVING, activity(reading("vehicle.speed", 12.0), on, reading("charge.mode", 0.0)))
        assertEquals(VehicleActivity.READY, activity(reading("vehicle.speed", 0.0), on))
        assertEquals(VehicleActivity.PARKED, activity(reading("vehicle.speed", 0.0), off))
        assertEquals("the speed is missing", VehicleActivity.UNKNOWN, activity(on))
        assertEquals(VehicleActivity.PARKED, activity(reading("vehicle.speed", 50.0, age = 60), off))
        assertNull(mapOf(reading("vehicle.speed", 50.0, age = 60)).freshValue("vehicle.speed", now))
    }
}
