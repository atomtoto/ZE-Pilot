package com.atom.zepilot.model

import com.atom.zepilot.Protocol
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.EvidenceLevel
import com.atom.zepilot.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ValueCatalogTest {
    private val values = ValueCatalog(Protocol.definition)

    private fun value(id: String) = checkNotNull(values[id]) { id }

    @Test
    fun hasEveryValueOnce() {
        val expected = Protocol.definition.signalSources.flatMap { it.signals }.map { it.id }.toSet() +
            DerivedValues.signals.map { it.id }
        assertEquals(expected, values.all.map { it.id }.toSet())
        assertEquals(expected.size, values.all.size)
        assertEquals(values.all, ValueCategory.entries.flatMap(values::of))
    }

    /** A value named by a screen that the definition does not have would leave a hole there. */
    @Test
    fun hasEveryValueTheScreensPlace() {
        val named = KeyValues.ALL + ValueIds.BATTERY_LIMITS + ValueIds.BATTERY_COUNTERS + ChargeLog.IDS + setOf(
            ValueIds.WARMEST, ValueIds.INSULATION, ValueIds.INSULATION_RESISTANCE, ValueIds.CONTACTORS, ValueIds.RANGE,
            ValueIds.PLUG, ValueIds.MAINS_POWER, ValueIds.TIME_LEFT, ValueIds.PILOT_CURRENT, ValueIds.MODULE,
            ValueIds.MODULE_MIN, ValueIds.MODULE_MEAN, ValueIds.MODULE_MAX, ValueIds.VIN,
        )
        for (id in named) assertNotNull(id, values[id])
        assertNotNull(Protocol.definition.ecu(ValueIds.BATTERY_ECU))
    }

    @Test
    fun findsTheElementsOfAnArray() {
        val cell = value("cell.96")
        assertEquals("cell", cell.id)
        assertEquals(96, cell.number("cell.96"))
        assertNull(cell.number("cell"))
        assertEquals((1..96).map { "cell.$it" }, cell.elementIds(emptyMap()))
        assertNull(values["cell.97"])
        assertNull("not an array", value("battery.soc").number("battery.soc"))
    }

    /** The same number has another meaning in another version of the charger. */
    @Test
    fun followsTheVersionOfTheComputer() {
        val module = value("module")
        assertEquals(4, module.elementIds(mapOf("lbc" to "lbc.aesc")).size)
        assertEquals(24, module.elementIds(mapOf("lbc" to "lbc.lg")).size)
        val torque = value("motor.rotorTemperature")
        assertTrue("not known yet", torque.isProvided(emptyMap()))
        assertTrue(torque.isProvided(mapOf("peb" to "peb.gen1")))
        assertFalse(torque.isProvided(mapOf("peb" to "peb.inv")))
        assertFalse("none of the known versions", torque.isProvided(mapOf("peb" to null)))
        val state = value("charger.state")
        val differs = (0..20).any { raw ->
            state.stateName(raw.toDouble(), mapOf("bcb" to "bcb.7kw")) != state.stateName(raw.toDouble(), mapOf("bcb" to "bcb.jb2"))
        }
        assertTrue(differs)
    }

    @Test
    fun saysWhatProvesAValue() {
        assertTrue(value(DerivedValues.POWER).isCalculated)
        for (info in values.all.filterNot { it.isCalculated }) {
            val levels = info.origins(emptyMap()).map { it.signal.evidence(Protocol.ze33) }
            val expected = EvidenceLevel.entries.firstOrNull { it in levels }
            assertEquals(info.id, expected, info.evidence(Protocol.ze33, emptyMap()))
        }
    }

    @Test
    fun isSearchedWithoutAccentsNorCapitals() {
        fun found(search: String, language: Language) = values.all.filter { it.matches(search, language) }.map { it.id }
        assertTrue("battery.energy" in found("energie", Language.FRENCH))
        assertTrue("battery.soh" in found("HEALTH battery", Language.ENGLISH))
        assertTrue("by its id", "lbc.sohMin" in found("sohmin", Language.ENGLISH))
        assertEquals(values.all.size, found("", Language.ENGLISH).size)
        assertEquals(emptyList<String>(), found("nothing like this", Language.ENGLISH))
    }
}
