package com.atom.zepilot.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DefinitionTest {
    private val definition = Protocol.definition

    /** Decodes the real definition after one change, and returns the reason why it is refused. */
    private fun refusal(from: String, to: String): String {
        val text = Protocol.definitionText.replaceFirst(from, to)
        assertTrue("\"$from\" is not in the definition", text != Protocol.definitionText)
        return assertThrows(DefinitionError::class.java) { VehicleDefinition.decode(text) }.message!!
    }

    @Test
    fun refusesWhatIsNotADefinition() {
        assertThrows(DefinitionError::class.java) { VehicleDefinition.decode("") }
        assertThrows(DefinitionError::class.java) { VehicleDefinition.decode("{}") }
        assertThrows(DefinitionError::class.java) { AdapterCatalog.decode("[]") }
    }

    @Test
    fun saysWhatIsWrong() {
        val mistakes = mapOf(
            ("\"schema\": 1" to "\"schema\": 2") to "schema 2",
            ("\"id\": \"evc.223206\"" to "\"id\": \"evc.222002\"") to "\"evc.222002\" is defined twice",
            ("\"ecu\": \"evc\"" to "\"ecu\": \"xyz\"") to "unknown computer \"xyz\"",
            ("\"layout\": \"lbc.lg\"" to "\"layout\": \"bcb.gen1\"") to "not a layout of lbc",
            ("\"send\": \"222002\"" to "\"send\": \"22200\"") to "\"22200\" is not hexadecimal",
            ("\"send\": \"222002\"" to "\"send\": \"2E2002\"") to "2E2002 is not a read request",
            ("\"send\": \"1902AF\"" to "\"send\": \"14FF00\"") to "14FF00 is not a read request",
            ("\"clear\": \"14FFFFFF\"" to "\"clear\": \"14FF00\"") to "14FF00 is not the allowed fault clearing",
            ("\"tx\": \"7E4\"" to "\"tx\": \"7G4\"") to "\"7G4\" is not a CAN id",
            ("\"offset\": 0, \"length\": 2" to "\"offset\": 1, \"length\": 2") to "reads past the 2 bytes",
            ("\"offset\": 0, \"length\": 2" to "\"offset\": 0, \"length\": 5") to "impossible position",
            ("\"bitOffset\": 6, \"bitLength\": 2" to "\"bitOffset\": 7, \"bitLength\": 2") to "bits outside of its bytes",
            ("\"sources\": [\"ecu\"]" to "\"sources\": [\"nobody\"]") to "unknown source \"nobody\"",
            ("\"evidence\": {\"ze22\"" to "\"evidence\": {\"ze99\"") to "unknown variant ze99",
            ("\"readServices\": [\"19\"" to "\"readServices\": [\"2E\"") to "2E is not a read service",
            ("{\"signal\": \"vehicle.speed\", \"equals\": 0}, " to "") to "the speed must be checked",
            // Its request depends on the version of the computer, which is not looked for then.
            ("{\"signal\": \"vehicle.speed\", \"equals\": 0}, " to "{\"signal\": \"lbc.current\", \"equals\": 0}, ") to
                "\"lbc.current\" cannot be requested",
            ("\"lbc.outputLimit\"], \"tolerance\"" to "\"battery.soc\"], \"tolerance\"") to "the units differ",
            ("{\"id\": \"ze22\"" to "{\"id\": \"ze22b\"") to "variant ze22 is missing",
        )
        for ((change, reason) in mistakes) {
            val message = refusal(change.first, change.second)
            assertTrue("$change gave: $message", reason in message)
        }
    }

    @Test
    fun aServiceMissingFromTheDefinitionIsRefusedEvenIfItOnlyReads() {
        assertThrows(NotReadOnly::class.java) { definition.policy.validateRead(hex("0100")) }
    }

    @Test
    fun findsSignalsByIdAndByElement() {
        assertEquals("%", definition.signal("battery.soc")?.unit)
        assertEquals("cell", definition.signal("cell.96")?.id)
        assertNull(definition.signal("cell.97"))
        assertEquals("P", definition.signal("vehicle.gear")?.stateName(1.0)?.en)
    }

    @Test
    fun evidenceDependsOnTheVan() {
        val soc = definition.signal("battery.soc")!!
        assertEquals(EvidenceLevel.CONFIRMED, soc.evidence(Protocol.ze33))
        assertEquals(EvidenceLevel.SEEN, soc.evidence(Protocol.ze22))
        assertNull(definition.signal("motor.rotorTemperature")!!.evidence(Protocol.ze33))
    }

    /** Only these sources hold answers of a Z.E. 33 or of its battery. */
    @Test
    fun whatAZe33AnsweredHasASourceThatShowsIt() {
        val witnesses = setOf("wican", "ze33log", "pack36")
        val answered = definition.signalSources.flatMap { it.signals }
            .filter { it.evidence(Protocol.ze33) in setOf(EvidenceLevel.CONFIRMED, EvidenceLevel.SEEN) }
        assertTrue(answered.isNotEmpty())
        assertEquals(emptyList<String>(), answered.filter { witnesses.intersect(it.sources).isEmpty() }.map { it.id })
    }

    @Test
    fun neverBorrowsTheNameOfAnotherComputer() {
        val catalog = definition.faultCatalog
        assertEquals("High-voltage interlock", catalog.name("bcb", "bcb.7kw", 0x0652)?.title?.en)
        assertNull(catalog.name("airbag", null, 0x0652))
        assertNull("the name belongs to one layout", catalog.name("lbc", "lbc.aesc", 0x3302))
        assertEquals("Cell overvoltage, module 24", catalog.name("lbc", "lbc.lg", 0x3319)?.title?.en)
    }

    @Test
    fun everyValueSurvivesTheEncoderAndTheDecoder() {
        for (source in definition.signalSources) {
            for (signal in source.signals.filter { it.kind != SignalKind.TEXT }) {
                val wanted = signal.states.keys.lastOrNull()?.toDouble() ?: middle(signal)
                val values = SimulatedValues(signal.elementIds.associateWith { wanted }, emptyMap())
                val decoded = SignalDecoder.decode(source, SignalEncoder.encode(source, values)).filter { it.signalId in signal.elementIds }
                assertEquals(signal.elementIds.size, decoded.size)
                for (value in decoded) {
                    assertEquals("${source.id}, ${value.signalId}", wanted, value.value ?: Double.NaN, signal.scale / 2 + 1e-9)
                }
            }
        }
    }

    private fun middle(signal: SignalDefinition): Double {
        val low = signal.min ?: 0.0
        val high = signal.max ?: 60.0
        return low + (high - low) * 0.4
    }

    @Test
    fun readsNegativeNumbers() {
        val signal = SignalDefinition(
            "test", LocalizedText("", ""), "", offset = 0, length = 2, bitOffset = 4, bitLength = 12, signed = true, invalidRaw = listOf(0x800),
        )
        val source = BroadcastDefinition("test", "100", 2, 1.0, Demand.ALWAYS, listOf(signal))
        fun value(data: String) = SignalDecoder.decode(source, hex(data)).single().value
        assertEquals(-1.0, value("FFFF")!!, 0.0)
        assertEquals(2047.0, value("F7FF")!!, 0.0)
        assertNull("compared before the sign", value("F800"))
    }
}
