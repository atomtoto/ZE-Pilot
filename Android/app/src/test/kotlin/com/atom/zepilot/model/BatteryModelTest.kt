package com.atom.zepilot.model

import com.atom.zepilot.Protocol
import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.core.Reading
import com.atom.zepilot.core.VehicleActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.time.Duration.Companion.seconds

class BatteryModelTest {
    private val start: Instant = Instant.parse("2026-01-01T12:00:00Z")

    // Cells

    @Test
    fun comparesTheCells() {
        val values = mapOf(
            "cell.1" to 3.950, "cell.2" to 3.930, "cell.3" to 3.960,
            "derived.cell.average" to 3.9467, "derived.cell.minIndex" to 2.0, "derived.cell.maxIndex" to 3.0,
        )
        val cells = Cells.read(3, values::get)
        assertEquals(2, cells.lowest)
        assertEquals(3, cells.highest)
        assertEquals(-0.0167, cells.deviation(2)!!, 1e-9)
        assertEquals(0.0167, cells.range, 1e-9)
    }

    @Test
    fun saysNothingFromAFewCells() {
        val cells = Cells.read(96, mapOf("cell.1" to 3.95, "cell.2" to 3.93)::get)
        assertEquals(2, cells.voltages.size)
        assertNull(cells.lowest)
        assertNull(cells.deviation(1))
        assertEquals("noise stays pale", 0.010, cells.range, 0.0)
    }

    @Test
    fun fillsTheRowsOfTheMap() {
        assertEquals(8, Cells.columns(96, width = 296f, cellWidth = 34f))
        assertEquals(16, Cells.columns(96, width = 776f, cellWidth = 34f))
        assertEquals(1, Cells.columns(96, width = 10f, cellWidth = 34f))
    }

    // Charges

    @Test
    fun listsTheChargesFromTheNewest() {
        val values = mapOf(
            "chargeLog.odometer.8" to 1000.0, "chargeLog.odometer.9" to 1100.0, "chargeLog.odometer.10" to 1150.0,
            "chargeLog.soc.10" to 80.0, "chargeLog.type.10" to 1.0,
        )
        val charges = ChargeLog.read(values::get)
        assertEquals(listOf(50.0, 100.0, null), charges.map { it.distance })
        assertEquals(80.0, charges.first().soc!!, 0.0)
        assertNull(charges.last().soc)
        assertEquals(emptyList<ChargeLog.Charge>(), ChargeLog.read { null })
    }

    @Test
    fun ignoresACounterThatWentBack() {
        val charges = ChargeLog.read(mapOf("chargeLog.odometer.9" to 90000.0, "chargeLog.odometer.10" to 12.0)::get)
        assertEquals(listOf(null, null), charges.map { it.distance })
    }

    // Energy of a charge

    private fun power(kilowatts: Double, second: Long) =
        Reading("derived.power", value = kilowatts, date = start.plusSeconds(second), freshFor = 5.seconds)

    @Test
    fun addsUpTheEnergyOfACharge() {
        val meter = ChargeMeter()
        meter.add(power(-6.0, 0), isCharging = true, now = start)
        assertNull("one reading is not an energy", meter.energy)
        for (second in 1L..3600L) meter.add(power(-6.0, second), isCharging = true, now = start.plusSeconds(second))
        assertEquals(6.0, meter.energy!!, 1e-6)
    }

    @Test
    fun countsNothingItDidNotMeasure() {
        val meter = ChargeMeter()
        meter.add(power(-6.0, 0), isCharging = true, now = start)
        meter.add(power(-6.0, 600), isCharging = true, now = start.plusSeconds(600))
        assertNull("ten minutes without a reading", meter.energy)
        meter.add(power(-6.0, 601), isCharging = false, now = start.plusSeconds(601))
        assertNull("braking is not a charge", meter.energy)
    }

    // Key values

    @Test
    fun choosesTheKeyValues() {
        val all = KeyValues.choose(VehicleActivity.PARKED, isVanKnown = false) { false }
        assertEquals(9, all.size)
        assertFalse("vehicle.speed" in all)
        assertEquals("vehicle.speed", KeyValues.choose(VehicleActivity.DRIVING, isVanKnown = false) { false }.first())
        val answered = setOf("battery.energy", "battery.soh", "battery.temperature", "climate.outside", "evc.odometer")
        val known = KeyValues.choose(VehicleActivity.PARKED, isVanKnown = true) { it in answered }
        assertEquals(listOf("battery.energy", "battery.soh", "battery.temperature", "evc.odometer", "climate.outside"), known)
        assertEquals("never fewer than four", 4, KeyValues.choose(VehicleActivity.PARKED, isVanKnown = true) { it == "climate.outside" }.size)
        assertTrue(KeyValues.ALL.containsAll(all))
    }

    // Report

    @Test
    fun writesAReport() {
        val values = mapOf(
            "battery.soc" to 71.5, "battery.contactors" to 2.0, "climate.outside" to 12.0, "cell.1" to 3.95, "cell.2" to 3.9504,
        )
        val words = BatteryReport.Words(
            "Rapport", "Démo", "Adaptateur", "Type", "Calculé", (EvidenceLevel.entries + null).associateWith { it?.name ?: "Inconnu" },
        )
        val formatter = Formatter(Locale.FRANCE, zone = ZoneId.of("UTC"))
        val report = BatteryReport(ValueCatalog(Protocol.definition), emptyMap(), Protocol.ze33, formatter, words)
        fun text(vin: String?) = report.text(start, "0.1 (1)", "Vlink", "LG", vin, isDemo = true, values::get)
        val lines = text(vin = null).lines()
        assertEquals("Rapport", lines[0])
        assertTrue("Kangoo Z.E. 33 (Démo)" in lines)
        assertTrue("Adaptateur\u00A0: Vlink" in lines)
        assertTrue(lines.any { it.contains("71,5\u00A0% [") })
        assertTrue("a state has a name", lines.any { it.contains("Fermés") })
        assertFalse("not about the battery", lines.any { it.contains("12\u00A0°C") })
        assertEquals(listOf("cell,voltage_V", "1,3.950", "2,3.950", ""), lines.takeLast(4))
        assertFalse(text(vin = null).contains("VF1"))
        assertTrue("VF1TEST" in text(vin = "VF1TEST").lines())
    }
}
