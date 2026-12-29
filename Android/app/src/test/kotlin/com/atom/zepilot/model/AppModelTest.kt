package com.atom.zepilot.model

import com.atom.zepilot.MemoryPreferences
import com.atom.zepilot.Protocol
import com.atom.zepilot.core.AdapterTransport
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.core.ConsoleRefusal
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.RecordingStore
import com.atom.zepilot.core.RefreshRate
import com.atom.zepilot.core.SimulatedAdapter
import com.atom.zepilot.core.SimulatedScenario
import com.atom.zepilot.core.VehicleActivity
import com.atom.zepilot.ui.battery.batteryDemand
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The whole app without its screens, on the simulated van and in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    /** Remembers what goes through it, and whether it is open. */
    private class SpyTransport(private val inner: AdapterTransport, private val now: () -> Long) : AdapterTransport by inner {
        val lines = mutableListOf<Pair<Long, String>>()
        var isOpen = false
            private set

        /** Requests to the van, without the settings of the adapter. */
        fun requests(since: Long = 0) = lines.filter { (time, line) -> time >= since && line.first().isDigit() }.map { it.second }

        override val incoming get() = inner.incoming

        override suspend fun open() {
            inner.open()
            isOpen = true
        }

        override suspend fun write(bytes: ByteArray) {
            val line = String(bytes, Charsets.ISO_8859_1).trim()
            if (line.isNotEmpty()) lines += now() to line
            inner.write(bytes)
        }

        override suspend fun close() {
            isOpen = false
            inner.close()
        }
    }

    /** An app whose Bluetooth and Wi-Fi adapters are plugged into the simulated van. */
    private inner class Bench(val scope: TestScope, var scenario: SimulatedScenario = SimulatedScenario.PARKED) {
        private val clock = EngineClock { START.plusMillis(scope.currentTime) }
        val settings = AppSettings(MemoryPreferences()).apply { isWelcomeDone = true }
        val opened = mutableListOf<SpyTransport>()
        var failure: LinkProblem? = null
        var isReady = true
        val app = AppModel(
            Protocol.definition, Protocol.adapters, settings,
            RecordingStore(folder.root, Protocol.definition, StandardTestDispatcher(scope.testScheduler)),
            transports = object : TransportFactory {
                override fun create(choice: AdapterChoice): AdapterTransport {
                    val van = SimulatedAdapter(Protocol.definition, Protocol.ze33, scenario, clock = clock)
                    return SpyTransport(Failing(van), scope::currentTime).also { opened += it }
                }

                override fun isReady(choice: AdapterChoice) = isReady
            },
            scope = scope.backgroundScope,
            engineScope = scope.backgroundScope,
            clock = clock,
        )

        private inner class Failing(private val inner: AdapterTransport) : AdapterTransport by inner {
            override val incoming get() = inner.incoming

            override suspend fun open() {
                assertTrue("an adapter accepts a single client", opened.none { it.isOpen })
                failure?.let { throw LinkException(it) }
                inner.open()
            }
        }

        fun wait(duration: Duration) {
            scope.advanceTimeBy(duration)
            scope.runCurrent()
        }

        fun connect(choice: AdapterChoice = VLINK) {
            app.connect(choice)
            wait(5.seconds)
            assertTrue("${app.connection}", app.isConnected)
        }

        /** The owner looks at something else for a while. */
        fun leaveAndComeBack() {
            app.enterBackground()
            wait(1.minutes)
            app.enterForeground()
            wait(5.seconds)
        }

        fun value(id: String) = app.signals[id].value
    }

    // Connection

    @Test
    fun showsTheValuesOfTheVan() = runTest {
        val bench = Bench(this, SimulatedScenario.DRIVING)
        val app = bench.app
        assertEquals(ConnectionState.Disconnected, app.connection)
        app.connect(VLINK)
        assertTrue(app.connection is ConnectionState.Connecting)
        bench.wait(5.seconds)
        assertTrue(app.isConnected)
        assertEquals(VehicleActivity.DRIVING, app.activity)
        assertNotNull(bench.value("battery.soc"))
        assertNotNull(bench.value("vehicle.speed"))
        assertNotNull(app.adapterInfo)
        assertFalse(app.isDemo)
        assertFalse("still asking", app.isVanKnown)
        assertEquals(VLINK, bench.settings.lastAdapter)
        bench.wait(20.seconds)
        assertTrue(app.isVanKnown)
        assertEquals("lbc.lg", app.layouts["lbc"])
        assertTrue("lbc" in app.answeringEcus)
    }

    @Test
    fun saysNothingOfAComputerNobodyAsked() = runTest {
        val bench = Bench(this, SimulatedScenario.PARKED)
        val app = bench.app
        val computers = app.definition.ecus
        assertTrue(computers.all { app.hasAnswered(it) == null })
        bench.connect()
        assertEquals(app.answeringEcus.toSet(), computers.filter { app.hasAnswered(it) == true }.map { it.id }.toSet())
        assertTrue("none was found silent", computers.none { app.hasAnswered(it) == false })
        app.faults.scan()
        bench.wait(1.minutes)
        for (report in app.faults.report!!.results) {
            assertEquals(report.ecu.id, report.result != EcuScanResult.NoAnswer, app.hasAnswered(report.ecu))
        }
        app.disconnect()
        bench.wait(1.seconds)
        assertTrue("nobody is there to answer", computers.all { app.hasAnswered(it) == null })
    }

    @Test
    fun forgetsEverythingOnceDisconnected() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.app.disconnect()
        bench.wait(1.seconds)
        assertEquals(ConnectionState.Disconnected, bench.app.connection)
        assertNull("an old value is never shown as the present one", bench.value("battery.soc"))
        assertEquals(VehicleActivity.UNKNOWN, bench.app.activity)
        assertFalse(bench.opened.single().isOpen)
        val sent = bench.opened.single().lines.size
        bench.wait(1.minutes)
        assertEquals(sent, bench.opened.single().lines.size)
    }

    @Test
    fun closesAConnectionBeforeTheNext() = runTest {
        val bench = Bench(this)
        bench.app.connect(VLINK)
        bench.wait(1.seconds)
        bench.app.connect(WIFI)
        bench.app.connect(VLINK)
        bench.wait(5.seconds)
        assertTrue(bench.app.isConnected)
        assertEquals(1, bench.opened.count { it.isOpen })
        assertTrue(bench.opened.last().isOpen)
        assertEquals(VLINK, bench.app.choice)
    }

    @Test
    fun saysWhyAnAdapterCannotBeReached() = runTest {
        val bench = Bench(this)
        bench.failure = LinkProblem.WifiUnreachable("192.168.0.10:35000")
        bench.app.connect(WIFI)
        bench.wait(1.minutes)
        assertTrue("${bench.app.connection}", bench.app.connection is ConnectionState.Failed)
        assertEquals(bench.failure, bench.app.problem)
        assertNull("never reached", bench.settings.lastAdapter)
        bench.failure = null
        bench.app.reconnect()
        bench.wait(5.seconds)
        assertTrue(bench.app.isConnected)
        assertNull(bench.app.problem)
    }

    @Test
    fun theDemoIsNeverRemembered() = runTest {
        val bench = Bench(this)
        bench.connect(AdapterChoice.Demo(SimulatedScenario.CHARGING))
        assertTrue(bench.app.isDemo)
        assertNull(bench.settings.lastAdapter)
        assertEquals("no real adapter was opened", 0, bench.opened.size)
        assertEquals(VehicleActivity.CHARGING, bench.app.activity)
        bench.wait(1.minutes)
        assertTrue(bench.app.chargedEnergy!! > 0)
    }

    @Test
    fun theDemoVanFollowsTheSettings() = runTest {
        val bench = Bench(this)
        bench.connect(AdapterChoice.Demo(SimulatedScenario.PARKED))
        bench.wait(20.seconds)
        assertEquals("lbc.lg", bench.app.layouts["lbc"])
        bench.app.change(Protocol.ze22)
        bench.wait(25.seconds)
        assertEquals("lbc.aesc", bench.app.layouts["lbc"])
    }

    @Test
    fun leavesAVanAsleepAlone() = runTest {
        val bench = Bench(this, SimulatedScenario.ASLEEP)
        bench.app.connect(VLINK)
        bench.wait(1.minutes)
        assertEquals(ConnectionState.VehicleAsleep, bench.app.connection)
        assertEquals(emptyList<String>(), bench.opened.single().requests())
        assertNotNull("the adapter itself answers", bench.app.adapterInfo)
        bench.app.faults.scan()
        bench.wait(5.seconds)
        assertEquals(VanProblem.ASLEEP, bench.app.faults.problem)
        assertEquals(emptyList<String>(), bench.opened.single().requests())
    }

    // In the background

    @Test
    fun sendsNothingInTheBackground() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.app.faults.scan()
        bench.wait(1.seconds)
        bench.app.enterBackground()
        bench.wait(1.seconds)
        val from = currentTime
        bench.app.console.send("2103", Protocol.definition.ecus.first())
        bench.wait(5.minutes)
        assertEquals(emptyList<String>(), bench.opened.single().requests(since = from))
        assertEquals(VanProblem.INTERRUPTED, bench.app.faults.problem)
        assertEquals(ConsoleOutcome.Failed(VanProblem.INTERRUPTED), bench.app.console.entries.single().outcome)
    }

    @Test
    fun showsNoOldValueWhenItComesBack() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.app.enterBackground()
        bench.wait(10.minutes)
        bench.app.enterForeground()
        assertNull("before anything is read again", bench.value("battery.soc"))
        bench.wait(10.seconds)
        assertNotNull(bench.value("battery.soc"))
    }

    @Test
    fun triesTheLastAdapterAgainWhenItComesBackAfterAFailure() = runTest {
        val bench = Bench(this)
        bench.settings.remember(VLINK)
        bench.failure = LinkProblem.BluetoothOff
        bench.app.connectAutomatically()
        bench.wait(5.seconds)
        assertTrue("${bench.app.connection}", bench.app.connection is ConnectionState.Failed)
        bench.failure = null

        bench.settings.connectsAutomatically = false
        bench.leaveAndComeBack()
        assertTrue("the owner does not want it", bench.app.connection is ConnectionState.Failed)
        bench.settings.connectsAutomatically = true
        bench.isReady = false
        bench.leaveAndComeBack()
        assertTrue("Bluetooth would have to be asked for", bench.app.connection is ConnectionState.Failed)
        assertEquals(1, bench.opened.size)

        bench.isReady = true
        bench.leaveAndComeBack()
        assertTrue("${bench.app.connection}", bench.app.isConnected)
        assertEquals(VLINK, bench.app.choice)

        val other = AdapterChoice.Wifi("192.168.0.10", 35000, null)
        bench.failure = LinkProblem.BluetoothOff
        bench.app.connect(other)
        bench.wait(5.seconds)
        bench.leaveAndComeBack()
        assertEquals("the owner is trying another adapter", other, bench.app.choice)
        assertTrue(bench.app.connection is ConnectionState.Failed)
    }

    @Test
    fun keepsTheReportUntilTheNextConnectionWorks() = runTest {
        val bench = Bench(this)
        val app = bench.app
        bench.connect()
        app.faults.scan()
        bench.wait(1.minutes)
        val report = app.faults.report
        assertNotNull(report)
        app.disconnect()
        bench.failure = LinkProblem.BluetoothOff
        app.connect(VLINK)
        bench.wait(5.seconds)
        assertTrue("${app.connection}", app.connection is ConnectionState.Failed)
        assertEquals("nothing new was read", report, app.faults.report)
        bench.failure = null
        bench.connect()
        assertNull("it may be another van", app.faults.report)
    }

    @Test
    fun staysDisconnectedWhenItComesBack() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.app.disconnect()
        bench.leaveAndComeBack()
        assertEquals("chosen by the owner", ConnectionState.Disconnected, bench.app.connection)
        bench.connect(AdapterChoice.Demo(SimulatedScenario.PARKED))
        bench.app.disconnect()
        bench.leaveAndComeBack()
        assertEquals("the demo neither", ConnectionState.Disconnected, bench.app.connection)
        assertEquals(1, bench.opened.size)
    }

    // What the screens ask for

    @Test
    fun theBatteryScreenReadsAllThatItsReportLists() = runTest {
        val bench = Bench(this)
        val app = bench.app
        bench.connect()
        app.demand.set(this, batteryDemand(app.values))
        bench.wait(2.minutes)
        val listed = app.values.of(ValueCategory.BATTERY).filter { !it.isArray && it.isProvided(app.layouts) }
        assertEquals(emptyList<String>(), listed.map { it.id }.filter { bench.value(it) == null })
    }

    @Test
    fun readsWhatTheScreensShow() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.wait(10.seconds)
        assertNull(bench.value("cell.96"))
        bench.app.demand.set(this, setOf("cell"))
        bench.wait(10.seconds)
        assertNotNull(bench.value("cell.96"))
        bench.app.demand.remove(this)
        bench.wait(5.minutes)
        assertNull("no longer read, so no longer present", bench.value("cell.96"))
        assertTrue(bench.app.signals["cell.96"].hasAnswered)
    }

    @Test
    fun keepsTheLastMinutes() = runTest {
        val bench = Bench(this, SimulatedScenario.DRIVING)
        bench.connect()
        bench.wait(15.minutes)
        val history = bench.app.signals["vehicle.speed"].history
        val now = START.plusMillis(currentTime)
        assertTrue("${history.size}", history.size > 100)
        assertTrue(history.first().date >= now - SignalStore.HISTORY.plusSeconds(5))
        assertEquals(history, history.sortedBy { it.date })
    }

    @Test
    fun aSlowRateSendsLess() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.wait(1.minutes)
        fun countOfAMinute(): Int {
            val from = currentTime
            bench.wait(1.minutes)
            return bench.opened.single().requests(since = from).size
        }
        val normal = countOfAMinute()
        bench.app.change(RefreshRate.SLOW)
        bench.wait(10.seconds)
        val slow = countOfAMinute()
        assertTrue("$slow of $normal", slow < normal)
        assertEquals(RefreshRate.SLOW, bench.settings.refreshRate)
    }

    // Faults

    @Test
    fun scansTheFaults() = runTest {
        val bench = Bench(this)
        bench.connect()
        val faults = bench.app.faults
        faults.scan()
        bench.wait(1.seconds)
        assertNotNull(faults.progress)
        bench.wait(1.minutes)
        assertNull(faults.progress)
        val fault = faults.report!!.faults.first()
        assertSame(fault, faults.fault(fault.ecuId, fault.codeText))
        assertFalse(faults.report!!.isDemo)
        bench.app.disconnect()
        bench.wait(1.seconds)
        assertNotNull("the owner can still read it", faults.report)
        bench.connect()
        assertNull("it may be another van", faults.report)
    }

    @Test
    fun theReportOfTheDemoSaysSo() = runTest {
        val bench = Bench(this)
        bench.connect(AdapterChoice.Demo(SimulatedScenario.PARKED))
        bench.app.faults.scan()
        bench.wait(1.minutes)
        assertTrue(bench.app.faults.report!!.isDemo)
    }

    @Test
    fun aCancelledScanChangesNothing() = runTest {
        val bench = Bench(this)
        bench.connect()
        val faults = bench.app.faults
        faults.scan()
        bench.wait(1.seconds)
        faults.cancel()
        bench.wait(5.seconds)
        assertNull(faults.progress)
        assertNull(faults.report)
        assertNull(faults.problem)
        assertNotNull("the values come back", bench.value("battery.soc"))
        faults.scan()
        bench.wait(1.minutes)
        assertNotNull(faults.report)
    }

    @Test
    fun clearsOnlyAfterTheChecksAndTheOwner() = runTest {
        val bench = Bench(this)
        bench.connect()
        val app = bench.app
        app.faults.scan()
        bench.wait(1.minutes)
        val ecu = app.faults.report!!.faults.map { Protocol.definition.ecu(it.ecuId)!! }.first { it.faults(app.layouts[it.id])?.clear != null }
        app.faults.openClearing(ecu, app.layouts[ecu.id])
        val flow = app.faults.clearing!!
        assertEquals(ClearFlow.Step.Introduction, flow.step)
        fun clearings() = bench.opened.single().requests().count { "14FF" in it }

        flow.check()
        bench.wait(5.seconds)
        val checked = flow.step as ClearFlow.Step.Checked
        assertEquals(Protocol.definition.clearChecks.size, checked.checks.size)
        assertEquals("nothing left yet", 0, clearings())
        val authorization = checked.authorization!!
        flow.clear(authorization)
        flow.clear(authorization)
        bench.wait(10.seconds)
        assertTrue((flow.step as ClearFlow.Step.Done).result.accepted)
        assertEquals("once only", 1, clearings())
        assertEquals("the report follows", emptyList<String>(), app.faults.report!!.faults.filter { it.ecuId == ecu.id }.map { it.codeText })
    }

    @Test
    fun aClearingNotConfirmedInTimeIsNotSent() = runTest {
        val bench = Bench(this)
        bench.connect()
        bench.app.faults.openClearing(Protocol.definition.ecu("lbc")!!, "lbc.lg")
        val flow = bench.app.faults.clearing!!
        flow.check()
        bench.wait(5.seconds)
        val authorization = (flow.step as ClearFlow.Step.Checked).authorization!!
        bench.wait(30.seconds)
        assertEquals(ClearFlow.Step.Stopped(ClearFlow.Reason.Expired), flow.step)
        flow.clear(authorization)
        bench.wait(10.seconds)
        assertEquals(ClearFlow.Step.Stopped(ClearFlow.Reason.Expired), flow.step)
        assertEquals(0, bench.opened.single().requests().count { "14FF" in it })
    }

    @Test
    fun clearsNothingWhileDriving() = runTest {
        val bench = Bench(this, SimulatedScenario.DRIVING)
        bench.connect()
        bench.app.faults.openClearing(Protocol.definition.ecu("lbc")!!, "lbc.lg")
        val flow = bench.app.faults.clearing!!
        flow.check()
        bench.wait(5.seconds)
        assertNull((flow.step as ClearFlow.Step.Checked).authorization)
        assertEquals(0, bench.opened.single().requests().count { "14FF" in it })
    }

    // Console and identification

    @Test
    fun theConsoleOnlyReads() = runTest {
        val bench = Bench(this)
        bench.connect()
        val console = bench.app.console
        val lbc = Protocol.definition.ecu("lbc")!!
        for (line in listOf("14FFFFFF", "2E 01 02", "ATSH 79B")) console.send(line, lbc)
        assertTrue(console.entries.all { it.outcome is ConsoleOutcome.RefusedByApp })
        assertEquals(ConsoleRefusal.WritesToTheVan(0x14), (console.entries.last().outcome as ConsoleOutcome.RefusedByApp).reason)
        console.send("21 03", lbc)
        assertTrue(console.isSending)
        bench.wait(2.seconds)
        assertFalse(console.isSending)
        assertTrue("${console.entries.first()}", (console.entries.first().outcome as ConsoleOutcome.Reply).text.isNotEmpty())
        console.send("ATI", lbc)
        bench.wait(2.seconds)
        assertNull("the adapter answered, not the computer", console.entries.first().ecu)
        assertEquals(listOf(5, 4, 3, 2, 1), console.entries.map { it.id })
    }

    @Test
    fun identifiesAComputer() = runTest {
        val bench = Bench(this)
        bench.connect()
        val lbc = Protocol.definition.ecu("lbc")!!
        val identifications = bench.app.identifications
        assertNull(identifications.state(lbc))
        identifications.read(lbc)
        assertEquals(IdentificationsModel.State.Reading, identifications.state(lbc))
        bench.wait(5.seconds)
        assertTrue("${identifications.state(lbc)}", identifications.state(lbc) is IdentificationsModel.State.Known)
    }

    // Recordings

    @Test
    fun recordsADrive() = runTest {
        val bench = Bench(this, SimulatedScenario.DRIVING)
        bench.connect(AdapterChoice.Demo(SimulatedScenario.DRIVING))
        val recorder = bench.app.recorder
        assertEquals(emptyList<Any>(), recorder.recordings)
        bench.app.startRecording()
        bench.wait(60.seconds)
        assertTrue(recorder.isRecording)
        assertEquals(60, recorder.progress!!.elapsedSeconds)
        assertTrue(recorder.progress!!.summary.distance!! > 0)
        bench.app.disconnect()
        assertFalse(recorder.isRecording)
        bench.wait(1.seconds)
        val recording = recorder.recordings!!.single()
        assertTrue("made with the demo", recording.isDemo)
        assertEquals(61, recorder.load(recording.id)!!.table.rows.size)
        recorder.rename(recording.id, "To work")
        bench.wait(1.seconds)
        assertEquals("To work", recorder.recordings!!.single().name)
        recorder.delete(recording.id)
        bench.wait(1.seconds)
        assertEquals(emptyList<Any>(), recorder.recordings)
        assertFalse(recorder.hasFailed)
    }

    @Test
    fun aRecordingHasAHoleForTheBackground() = runTest {
        val bench = Bench(this, SimulatedScenario.DRIVING)
        bench.connect()
        bench.app.startRecording()
        bench.wait(10.seconds)
        bench.app.enterBackground()
        bench.wait(60.seconds)
        bench.app.enterForeground()
        bench.wait(10.seconds)
        bench.app.recorder.stop()
        bench.wait(1.seconds)
        val recorder = bench.app.recorder
        val rows = recorder.load(recorder.recordings!!.single().id)!!.table.rows
        assertTrue("${rows.size}", rows.size in 18..23)
    }

    @Test
    fun saysThatThePhoneCannotWrite() = runTest {
        val bench = Bench(this)
        bench.connect()
        folder.root.deleteRecursively()
        folder.root.writeText("a file where the folder should be")
        bench.app.startRecording()
        bench.wait(1.seconds)
        assertTrue(bench.app.recorder.hasFailed)
        assertFalse(bench.app.recorder.isRecording)
        bench.app.recorder.forgetFailure()
        assertFalse("said once", bench.app.recorder.hasFailed)
    }

    // Welcome

    @Test
    fun theWelcomeIsShownOnce() = runTest {
        val bench = Bench(this)
        assertFalse(bench.app.showsWelcome)
        bench.settings.isWelcomeDone = false
        val second = AppModel(
            Protocol.definition, Protocol.adapters, bench.settings, RecordingStore(folder.root, Protocol.definition),
            { error("nothing connects by itself") }, backgroundScope, backgroundScope,
        )
        assertTrue(second.showsWelcome)
        second.finishWelcome()
        assertFalse(second.showsWelcome)
        assertTrue(bench.settings.isWelcomeDone)
    }

    private companion object {
        val START: Instant = Instant.parse("2026-01-01T12:00:00Z")
        val VLINK = AdapterChoice.Bluetooth("AA:BB:CC:DD:EE:FF", "IOS-Vlink")
        val WIFI = AdapterChoice.Wifi("192.168.0.10", 35000, null)
    }
}
