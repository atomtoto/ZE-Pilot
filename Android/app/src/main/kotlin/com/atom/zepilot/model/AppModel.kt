package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.AdapterCatalog
import com.atom.zepilot.core.AdapterInfo
import com.atom.zepilot.core.AdapterLogEntry
import com.atom.zepilot.core.ConnectionState
import com.atom.zepilot.core.ConnectionStep
import com.atom.zepilot.core.DerivedValues
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.EcuScanResult
import com.atom.zepilot.core.ElmError
import com.atom.zepilot.core.ElmSession
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.MonitorEvent
import com.atom.zepilot.core.Reading
import com.atom.zepilot.core.RecordingStore
import com.atom.zepilot.core.RefreshRate
import com.atom.zepilot.core.SimulatedAdapter
import com.atom.zepilot.core.VehicleActivity
import com.atom.zepilot.core.VehicleDefinition
import com.atom.zepilot.core.VehicleMonitor
import com.atom.zepilot.core.VehicleVariant
import java.time.Instant
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The state of the whole app. It owns the settings and the connection, and turns what the engine
 * reports into state the screens follow.
 *
 * Everything here runs on the main thread. [engineScope] is where the engine works.
 */
class AppModel(
    val definition: VehicleDefinition,
    val adapters: AdapterCatalog,
    val settings: AppSettings,
    recordings: RecordingStore,
    private val transports: TransportFactory,
    private val scope: CoroutineScope,
    private val engineScope: CoroutineScope,
    private val clock: EngineClock = EngineClock.System,
) : VanAccess {
    val values = ValueCatalog(definition)
    val signals = SignalStores()
    val demand = DemandRegistry { link?.monitor?.setDemand(it) }

    var connection: ConnectionState by mutableStateOf(ConnectionState.Disconnected)
        private set

    /** The adapter in use, or the one of the connection that failed. */
    var choice: AdapterChoice? by mutableStateOf(null)
        private set

    /** Whether the adapter of this connection answered. */
    private var hasStarted = false

    /** Says more about a failed connection than the engine can. */
    var problem: LinkProblem? by mutableStateOf(null)
        private set

    var activity: VehicleActivity by mutableStateOf(VehicleActivity.UNKNOWN)
        private set

    /** kWh charged since the connection. */
    var chargedEnergy: Double? by mutableStateOf(null)
        private set

    /** What the adapter said about itself. */
    var adapterInfo: AdapterInfo? by mutableStateOf(null)
        private set

    /** The van had the time to give all it has: a value it never gave is one it does not have. */
    var isVanKnown: Boolean by mutableStateOf(false)
        private set

    private val foundLayouts = mutableStateMapOf<String, String?>()

    /** Versions found so far, by computer. */
    val layouts: Layouts get() = foundLayouts

    private val answered = mutableStateSetOf<String>()

    /** Computers that answered at least once on this connection. */
    val answeringEcus: Set<String> get() = answered

    /** Whether [ecu] answered anything on this connection. Null when nobody asked it, or no one can any more. */
    fun hasAnswered(ecu: EcuDefinition): Boolean? = when {
        !isLive -> null
        ecu.id in answered || identifications.state(ecu) is IdentificationsModel.State.Known -> true
        else -> faults.report?.results?.firstOrNull { it.ecu.id == ecu.id }?.let { it.result != EcuScanResult.NoAnswer }
    }

    /** The welcome is shown once. */
    var showsWelcome: Boolean by mutableStateOf(!settings.isWelcomeDone)
        private set

    val recorder = Recorder(recordings, scope, clock, demand) { link?.monitor?.readings?.value.orEmpty() }
    val faults = FaultsModel(this, definition, scope, clock, { variant }, { isDemo })
    val console = ConsoleModel(this, definition, scope, clock)
    val identifications = IdentificationsModel(this, definition, scope)

    val variant: VehicleVariant get() = definition.variant(settings.variantId) ?: definition.variants.first()

    /** Simulated values are on screen: it must be said everywhere. */
    val isDemo: Boolean get() = choice is AdapterChoice.Demo && connection != ConnectionState.Disconnected

    val isConnected: Boolean get() = connection is ConnectionState.Connected

    /** The connection is there or coming back, so that values may be shown or awaited. */
    val isLive: Boolean
        get() = when (connection) {
            is ConnectionState.Connected, ConnectionState.VehicleAsleep, is ConnectionState.Reconnecting -> true
            else -> false
        }

    private var link: VanLink? = null
    private var switching: Job? = null
    private var chargeMeter = ChargeMeter()
    private var connectedSince: Instant? = null
    private var isInForeground = true
    private val requests = mutableSetOf<Job>()

    init {
        scope.launch {
            while (true) {
                delay(FRESHNESS_CHECK)
                if (isInForeground) refresh()
            }
        }
    }

    // Connection

    fun connect(to: AdapterChoice) {
        replaceLink {
            choice = to
            connection = ConnectionState.Connecting(ConnectionStep.OPENING)
            makeLink(to)
        }
    }

    /** Connects to the last adapter, when the app opens and if the owner wants it. */
    fun connectAutomatically() {
        val adapter = settings.lastAdapter ?: return
        // A request for Bluetooth out of nowhere would surprise: the owner opens the connection for that.
        if (settings.connectsAutomatically && transports.isReady(adapter)) connect(adapter)
    }

    fun disconnect() = replaceLink { null }

    /** Tries the last connection again, after a failure. */
    fun reconnect() {
        choice?.let(::connect)
    }

    /** The previous link is closed before the next one opens: an adapter accepts a single client. */
    private fun replaceLink(next: () -> VanLink?) {
        val previous = link
        val previousSwitch = switching
        link = null
        recorder.stop()
        requests.toList().forEach { it.cancel() }
        val wasDemo = isDemo
        forgetVan()
        hasStarted = false
        val new = next()
        // What a real van answered can still be read and shared. Simulated answers could not be told
        // apart from them any more.
        if (wasDemo) forgetAnswers()
        if (new == null) connection = ConnectionState.Disconnected
        // Undispatched and not cancellable: whatever comes next, the previous link gets closed.
        switching = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                previousSwitch?.cancelAndJoin()
                previous?.stop()
            }
            currentCoroutineContext().ensureActive()
            if (new == null) return@launch
            link = new
            new.monitor.refreshRate = settings.refreshRate
            new.monitor.setDemand(demand.all)
            if (!isInForeground) new.monitor.pause()
            new.start { if (link === new) handle(it, new) }
        }
    }

    private fun makeLink(choice: AdapterChoice): VanLink {
        val variant = variant
        val transport = when (choice) {
            is AdapterChoice.Demo -> SimulatedAdapter(definition, variant, choice.scenario, clock = clock)
            else -> transports.create(choice)
        }
        return VanLink(choice, transport, scope) { VehicleMonitor(it, definition, variant, engineScope, clock) }
    }

    private fun handle(event: MonitorEvent, from: VanLink) {
        when (event) {
            is MonitorEvent.State -> handle(event.state, from)
            is MonitorEvent.Readings -> receive(event.readings, from)
            is MonitorEvent.Layout -> foundLayouts[event.ecuId] = event.layoutId
            is MonitorEvent.EcuAnswered -> answered += event.ecuId
            is MonitorEvent.Log -> Unit
        }
    }

    private fun handle(state: ConnectionState, from: VanLink) {
        connection = state
        when (state) {
            is ConnectionState.Connected -> {
                forgetPreviousAnswers()
                adapterInfo = state.adapter
                connectedSince = connectedSince ?: clock.now()
                // Only an adapter that works is worth coming back to.
                settings.remember(from.choice)
            }
            ConnectionState.VehicleAsleep -> {
                forgetPreviousAnswers()
                settings.remember(from.choice)
                if (adapterInfo == null) readAdapterInfo()
            }
            is ConnectionState.Failed -> {
                problem = from.problem
                recorder.stop()
            }
            else -> Unit
        }
    }

    /** With a van asleep from the start, only the adapter itself can be asked who it is. */
    private fun readAdapterInfo() {
        scope.launch {
            val answer = ask { it.info }
            if (answer is VanAnswer.Success) adapterInfo = answer.value
        }
    }

    private fun receive(readings: List<Reading>, from: VanLink) {
        val now = clock.now()
        signals.update(readings, now)
        activity = VehicleActivity.of(from.monitor.readings.value, now)
        readings.lastOrNull { it.signalId == DerivedValues.POWER }?.let {
            chargeMeter.add(it, activity == VehicleActivity.CHARGING, now)
            chargedEnergy = chargeMeter.energy
        }
    }

    private fun refresh() {
        val now = clock.now()
        signals.refresh(now)
        link?.let { activity = VehicleActivity.of(it.monitor.readings.value, now) }
        connectedSince?.let { isVanKnown = it.plusSeconds(DISCOVERY_SECONDS) <= now }
    }

    /** What was known about a van says nothing about the next one, nor about later. */
    private fun forgetVan() {
        choice = null
        problem = null
        signals.clear()
        activity = VehicleActivity.UNKNOWN
        chargeMeter = ChargeMeter()
        chargedEnergy = null
        adapterInfo = null
        connectedSince = null
        isVanKnown = false
        foundLayouts.clear()
        answered.clear()
    }

    /** It may be another van, even with the same adapter. Until it answers, the last one can be read. */
    private fun forgetPreviousAnswers() {
        if (!hasStarted) forgetAnswers()
        hasStarted = true
    }

    private fun forgetAnswers() {
        faults.forget()
        console.clear()
        identifications.forget()
    }

    /** The last lines exchanged with the adapter, without what identifies the van. */
    fun adapterLog(): List<AdapterLogEntry> = link?.monitor?.log?.redacted().orEmpty()

    override suspend fun <T> ask(block: suspend (ElmSession) -> T): VanAnswer<T> {
        val monitor = link?.monitor ?: return VanAnswer.Failure(VanProblem.LOST)
        if (!isInForeground) return VanAnswer.Failure(VanProblem.INTERRUPTED)
        return try {
            coroutineScope {
                val request = async { monitor.exclusive(block) }
                requests += request
                try {
                    VanAnswer.Success(request.await())
                } finally {
                    requests -= request
                }
            }
        } catch (_: CancellationException) {
            // Cancelled by the app and not by the caller, who gets an answer.
            currentCoroutineContext().ensureActive()
            VanAnswer.Failure(if (link?.monitor === monitor) VanProblem.INTERRUPTED else VanProblem.LOST)
        } catch (error: ElmError) {
            VanAnswer.Failure(
                when (error) {
                    is ElmError.Disconnected, is ElmError.AdapterSilent, is ElmError.AdapterUnsupported -> VanProblem.LOST
                    is ElmError.VehicleAsleep -> VanProblem.ASLEEP
                    else -> VanProblem.NO_ANSWER
                },
            )
        }
    }

    // The app on screen or not

    fun enterForeground() {
        isInForeground = true
        // Before the first image: what was read earlier may be too old by now.
        refresh()
        link?.monitor?.resume()
        recorder.isPaused = false
        // The adapter may be within reach now. After a disconnection the owner chose, nothing starts, and
        // nothing takes the place of another adapter the owner is trying.
        if (connection is ConnectionState.Failed && choice == settings.lastAdapter) connectAutomatically()
    }

    fun enterBackground() {
        isInForeground = false
        link?.monitor?.pause()
        recorder.isPaused = true
        requests.toList().forEach { it.cancel() }
    }

    /** Closes the connection for good. */
    suspend fun close() {
        recorder.stop()
        switching?.cancelAndJoin()
        link?.stop()
    }

    // Settings that act at once

    fun change(rate: RefreshRate) {
        settings.refreshRate = rate
        link?.monitor?.refreshRate = rate
    }

    /** The demo van is the one chosen; a real van stays connected, since its answers do not depend on it. */
    fun change(variant: VehicleVariant) {
        if (settings.variantId == variant.id) return
        settings.variantId = variant.id
        if (isDemo) reconnect()
    }

    fun startRecording() {
        val adapter = choice ?: return
        if (isConnected) recorder.start(variant, isDemo = adapter is AdapterChoice.Demo)
    }

    fun finishWelcome() {
        settings.isWelcomeDone = true
        showsWelcome = false
    }

    /** For tests and screenshots: goes straight to the demo, without marking the welcome as seen. */
    fun skipWelcome() {
        showsWelcome = false
    }

    private companion object {
        val FRESHNESS_CHECK = 1.seconds
        const val DISCOVERY_SECONDS = 20L
    }
}
