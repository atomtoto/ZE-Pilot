package com.atom.zepilot.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class FaultTest {
    private val definition = Protocol.definition
    private val evc = Protocol.ecu("evc")
    private val abs = Protocol.ecu("abs")

    private fun TestScope.parked(variant: VehicleVariant = Protocol.ze33, scenario: SimulatedScenario = SimulatedScenario.PARKED) =
        SimulatedAdapter(definition, variant, scenario, clock = clock)

    private fun EcuScanResult.codes(): List<String> = (this as EcuScanResult.Faults).faults.map { it.codeText }

    // Reading

    @Test
    fun readsAFaultAndItsDetails() = runTest {
        val reader = FaultReader(readySession(parked(), backgroundScope), definition)
        val result = reader.read(evc) as EcuScanResult.Faults
        val fault = result.faults.single()
        assertEquals("P0560-16", fault.codeText)
        assertFalse(fault.isActive)
        assertTrue(fault.isStored)
        assertTrue(FaultStatusBit.FAILED_SINCE_CLEAR.isSet(fault.status))
        assertEquals("Voltage too low", fault.failure?.en)
        assertEquals(
            listOf(
                FaultDetailKind.FIRST_SEEN_AT, FaultDetailKind.LAST_SEEN_AT,
                FaultDetailKind.DISTANCE_PRESENT, FaultDetailKind.OCCURRENCES,
            ),
            reader.details(fault).map { it.kind },
        )
        assertEquals(46500, reader.details(fault).first().value)
    }

    @Test
    fun leavesOutDetailsThatAreRefusedOrShortOrAboutAnotherFault() = runTest {
        val adapter = ScriptedAdapter {
            when (it) {
                "06190605601687" -> "7EC037F1931"
                "06190605601685" -> "7EC0759060560162885"
                "06190605601686" -> "7EC100A590605611628\r7EC2186000004AAAAAA"
                "06190605601682" -> "7EC1008590605601628\r7EC218202AAAAAAAAAA"
                else -> ScriptedAdapter.setting(it) ?: "NO DATA"
            }
        }
        val reader = FaultReader(readySession(adapter, backgroundScope), definition)
        val fault = Fault("evc", null, 0x0560, 0x16, 0x28, isActive = false, isStored = true, null, null, false)
        assertEquals(listOf(FaultDetail(FaultDetailKind.OCCURRENCES, 2)), reader.details(fault))
    }

    @Test
    fun usesTheFaultRequestOfTheLayoutThatIsFitted() = runTest {
        val adapter = ScriptedAdapter {
            when (it) {
                "0322700F" -> "77E0662700F008000"
                "031902AF" -> "77E035902FF"
                else -> ScriptedAdapter.setting(it) ?: "77E037F2231"
            }
        }
        val reader = FaultReader(readySession(adapter, backgroundScope), definition)
        assertEquals(EcuScanResult.None, reader.read(Protocol.ecu("peb")))
        assertFalse("031902FF" in adapter.commands)
    }

    @Test
    fun usesTheFallbackWhenRefusedOrSilent() = runTest {
        for (first in listOf("760037F1911", "NO DATA")) {
            val adapter = ScriptedAdapter.with("031902FF" to first, "0317FF00" to "760055701510120")
            val reader = FaultReader(readySession(adapter, backgroundScope), definition)
            assertEquals(listOf("C1101"), reader.read(abs).codes())
        }
    }

    /** The refusal says more than the silence that followed it. */
    @Test
    fun keepsTheRefusalWhenTheFallbackIsSilent() = runTest {
        val adapter = ScriptedAdapter.with("031902FF" to "760037F1922", "0317FF00" to "NO DATA")
        val reader = FaultReader(readySession(adapter, backgroundScope), definition)
        assertEquals(EcuScanResult.Refused(NegativeCode(0x22)), reader.read(abs))
    }

    /** More bytes than announced would hide a fault, or show one that is not there. */
    @Test
    fun countsTheFaultsOfOldComputers() {
        val counts = mapOf("01011260" to 1, "00" to 0, "02011260" to null, "0201126001" to null, "0101126000" to null)
        for ((data, count) in counts) {
            val faults = FaultParser(definition.faultCatalog).parse(hex(data), FaultFormat.KWP, "airbag", null)
            assertEquals(data, count, faults?.size)
        }
    }

    @Test
    fun saysWhyThereIsNoList() = runTest {
        val expected = mapOf(
            "NO DATA" to EcuScanResult.NoAnswer,
            "7EC037F1922" to EcuScanResult.Refused(NegativeCode(0x22)),
            "7EC0459020FAA" to EcuScanResult.Unreadable,
            "7EC100B5902FF056016" to EcuScanResult.Unreadable,
            "BUFFER FULL" to EcuScanResult.Unreadable,
            "7EC037F1978" to EcuScanResult.NoAnswer,
            "7EC035902FF" to EcuScanResult.None,
        )
        for ((answer, result) in expected) {
            val adapter = ScriptedAdapter.with("031902AF" to answer)
            val reader = FaultReader(readySession(adapter, backgroundScope), definition)
            assertEquals(answer, result, reader.read(evc))
        }
    }

    // Scan

    @Test
    fun scansTheWholeVanWhateverEachComputerAnswers() = runTest {
        val session = readySession(parked(), backgroundScope)
        val progress = mutableListOf<ScanProgress>()
        val report = FaultScanner(session, definition, clock).scan(Protocol.ze33, isDemo = false, progress::add)

        assertEquals(definition.ecus.map { it.id }, progress.map { it.ecuId })
        assertEquals(definition.ecus.indices.toList(), progress.map { it.done })
        val results = report.results.associate { it.ecu.id to it.result }
        assertEquals(listOf("P0560-16"), results.getValue("evc").codes())
        assertEquals(listOf("P066D-16"), results.getValue("bcb").codes())
        assertEquals(EcuScanResult.NoAnswer, results["lbc2"])
        assertEquals(EcuScanResult.NoAnswer, results["tpms"])
        assertEquals(EcuScanResult.None, results["airbag"])
        assertEquals(EcuScanResult.None, results["vccu"])
        assertEquals(48213.0, report.odometer!!, 1.0)
        assertEquals(2, report.faults.size)

        val english = report.text(Language.ENGLISH, ZoneOffset.UTC)
        assertTrue(english, "- P0560-16 12 V battery voltage, Voltage too low (stored)" in english)
        assertTrue(english, "Odometer: 48213 km" in english)
        assertTrue(english, "Second battery computer: no answer" in english)
        val french = report.text(Language.FRENCH, ZoneOffset.UTC)
        assertTrue(french, "\nCalculateur moteur\n- P0560-16 " in french)
        assertTrue(french, "Airbags\u00A0: aucun défaut" in french)
        assertFalse("nothing identifies the van", SimulatedValues.DEMO_VIN in english)
    }

    /** Both apps write the same text. */
    @Test
    fun writesTheReport() {
        fun fault(data: String) =
            FaultParser(definition.faultCatalog).parse(hex(data), FaultFormat.UDS, "evc", null)!!.single()
        fun name(id: String, language: Language) = Protocol.ecu(id).name.text(language)
        val fault = fault("FF05601629")
        val unnamed = fault("FFFFFE0008")
        val report = FaultReport(
            Instant.ofEpochSecond(1_767_000_000), Protocol.ze33, isDemo = false, 48213.0,
            listOf(
                EcuReport(evc, EcuScanResult.Faults(listOf(fault, unnamed))),
                EcuReport(Protocol.ecu("cluster"), EcuScanResult.None),
                EcuReport(Protocol.ecu("tpms"), EcuScanResult.NoAnswer),
                EcuReport(abs, EcuScanResult.Refused(NegativeCode(0x22))),
                EcuReport(Protocol.ecu("airbag"), EcuScanResult.Unreadable),
            ),
        )
        val english = Language.ENGLISH
        assertEquals(
            """
            ZE Pilot fault report
            2025-12-29 09:20
            ${Protocol.ze33.name}
            Odometer: 48213 km

            ${name("evc", english)}
            - P0560-16 ${fault.title!!.en}, ${fault.failure!!.en} (present now, stored)
            - U3FFE-00 no published description${unnamed.failure?.let { ", " + it.en }.orEmpty()} (stored)

            ${name("cluster", english)}: no fault

            ${name("tpms", english)}: no answer

            ${name("abs", english)}: refused (22)

            ${name("airbag", english)}: answer not understood

            """.trimIndent(),
            report.text(english, ZoneOffset.UTC),
        )
        val french = report.text(Language.FRENCH, ZoneOffset.UTC)
        assertTrue(french, "Compteur\u00A0: 48213 km\n" in french)
        assertTrue(french, "- P0560-16 ${fault.title.fr}, ${fault.failure.fr} (présent, mémorisé)\n" in french)
        assertTrue(french, "${name("abs", Language.FRENCH)}\u00A0: refus (22)\n" in french)

        val demo = report.copy(isDemo = true)
        assertEquals("${Protocol.ze33.name} (Demo)", demo.text(english, ZoneOffset.UTC).lines()[2])
        assertEquals("${Protocol.ze33.name} (Démo)", demo.text(Language.FRENCH, ZoneOffset.UTC).lines()[2])
    }

    /** Every version of a computer has its own meaning of the codes: none is chosen by chance. */
    @Test
    fun readsTheFaultsOfAComputerThatDoesNotTellItsVersion() = runTest {
        val adapter = ScriptedAdapter.with("0322700F" to "77E037F2221", "031902FF" to "77E075902FF05601628")
        val reader = FaultReader(readySession(adapter, backgroundScope), definition)
        val fault = (reader.read(Protocol.ecu("peb")) as EcuScanResult.Faults).faults.single()
        assertEquals("P0560-16", fault.codeText)
        assertNull(fault.layoutId)
        assertFalse("the request of another version", "031902AF" in adapter.commands)
    }

    @Test
    fun theOlderVanHasItsOwnFaultAndNoChargeController() = runTest {
        val session = readySession(parked(Protocol.ze22), backgroundScope)
        val report = FaultScanner(session, definition, clock).scan(Protocol.ze22, isDemo = false)
        val results = report.results.associate { it.ecu.id to it.result }
        assertEquals(listOf("P0112-16"), results.getValue("bcb").codes())
        assertEquals(EcuScanResult.NoAnswer, results["vccu"])
    }

    // Clearing

    @Test
    fun clearsAfterTheChecksAndReadsAgain() = runTest {
        val spy = SpyTransport(parked(), this)
        val session = readySession(spy, backgroundScope)
        val clearer = FaultClearer(session, definition, clock)
        // The computer has answered this request before: the clearing must still not be shortened.
        FaultReader(session, definition).read(evc)

        val preparation = clearer.prepare(evc)!!
        assertEquals(definition.clearChecks.map { it.signal }, preparation.checks.map { it.signalId })
        assertTrue(preparation.checks.all { it.outcome == ClearCheck.Outcome.Passed })
        val before = spy.lines.size
        val result = clearer.clear(preparation.authorization!!)
        assertEquals(ClearResult(accepted = true, refusal = null, remaining = EcuScanResult.None), result)
        val lines = spy.lines.drop(before).map { it.text }.filterNot { it.startsWith("AT") }
        assertTrue("the speed is read just before: $lines", lines[0].startsWith("03222003"))
        assertEquals("0414FFFFFF", lines[1])
        assertEquals(1, spy.lines.count { "14FFFFFF" in it.text })
    }

    @Test
    fun refusesWhileDrivingOrCharging() = runTest {
        val driving = FaultClearer(readySession(parked(scenario = SimulatedScenario.DRIVING), backgroundScope), definition, clock)
        val whileDriving = driving.prepare(evc)!!
        assertNull(whileDriving.authorization)
        val outcomes = whileDriving.checks.associate { it.signalId to it.outcome }
        assertTrue(outcomes["vehicle.speed"] is ClearCheck.Outcome.Failed)
        assertEquals(ClearCheck.Outcome.Failed(4.0), outcomes["vehicle.gear"])
        assertEquals(ClearCheck.Outcome.Passed, outcomes["charge.mode"])

        val charging = FaultClearer(readySession(parked(scenario = SimulatedScenario.CHARGING), backgroundScope), definition, clock)
        assertNull(charging.prepare(evc)!!.authorization)
    }

    @Test
    fun aConditionThatIsNotKnownIsNotPassed() = runTest {
        val clearer = FaultClearer(readySession(parked(scenario = SimulatedScenario.ASLEEP), backgroundScope), definition, clock)
        val preparation = clearer.prepare(evc)!!
        assertTrue(preparation.checks.all { it.outcome == ClearCheck.Outcome.Unknown })
        assertNull(preparation.authorization)
    }

    @Test
    fun isNotOfferedWhereItIsNotPublished() = runTest {
        val clearer = FaultClearer(readySession(parked(), backgroundScope), definition, clock)
        for (id in listOf("abs", "eps", "airbag")) assertNull(id, clearer.prepare(Protocol.ecu(id)))
        for (id in listOf("evc", "bcb", "peb", "cluster")) assertNotNull(id, clearer.prepare(Protocol.ecu(id)))
    }

    /** Without a clear answer about its version, how to clear a computer is not known. */
    @Test
    fun isNotOfferedWhenTheVersionIsNotClear() = runTest {
        val bcb = Protocol.ecu("bcb")
        for (answer in listOf("NO DATA", "793037F2221", "7930562")) {
            val adapter = ScriptedAdapter.with("03223026" to answer)
            val clearer = FaultClearer(readySession(adapter, backgroundScope), definition, clock)
            val error = runCatching { clearer.prepare(bcb) }.exceptionOrNull()
            assertEquals(answer, ElmFailure.NO_DATA, (error as ElmError.Failed).failure)
        }
    }

    @Test
    fun anAuthorizationWorksOnceForAShortTimeAndForItsConnection() = runTest {
        val spy = SpyTransport(parked(), this)
        val session = readySession(spy, backgroundScope)
        val clearer = FaultClearer(session, definition, clock)

        val expired = clearer.prepare(evc)!!.authorization!!
        delay(31.seconds)
        assertTrue(runCatching { clearer.clear(expired) }.exceptionOrNull() is ClearError.Expired)

        val authorization = clearer.prepare(evc)!!.authorization!!
        val otherSpy = SpyTransport(parked(), this)
        val other = FaultClearer(readySession(otherSpy, backgroundScope), definition, clock)
        assertTrue(runCatching { other.clear(authorization) }.exceptionOrNull() is ClearError.NotAuthorized)
        assertEquals(0, (spy.lines + otherSpy.lines).count { "14FFFFFF" in it.text })

        clearer.clear(authorization)
        for (again in listOf(clearer, FaultClearer(session, definition, clock))) {
            assertTrue(runCatching { again.clear(authorization) }.exceptionOrNull() is ClearError.NotAuthorized)
        }
        assertEquals(1, spy.lines.count { "14FFFFFF" in it.text })
    }

    @Test
    fun aVanThatStartsMovingIsNotTouched() = runTest {
        val adapter = parked()
        val spy = SpyTransport(adapter, this)
        val clearer = FaultClearer(readySession(spy, backgroundScope), definition, clock)
        val authorization = clearer.prepare(evc)!!.authorization!!
        adapter.scenario = SimulatedScenario.DRIVING
        assertTrue(runCatching { clearer.clear(authorization) }.exceptionOrNull() is ClearError.VanMoving)
        assertEquals(0, spy.lines.count { "14FFFFFF" in it.text })
    }

    @Test
    fun theClearingIsNeverRepeated() = runTest {
        val answers = mapOf(
            "NO DATA" to null,
            "CAN ERROR" to null,
            "?" to null,
            "ELM327 v1.5" to null,
            "7EC037F1478" to null,
            "7EC037F1422" to NegativeCode(0x22),
        )
        for ((answer, refusal) in answers) {
            val adapter = ScriptedAdapter.with(
                "03222003" to "7EC0562200300000000",
                "032233B6" to "7EC046233B600000000",
                "03222238" to "7EC0462223801000000",
                "031902AF" to "7EC075902FF05601628",
                "0414FFFFFF" to answer,
            )
            val clearer = FaultClearer(readySession(adapter, backgroundScope), definition, clock)
            val result = clearer.clear(clearer.prepare(evc)!!.authorization!!)
            assertFalse(answer, result.accepted)
            assertEquals(answer, refusal, result.refusal)
            assertEquals("the fault is still there", listOf("P0560-16"), result.remaining.codes())
            assertEquals(answer, 1, adapter.commands.count { "14FFFFFF" in it })
        }
    }

    /** Setting the adapter up again takes seconds: the speed would no longer be known. */
    @Test
    fun sendsNothingWhenTheAdapterRestartsAfterTheChecks() = runTest {
        var speedReads = 0
        val adapter = ScriptedAdapter {
            when (it.dropLast(it.length % 2)) {
                // It restarts just after the last check of the speed.
                "03222003" -> "7EC0562200300000000" + if (++speedReads == 2) "\r\r>\r\rELM327 v1.5" else ""
                "032233B6" -> "7EC046233B600000000"
                "03222238" -> "7EC0462223801000000"
                "031902AF" -> "7EC075902FF05601628"
                "0414FFFFFF" -> "7EC0154"
                else -> ScriptedAdapter.setting(it)
            }
        }
        val clearer = FaultClearer(readySession(adapter, backgroundScope), definition, clock)
        val result = clearer.clear(clearer.prepare(evc)!!.authorization!!)
        assertEquals(2, speedReads)
        assertFalse(result.accepted)
        assertNull(result.refusal)
        assertEquals(listOf("P0560-16"), result.remaining.codes())
        assertEquals(0, adapter.commands.count { "14FFFFFF" in it })
    }

    /** The owner leaves the app after the last check of the speed, while the adapter is made ready. */
    @Test
    fun sendsNothingOnceCancelled() = runTest {
        lateinit var clearing: Job
        val adapter = ScriptedAdapter {
            when (it.dropLast(it.length % 2)) {
                "03222003" -> "7EC0562200300000000"
                "032233B6" -> "7EC046233B600000000"
                "03222238" -> "7EC0462223801000000"
                "0414FFFFFF" -> "7EC0154"
                "ATSTFF" -> "OK".also { clearing.cancel() }
                else -> ScriptedAdapter.setting(it)
            }
        }
        val session = readySession(adapter, backgroundScope)
        val clearer = FaultClearer(session, definition, clock)
        val authorization = clearer.prepare(evc)!!.authorization!!
        clearing = launch { clearer.clear(authorization) }
        clearing.join()
        assertTrue(clearing.isCancelled)
        assertEquals("ATSTFF", adapter.commands.last())
        assertNotNull("the session still works", clearer.prepare(evc)!!.authorization)
        assertTrue("the usual waiting time is back", "ATST32" in adapter.commands.takeLastWhile { it != "ATSTFF" })
        assertEquals(0, adapter.commands.count { "14FFFFFF" in it })
    }

    @Test
    fun sendsNothingToASleepingVan() = runTest {
        val spy = SpyTransport(parked(), this)
        val session = readySession(spy, backgroundScope)
        val clearer = FaultClearer(session, definition, clock)
        val authorization = clearer.prepare(evc)!!.authorization!!
        session.isVanAsleep = true
        val before = spy.lines.size
        assertTrue(runCatching { clearer.clear(authorization) }.exceptionOrNull() is ElmError.VehicleAsleep)
        assertEquals(before, spy.lines.size)
    }

    /** The codes may be gone: the owner must get a result, not an error. */
    @Test
    fun reportsALinkLostWhileClearing() = runTest {
        lateinit var adapter: ScriptedAdapter
        adapter = ScriptedAdapter {
            when (it.dropLast(it.length % 2)) {
                "03222003" -> "7EC0562200300000000"
                "032233B6" -> "7EC046233B600000000"
                "03222238" -> "7EC0462223801000000"
                "0414FFFFFF" -> null.also { adapter.drop() }
                else -> ScriptedAdapter.setting(it)
            }
        }
        val clearer = FaultClearer(readySession(adapter, backgroundScope), definition, clock)
        val result = clearer.clear(clearer.prepare(evc)!!.authorization!!)
        assertEquals(ClearResult(accepted = false, refusal = null, remaining = EcuScanResult.NoAnswer), result)
        assertEquals(1, adapter.commands.count { "14FFFFFF" in it })
    }

    // Identification

    @Test
    fun readsTheIdentification() = runTest {
        val reader = IdentificationReader(readySession(parked(), backgroundScope), definition)
        val identification = reader.read(Protocol.ecu("lbc"))!!
        assertEquals("AE0", identification.fields["supplier"])
        assertEquals(definition.identification.fields.map { it.id }.toSet(), identification.fields.keys)
        assertNull("this computer has no such request", reader.read(abs))
    }
}
