package com.atom.zepilot.core

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class VehicleMonitorTest {
    private val definition = Protocol.definition

    /** A monitor on a transport, with everything it reports. */
    private class Bench(
        val scope: TestScope,
        val transport: AdapterTransport,
        variant: VehicleVariant = Protocol.ze33,
    ) {
        val spy = SpyTransport(transport, scope)
        val monitor = VehicleMonitor(spy, Protocol.definition, variant, scope.backgroundScope, scope.clock)
        val events = mutableListOf<MonitorEvent>()
        val latest = mutableMapOf<String, Reading>()

        init {
            scope.backgroundScope.launch {
                monitor.events.collect { event ->
                    events += event
                    if (event is MonitorEvent.Readings) event.readings.forEach { latest[it.signalId] = it }
                }
            }
            scope.runCurrent()
        }

        val isConnected: Boolean get() = monitor.state.value is ConnectionState.Connected

        val states: List<ConnectionState> get() = events.filterIsInstance<MonitorEvent.State>().map { it.state }

        suspend fun awaitConnected() = monitor.state.first { it is ConnectionState.Connected }

        fun vehicleLines(from: Long): List<String> = spy.vehicleLines.filter { it.time >= from }.map { it.text }
    }

    private fun TestScope.simulated(
        scenario: SimulatedScenario = SimulatedScenario.DRIVING,
        variant: VehicleVariant = Protocol.ze33,
        quirks: SimulatedQuirks = SimulatedQuirks(),
    ) = SimulatedAdapter(definition, variant, scenario, quirks, clock)

    /** A van that is heard on its network, whose computers answer with [answer]. */
    private fun awake(answer: (String) -> String?) = ScriptedAdapter {
        when {
            it == "ATMA" -> HEARD
            it.first().isDigit() -> answer(it)
            else -> ScriptedAdapter.setting(it)
        }
    }

    // Connection

    @Test
    fun connectsStepByStep() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        bench.awaitConnected()
        assertEquals(
            listOf(
                ConnectionState.Connecting(ConnectionStep.OPENING),
                ConnectionState.Connecting(ConnectionStep.IDENTIFYING_ADAPTER),
                ConnectionState.Connecting(ConnectionStep.LOOKING_FOR_VAN),
            ),
            bench.states.take(3),
        )
        assertEquals("ELM327 v2.3", (bench.monitor.state.value as ConnectionState.Connected).adapter.elmVersion)
        advanceTimeBy(1.seconds)
        val lines = bench.spy.lines.map { it.text }
        assertTrue("the bus is listened to before the first request", lines.indexOf("ATMA") in 0 until lines.indexOf("03222002"))
    }

    @Test
    fun readsTheVanThroughTheWholeEngine() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.setDemand(setOf("cell", "module", "motor.torque", "charger.state", "chargeControl.lock"))
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(20.seconds)
        val now = clock.now()
        assertEquals(DEMO_VIN, bench.latest.getValue("vehicle.vin").text)
        assertTrue(bench.latest.getValue("vehicle.speed").isFresh(now))
        assertEquals(1.0, bench.latest.getValue("vehicle.key").value!!, 0.0)
        assertEquals(ReadingStatus.INVALID, bench.latest.getValue("module.3").status)
        val derived = DerivedValues.calculate(bench.latest, Protocol.ze33, now).associateBy { it.signalId }
        assertEquals(96.0, derived.getValue(DerivedValues.CELL_COUNT).value!!, 0.0)
        assertEquals(37.0, derived.getValue(DerivedValues.CELL_MIN_INDEX).value!!, 0.0)
        assertTrue(DerivedValues.POWER in derived)
        assertEquals(VehicleActivity.DRIVING, VehicleActivity.of(bench.latest, now))
        val layouts = bench.events.filterIsInstance<MonitorEvent.Layout>().associate { it.ecuId to it.layoutId }
        assertEquals(mapOf("lbc" to "lbc.lg", "peb" to "peb.inv", "bcb" to "bcb.7kw"), layouts)
        val answered = bench.events.filterIsInstance<MonitorEvent.EcuAnswered>().map { it.ecuId }
        assertEquals("each computer is announced once", answered.distinct(), answered)
        assertTrue("vccu" in answered)
    }

    @Test
    fun findsTheLayoutsOfTheOlderVanEvenWhenTheOwnerChoseTheOther() = runTest {
        val transport = simulated(variant = Protocol.ze22)
        val bench = Bench(this, transport, variant = Protocol.ze33)
        bench.monitor.setDemand(setOf("lbc.soc", "motor.torque", "charger.mainsCurrent"))
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(10.seconds)
        val layouts = bench.events.filterIsInstance<MonitorEvent.Layout>().associate { it.ecuId to it.layoutId }
        assertEquals(mapOf("lbc" to "lbc.aesc", "peb" to "peb.gen1", "bcb" to "bcb.gen1"), layouts)
        assertEquals(72.0, bench.latest.getValue("lbc.soc").value!!, 0.5)
    }

    @Test
    fun saysWhyAConnectionFailed() = runTest {
        val unreachable = object : AdapterTransport by ScriptedAdapter.with() {
            override suspend fun open(): Unit = throw java.io.IOException("No adapter here")
        }
        val silent = ScriptedAdapter { null }.apply { onInterrupt = null }
        val limited = ScriptedAdapter { if (it == "ATSP6") "?" else ScriptedAdapter.setting(it) }
        val expected = mapOf(
            unreachable to ConnectionFailure.Transport("No adapter here"),
            silent to ConnectionFailure.AdapterSilent,
            limited to ConnectionFailure.AdapterUnsupported("ATSP6"),
        )
        for ((transport, failure) in expected) {
            val bench = Bench(this, transport)
            bench.monitor.start()
            assertEquals(ConnectionState.Failed(failure), bench.monitor.state.first { it is ConnectionState.Failed })
        }
    }

    @Test
    fun reconnectsAfterADrop() = runTest {
        val bench = Bench(this, simulated(quirks = SimulatedQuirks(disconnectAfter = 60)))
        bench.monitor.start()
        bench.monitor.state.first { it is ConnectionState.Reconnecting }
        bench.awaitConnected()
        assertTrue(ConnectionState.Reconnecting(1) in bench.states)
        assertFalse(bench.states.any { it is ConnectionState.Failed })
        val before = bench.latest.getValue("vehicle.speed").date
        advanceTimeBy(3.seconds)
        assertTrue(bench.latest.getValue("vehicle.speed").date > before)
    }

    /** It did open: that is not the same problem as an adapter that cannot be reached. */
    @Test
    fun reportsALinkLostDuringTheFirstConnection() = runTest {
        lateinit var adapter: ScriptedAdapter
        adapter = ScriptedAdapter { if (it == "ATH1") null.also { adapter.drop() } else ScriptedAdapter.setting(it) }
        val bench = Bench(this, adapter)
        bench.monitor.start()
        assertEquals(ConnectionState.Failed(ConnectionFailure.Lost), bench.monitor.state.first { it is ConnectionState.Failed })
    }

    /** The link takes no more bytes, and does not say so. */
    @Test
    fun reconnectsWhenTheLinkIsStuck() = runTest {
        val transport = StuckTransport(awake { "NO DATA" })
        val bench = Bench(this, transport)
        bench.monitor.start()
        advanceTimeBy(10.seconds)
        assertTrue(bench.isConnected)
        transport.isStuck = true
        advanceTimeBy(3.minutes)
        assertTrue(ConnectionState.Reconnecting(1) in bench.states)
        assertEquals(ConnectionState.Failed(ConnectionFailure.Lost), bench.monitor.state.value)
    }

    @Test
    fun givesUpWhenTheAdapterDoesNotComeBack() = runTest {
        val adapter = simulated(quirks = SimulatedQuirks(disconnectAfter = 40))
        var opened = 0
        val transport = object : AdapterTransport by adapter {
            override val incoming get() = adapter.incoming
            override suspend fun open() {
                if (opened++ > 0) throw java.io.IOException("Gone")
                adapter.open()
            }
        }
        val bench = Bench(this, transport)
        bench.monitor.start()
        assertEquals(ConnectionState.Failed(ConnectionFailure.Lost), bench.monitor.state.first { it is ConnectionState.Failed })
        assertEquals((1..8).toList(), bench.states.filterIsInstance<ConnectionState.Reconnecting>().map { it.attempt })
        assertTrue("$currentTime", currentTime.milliseconds in 1.minutes..3.minutes)
    }

    @Test
    fun stopsAndStartsAgain() = runTest {
        val bench = Bench(this, simulated())
        repeat(2) {
            bench.monitor.start()
            bench.awaitConnected()
            bench.monitor.stop()
            assertEquals(ConnectionState.Disconnected, bench.monitor.state.value)
            val time = currentTime
            advanceTimeBy(1.minutes)
            assertTrue(bench.spy.lines.none { it.time > time })
        }
    }

    /** The owner is still reading a question when the app disconnects. */
    @Test
    fun stopsWhileTheSessionIsLent() = runTest {
        val bench = Bench(this, simulated(SimulatedScenario.PARKED))
        bench.monitor.start()
        advanceTimeBy(10.seconds)
        val loan = backgroundScope.async {
            runCatching {
                bench.monitor.exclusive { session ->
                    delay(100.seconds)
                    session.readVoltage()
                }
            }
        }
        advanceTimeBy(1.seconds)
        val time = currentTime
        bench.monitor.stop()
        assertEquals(time, currentTime)
        assertEquals(ConnectionState.Disconnected, bench.monitor.state.value)
        assertTrue(loan.await().exceptionOrNull() is ElmError.Disconnected)
        assertTrue(bench.spy.lines.none { it.time > time })
    }

    /** A caller that was about to use the session must not put "connected" back on screen. */
    @Test
    fun staysDisconnectedWhateverIsUnderWay() = runTest {
        for (wait in 0L..2000L step 100) {
            val adapter = simulated(SimulatedScenario.ASLEEP)
            val bench = Bench(this, adapter)
            bench.monitor.start()
            advanceTimeBy(5.seconds)
            adapter.scenario = SimulatedScenario.PARKED
            val loan = backgroundScope.async { runCatching { bench.monitor.exclusive { it.readVoltage() } } }
            advanceTimeBy(wait)
            bench.monitor.stop()
            loan.await()
            advanceTimeBy(1.seconds)
            assertEquals(ConnectionState.Disconnected, bench.monitor.state.value)
            assertEquals("after $wait ms", ConnectionState.Disconnected, bench.states.last())
        }
    }

    @Test
    fun stopsWhileConnecting() = runTest {
        val bench = Bench(this, ScriptedAdapter { null }.apply { onInterrupt = null })
        bench.monitor.start()
        advanceTimeBy(1.seconds)
        val time = currentTime
        bench.monitor.stop()
        assertEquals(time, currentTime)
        assertEquals(ConnectionState.Disconnected, bench.monitor.state.value)
    }

    // Sleep

    @Test
    fun nothingIsAskedToASleepingVan() = runTest {
        val adapter = simulated(SimulatedScenario.ASLEEP)
        val bench = Bench(this, adapter)
        bench.monitor.start()
        bench.monitor.state.first { it == ConnectionState.VehicleAsleep }
        advanceTimeBy(5.minutes)
        assertEquals(emptyList<String>(), bench.vehicleLines(from = 0))
        val listening = bench.spy.lines.filter { it.text == "ATMA" }
        assertTrue("${listening.size}", listening.size in 24..30)

        adapter.scenario = SimulatedScenario.PARKED
        val wokeAt = currentTime
        bench.awaitConnected()
        assertTrue(currentTime - wokeAt <= 12_000)
        advanceTimeBy(5.seconds)
        assertEquals(VehicleActivity.READY, VehicleActivity.of(bench.latest, clock.now()))
    }

    @Test
    fun aVanThatFallsAsleepIsLeftAloneAfterThreeRounds() = runTest {
        val adapter = simulated(SimulatedScenario.PARKED)
        val bench = Bench(this, adapter)
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(30.seconds)
        adapter.scenario = SimulatedScenario.ASLEEP
        val asleepAt = currentTime
        bench.monitor.state.first { it == ConnectionState.VehicleAsleep }
        val foundAt = currentTime
        assertTrue("found after ${foundAt - asleepAt} ms", foundAt - asleepAt < 30_000)
        assertTrue(bench.vehicleLines(from = asleepAt).size <= 25)
        advanceTimeBy(2.minutes)
        assertEquals(emptyList<String>(), bench.vehicleLines(from = foundAt))
        assertTrue("old values are not current", bench.latest.values.none { it.signalId == "vehicle.speed" && it.isFresh(clock.now()) })
    }

    @Test
    fun anAdapterThatCannotListenAsksOneQuestionEveryThirtySeconds() = runTest {
        val adapter = simulated(SimulatedScenario.ASLEEP, quirks = SimulatedQuirks(refusedCommands = setOf("ATMA")))
        val bench = Bench(this, adapter)
        bench.monitor.start()
        bench.monitor.state.first { it == ConnectionState.VehicleAsleep }
        advanceTimeBy(121.seconds)
        val lines = bench.vehicleLines(from = 0)
        assertEquals(setOf("03222002"), lines.toSet())
        // Sent once each time, unlike any other request without an answer.
        assertEquals(5, lines.size)
        assertEquals(1, bench.spy.lines.count { it.text == "ATMA" })
        adapter.scenario = SimulatedScenario.PARKED
        bench.awaitConnected()
    }

    @Test
    fun anAdapterThatSleepsWithTheVanIsNotALostConnection() = runTest {
        var isDozing = false
        val adapter = simulated(scenario = SimulatedScenario.ASLEEP)
        // Its first answer after a pause is its greeting.
        val transport = InterceptingAdapter(adapter) { line ->
            if (line == "ATAR" && isDozing) "ELM327 v2.3".also { isDozing = false } else null
        }
        val bench = Bench(this, transport)
        bench.monitor.start()
        bench.monitor.state.first { it == ConnectionState.VehicleAsleep }
        val states = bench.states.size
        repeat(5) {
            isDozing = true
            advanceTimeBy(12.seconds)
            assertFalse("it was woken", isDozing)
        }
        assertEquals("the state did not move", states, bench.states.size)
        assertTrue(bench.spy.vehicleLines.isEmpty())
        adapter.scenario = SimulatedScenario.PARKED
        bench.awaitConnected()
    }

    /** The adapter sleeps too: its first answer after each pause is its greeting. */
    @Test
    fun neverAsksASleepingVanWhenTheAdapterRestarts() = runTest {
        val bench = Bench(this, ScriptedAdapter { if (it == "ATMA") "ELM327 v1.5" else ScriptedAdapter.setting(it) })
        bench.monitor.start()
        advanceTimeBy(1.minutes)
        assertEquals(ConnectionState.VehicleAsleep, bench.monitor.state.value)
        assertEquals(emptyList<String>(), bench.vehicleLines(from = 0))
        // Twice each time, every ten seconds.
        assertTrue(bench.spy.lines.count { it.text == "ATMA" } in 10..14)
    }

    /** An adapter that restarts at every request must not be asked again without end. */
    @Test
    fun sparesAnAdapterThatKeepsRestarting() = runTest {
        val bench = Bench(this, awake { "ELM327 v1.5" })
        bench.monitor.start()
        advanceTimeBy(5.minutes)
        assertTrue(bench.isConnected)
        // Three tries for each computer, then less and less often.
        val count = bench.vehicleLines(from = 0).size
        assertTrue("$count", count in 9..60)
    }

    /** A damaged answer is still an answer: the van is not asleep. */
    @Test
    fun hearsTheVanInDamagedAnswers() = runTest {
        val bench = Bench(this, awake { "BUFFER FULL" })
        bench.monitor.start()
        advanceTimeBy(1.minutes)
        assertTrue(bench.isConnected)
        assertTrue(MonitorEvent.EcuAnswered("evc") in bench.events)
        // Only what was heard: no damaged answer becomes a value.
        val heard = definition.broadcasts.flatMap { it.signals }.map { it.id }.toSet()
        assertTrue(bench.latest.isNotEmpty())
        assertEquals(emptySet<String>(), bench.latest.keys - heard)
        assertEquals("the van is not looked for again", 1, bench.spy.lines.count { it.text == "ATAR" })
        assertFalse(ConnectionState.VehicleAsleep in bench.states)
    }

    /** The owner opens the console while the van sleeps: the adapter answers, the van is left alone. */
    @Test
    fun lendsTheSessionOfASleepingVanWithoutItsNetwork() = runTest {
        val adapter = simulated(SimulatedScenario.ASLEEP)
        val bench = Bench(this, adapter)
        bench.monitor.start()
        advanceTimeBy(5.seconds)
        assertEquals(ConnectionState.VehicleAsleep, bench.monitor.state.value)
        val evc = Protocol.ecu("evc")
        val refusal = runCatching { bench.monitor.exclusive { it.request(evc, hex("222002")) } }.exceptionOrNull()
        assertTrue("$refusal", refusal is ElmError.VehicleAsleep)
        assertEquals(12.6, bench.monitor.exclusive { it.readVoltage() }!!, 0.0)
        assertEquals(emptyList<String>(), bench.vehicleLines(from = 0))
        // It is listened to first, so a van that just woke up can be asked at once.
        adapter.scenario = SimulatedScenario.PARKED
        assertEquals(DiagnosticReply.Positive(hex("0E10")), bench.monitor.exclusive { it.request(evc, hex("222002")) })
        advanceTimeBy(1.seconds)
        assertTrue(bench.isConnected)
    }

    /** The van can fall asleep while the app is in the background. */
    @Test
    fun listensBeforeLendingThePausedSession() = runTest {
        val adapter = simulated(SimulatedScenario.PARKED)
        val bench = Bench(this, adapter)
        bench.monitor.start()
        advanceTimeBy(10.seconds)
        bench.monitor.pause()
        advanceTimeBy(1.seconds)
        adapter.scenario = SimulatedScenario.ASLEEP
        val time = currentTime
        val refusal = runCatching {
            bench.monitor.exclusive { it.request(Protocol.ecu("evc"), hex("222002")) }
        }.exceptionOrNull()
        assertTrue("$refusal", refusal is ElmError.VehicleAsleep)
        assertEquals(emptyList<String>(), bench.vehicleLines(from = time))
    }

    @Test
    fun aRestartOfTheAdapterCostsOneRequest() = runTest {
        var mustRestart = false
        val transport = InterceptingAdapter(simulated()) { line ->
            if (line.startsWith("03222003") && mustRestart) "ELM327 v2.3".also { mustRestart = false } else null
        }
        val bench = Bench(this, transport)
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(10.seconds)
        val states = bench.states.size
        mustRestart = true
        advanceTimeBy(10.seconds)
        assertFalse(mustRestart)
        assertEquals(2, bench.spy.lines.count { it.text == "ATZ" })
        assertTrue(bench.latest.getValue(SignalIds.SPEED).isFresh(clock.now()))
        assertEquals("the state did not move", states, bench.states.size)
    }

    // Requests

    @Test
    fun aRequestTheVanDoesNotHaveIsReportedOnceAndForgotten() = runTest {
        val transport = InterceptingAdapter(simulated()) { if (it == "03223451") "7EC037F2231AAAAAAAA" else null }
        val bench = Bench(this, transport)
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(1.minutes)
        assertEquals(ReadingStatus.UNSUPPORTED, bench.latest.getValue("vehicle.range").status)
        assertFalse(bench.latest.getValue("vehicle.range").isFresh(clock.now()))
        assertEquals(1, bench.spy.vehicleLines.count { it.text.startsWith("03223451") })
    }

    /** Busy for a moment is not a version: it is asked again, less and less often. */
    @Test
    fun aBusyComputerIsNotAnUnknownOne() = runTest {
        val bench = Bench(this, InterceptingAdapter(simulated(SimulatedScenario.PARKED)) { line ->
            "7BB037F2121AAAAAAAA".takeIf { line == "022180" }
        })
        bench.monitor.start()
        advanceTimeBy(2.minutes)
        assertTrue(bench.isConnected)
        assertTrue(bench.events.none { it is MonitorEvent.Layout && it.ecuId == "lbc" })
        assertTrue(bench.spy.lines.count { it.text == "022180" } in 4..10)
    }

    /** The length of an answer tells its layout: another one must not leave the old value on screen. */
    @Test
    fun showsNoValueWithoutAUsableAnswer() = runTest {
        for (answer in listOf("7EC0462200311AAAAAA", "7EC037F2222AAAAAAAA")) {
            val bench = Bench(this, InterceptingAdapter(simulated()) { line ->
                answer.takeIf { line == "03222003" || line == "032220031" }
            })
            bench.monitor.start()
            advanceTimeBy(10.seconds)
            val speed = bench.latest.getValue(SignalIds.SPEED)
            assertEquals(answer, ReadingStatus.INVALID, speed.status)
            assertNull(speed.value)
            assertTrue(VehicleActivity.of(bench.monitor.readings.value, clock.now()) != VehicleActivity.DRIVING)
            bench.monitor.stop()
        }
    }

    /** The power must not stay on screen when the voltage it comes from is no longer known. */
    @Test
    fun withdrawsACalculatedValueAtOnce() = runTest {
        val bench = Bench(this, awake { line ->
            when (line) {
                // 360 V, then the raw value that means "not available".
                "03223203", "032232031" -> if (currentTime < 20_000) "7EC0562320302D0AAAA" else "7EC056232030000AAAA"
                "03223204", "032232041" -> "7EC056232047FD8AAAA"
                else -> "7EC037F2231AAAAAAAA"
            }
        })
        bench.monitor.start()
        advanceTimeBy(19.seconds)
        assertEquals(3.6, bench.latest.getValue(DerivedValues.POWER).value!!, 1e-9)
        advanceTimeBy(4.seconds)
        val power = bench.latest.getValue(DerivedValues.POWER)
        assertEquals(ReadingStatus.INVALID, power.status)
        assertNull(power.value)
        assertEquals(power, bench.monitor.readings.value[DerivedValues.POWER])
    }

    @Test
    fun theDemandCanChangeAtAnyTime() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(10.seconds)
        assertNull(bench.latest["motor.speed"])
        bench.monitor.setDemand(setOf("motor.speed", DerivedValues.CELL_MIN))
        advanceTimeBy(1.seconds)
        assertTrue(bench.latest.getValue("motor.speed").value!! > 0)
        assertTrue("a derived value brings its inputs", "cell.96" in bench.latest)
        assertTrue(bench.vehicleLines(from = 0).any { it.startsWith("03222242") })
        bench.monitor.setDemand(emptySet())
        advanceTimeBy(1.seconds)
        val time = currentTime
        advanceTimeBy(1.minutes)
        assertTrue(bench.vehicleLines(from = time).none { it.startsWith("03222242") })
    }

    // Background and exclusive use

    @Test
    fun nothingIsSentWhilePaused() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(5.seconds)
        bench.monitor.pause()
        advanceTimeBy(1.seconds)
        val time = currentTime
        advanceTimeBy(10.minutes)
        assertTrue(bench.spy.lines.none { it.time >= time })
        bench.monitor.resume()
        advanceTimeBy(2.seconds)
        val resumed = bench.spy.lines.filter { it.time >= time }.map { it.text }
        assertTrue("the van is looked for first", resumed.indexOf("ATMA") < resumed.indexOfFirst { it.startsWith("0322") })
    }

    @Test
    fun nothingIsSentAfterAPauseWhileTheSessionIsLent() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        advanceTimeBy(10.seconds)
        val loan = backgroundScope.async { bench.monitor.exclusive { delay(5.seconds) } }
        advanceTimeBy(1.seconds)
        val time = currentTime
        bench.monitor.pause()
        loan.await()
        advanceTimeBy(1.minutes)
        assertEquals(emptyList<String>(), bench.spy.lines.filter { it.time >= time }.map { it.text })
    }

    @Test
    fun pollingWaitsForAnExclusiveBlock() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(5.seconds)
        var start = 0L
        var end = 0L
        bench.monitor.exclusive { session ->
            start = currentTime
            delay(20.seconds)
            assertTrue(session.request(Protocol.ecu("hvac"), hex("2180")) is DiagnosticReply.Positive)
            end = currentTime
        }
        assertEquals(listOf("022180"), bench.spy.vehicleLines.filter { it.time in start until end }.map { it.text })
        advanceTimeBy(2.seconds)
        assertTrue(bench.vehicleLines(from = end).isNotEmpty())
    }

    @Test
    fun exclusiveUseNeedsAConnection() = runTest {
        val bench = Bench(this, simulated())
        val error = runCatching { bench.monitor.exclusive { it.readVoltage() } }.exceptionOrNull()
        assertTrue(error is ElmError.Disconnected)
    }

    @Test
    fun aCancelledExclusiveBlockGivesTheSessionBack() = runTest {
        val bench = Bench(this, simulated())
        bench.monitor.start()
        bench.awaitConnected()
        val scan = backgroundScope.async { bench.monitor.exclusive { FaultScanner(it, definition, clock).scan(Protocol.ze33, isDemo = false) } }
        advanceTimeBy(300)
        scan.cancelAndJoin()
        val time = currentTime
        advanceTimeBy(5.seconds)
        assertTrue(bench.vehicleLines(from = time).size > 10)
        assertTrue(bench.latest.getValue("vehicle.speed").isFresh(clock.now()))
    }

    // Quirks

    @Test
    fun survivesADifficultAdapter() = runTest {
        val quirks = SimulatedQuirks(
            refusedCommands = setOf("ATS0", "ATAL", "ATAT1", "ATST", "ATCAF0", "AT@1", "ATRV"),
            insertSpaces = true,
            echo = true,
            chunkSize = 3,
            latency = 60.milliseconds,
        )
        val bench = Bench(this, simulated(quirks = quirks))
        bench.monitor.setDemand(setOf("cell"))
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(30.seconds)
        val info = (bench.monitor.state.value as ConnectionState.Connected).adapter
        assertTrue(info.addsLengthByte)
        assertTrue(bench.latest.getValue("vehicle.speed").isFresh(clock.now()))
        assertTrue(bench.latest.getValue("cell.96").isFresh(clock.now()))
    }

    @Test
    fun aLongAnswerWithAMissingFrameGivesNothing() = runTest {
        val bench = Bench(this, simulated(quirks = SimulatedQuirks(dropConsecutiveFrame = true)))
        bench.monitor.setDemand(setOf("cell"))
        bench.monitor.start()
        bench.awaitConnected()
        advanceTimeBy(30.seconds)
        assertEquals(emptyList<String>(), bench.latest.keys.filter { it.startsWith("cell.") || it == "vehicle.vin" })
        assertTrue(bench.latest.getValue("vehicle.speed").isFresh(clock.now()))
    }

    private companion object {
        const val DEMO_VIN = "VF1DEMO0000000000"
        const val HEARD = "6540000008C2D000000"
    }
}
