package com.atom.zepilot.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SimulatorTest {
    private val definition = Protocol.definition

    /** What the demo does not describe is answered as not available, or as zero, never made up. */
    @Test
    fun answersWithWhatTheDemoDescribesAndNothingElse() {
        for (variant in listOf(Protocol.ze33, Protocol.ze22)) {
            val van = SimulatedVan(definition, variant)
            val values = SimulatedValues.at(60.0, SimulatedScenario.CHARGING, variant)
            val decoded = definition.requests.filter { Protocol.isFitted(it, variant) }.flatMap { request ->
                val ecu = van.ecu(Protocol.ecu(request.ecu).tx) ?: return@flatMap emptyList()
                val reply = DiagnosticReply.interpret(listOf(van.answer(ecu, request.send, values)!!), request.send)
                reply as DiagnosticReply.Positive
                SignalDecoder.decode(request, reply.data)
            }
            for (signal in decoded) {
                val known = values.numbers[signal.signalId]
                if (known != null || signal.signalId in values.texts) {
                    assertTrue("${variant.id} ${signal.signalId}", signal.isValid)
                } else if (signal.isValid) {
                    assertTrue("${variant.id} ${signal.signalId} is made up", signal.raw.isZero())
                }
            }
            val valid = decoded.filter { it.isValid }.map { it.signalId }.toSet()
            for (id in listOf("vehicle.vin", "battery.soc", "cell.96", "charge.mode", "chargeLog.odometer.10", "climate.outside")) {
                assertTrue(id, id in valid)
            }
            // The large battery has empty places.
            val places = (3..24).filter { it % 3 == 0 || it > 17 }.map { "module.$it" }
            assertTrue(variant == Protocol.ze22 || places.none { it in valid })
        }
    }

    private fun Bytes.isZero(): Boolean = (0 until size).all { this[it] == 0 }

    @Test
    fun theBatteryComputerSaysWhichOneItIs() {
        for ((variant, supplier) in mapOf(Protocol.ze33 to "AE0", Protocol.ze22 to "B50")) {
            val values = SimulatedValues.at(0.0, SimulatedScenario.PARKED, variant)
            val answer = SimulatedVan(definition, variant).answer(Protocol.ecu("lbc"), hex("2180"), values)!!
            val data = answer.slice(2)
            assertEquals(supplier, String(CharArray(3) { data[6 + it].toChar() }))
            assertTrue("0x45 is the diagnostic version of the 22 kWh LG battery", data[5] != 0x45)
        }
    }

    @Test
    fun aChargeEnds() {
        val values = SimulatedValues.at(18.0 * 54, SimulatedScenario.CHARGING, Protocol.ze33).numbers
        assertEquals(100.0, values.getValue("battery.soc"), 0.0)
        assertEquals(0.0, values.getValue("charge.mode"), 0.0)
        assertEquals(2.0, values.getValue("charge.status"), 0.0)
        assertEquals(1.0, values.getValue("charge.finished"), 0.0)
        assertEquals(2.0, values.getValue("charge.plug"), 0.0)
        for (id in listOf("charge.mainsPower", "charger.outputPower", "charger.outputCurrent", "battery.current")) {
            assertEquals(id, 0.0, values.getValue(id), 0.0)
        }
        assertTrue("charge.timeLeft" !in values)
    }

    /** No screen of the demo is empty: only what makes sense to miss is missing. */
    @Test
    fun theDemoFillsEveryScreen() {
        val notCharging = setOf("vehicle.cruiseSpeed", "charge.timeLeft", "charger.mainsVoltage")
        val expected = mapOf(
            SimulatedScenario.PARKED to notCharging,
            SimulatedScenario.DRIVING to notCharging,
            SimulatedScenario.CHARGING to setOf("vehicle.cruiseSpeed"),
        )
        for (variant in listOf(Protocol.ze33, Protocol.ze22)) {
            for ((scenario, allowed) in expected) {
                val values = SimulatedValues.at(60.0, scenario, variant)
                val missing = definition.signalSources
                    .filter { it !is RequestDefinition || (Protocol.isFitted(it, variant) && isAnswered(it, variant)) }
                    .flatMap { SignalDecoder.decode(it, SignalEncoder.encode(it, values)) }
                    .filter { !it.isValid && !it.signalId.startsWith("module.") }
                    .map { it.signalId }.toSet()
                assertTrue("${variant.id} $scenario misses ${missing - allowed}", allowed.containsAll(missing))
            }
        }
    }

    private fun isAnswered(request: RequestDefinition, variant: VehicleVariant): Boolean =
        SimulatedVan(definition, variant).ecu(Protocol.ecu(request.ecu).tx) != null

    @Test
    fun theDemoVanKeepsItsFigures() {
        fun at(seconds: Double, scenario: SimulatedScenario, variant: VehicleVariant = Protocol.ze33) =
            SimulatedValues.at(seconds, scenario, variant).numbers

        val drive = at(750.0, SimulatedScenario.DRIVING)
        assertEquals(6.4 + 3.3, drive.getValue("trip.energy"), 1e-9)
        assertEquals(36 + drive.getValue("vehicle.odometer") - 48213, drive.getValue("trip.distance"), 1e-6)
        assertEquals(47.0, drive.getValue("motor.statorTemperature"), 0.0)
        assertEquals(0.0, drive.getValue("vehicle.parkingBrake"), 0.0)

        val parked = at(0.0, SimulatedScenario.PARKED)
        assertEquals(32.0, parked.getValue("motor.statorTemperature"), 0.0)
        assertEquals(1.0, parked.getValue("vehicle.parkingBrake"), 0.0)
        assertEquals(107.38, parked.getValue("lbc.capacity"), 1e-9)
        assertEquals(59.15, at(0.0, SimulatedScenario.PARKED, Protocol.ze22).getValue("lbc.capacity"), 1e-9)

        val charge = at(0.0, SimulatedScenario.CHARGING)
        assertEquals(32.0, charge.getValue("charge.pilotCurrent"), 0.0)
        assertEquals(7200.0, charge.getValue("charger.mainsCurrent") * charge.getValue("charger.mainsVoltage"), 1e-6)
        assertEquals(1.0, charge.getValue("vehicle.startRefusal"), 0.0)
    }

    @Test
    fun theOdometerFollowsTheSpeed() {
        val step = 0.1
        var distance = 0.0
        for (index in 0 until 6000) {
            distance += SimulatedValues.at(index * step, SimulatedScenario.DRIVING, Protocol.ze33).numbers.getValue("vehicle.speed") * step / 3600
        }
        val end = SimulatedValues.at(600.0, SimulatedScenario.DRIVING, Protocol.ze33).numbers
        assertEquals(48213 + distance, end.getValue("vehicle.odometer"), 0.01)
    }

    @Test
    fun refusesWhatItDoesNotHave() = runTest {
        val session = readySession(SimulatedAdapter(definition, Protocol.ze33, SimulatedScenario.PARKED, clock = clock), backgroundScope)
        val evc = Protocol.ecu("evc")
        assertEquals(DiagnosticReply.Negative(NegativeCode(0x31)), session.request(evc, hex("22FFFF")))
        assertEquals(DiagnosticReply.Negative(NegativeCode(0x12)), session.request(evc, hex("21FF")))
        val error = runCatching { session.request(Protocol.ecu("tpms"), hex("2180")) }.exceptionOrNull()
        assertEquals(ElmFailure.NO_DATA, (error as ElmError.Failed).failure)
    }

    @Test
    fun withoutFlowControlALongAnswerStopsAtItsFirstFrame() = runTest {
        val quirks = SimulatedQuirks(refusedCommands = setOf("ATFCSH"))
        val session = readySession(SimulatedAdapter(definition, Protocol.ze33, quirks = quirks, clock = clock), backgroundScope)
        assertTrue(runCatching { session.request(Protocol.ecu("lbc"), hex("2141")) }.exceptionOrNull() is ElmError.Incomplete)
        // The usual pair of ids needs no setting.
        assertTrue(session.request(Protocol.ecu("evc"), hex("2181")) is DiagnosticReply.Positive)
    }

    @Test
    fun theVoltageFallsWhenTheVanSleeps() = runTest {
        val adapter = SimulatedAdapter(definition, Protocol.ze33, SimulatedScenario.PARKED, clock = clock)
        val session = readySession(adapter, backgroundScope)
        assertEquals(14.2, session.readVoltage()!!, 0.0)
        adapter.scenario = SimulatedScenario.ASLEEP
        assertEquals(12.6, session.readVoltage()!!, 0.0)
    }
}
