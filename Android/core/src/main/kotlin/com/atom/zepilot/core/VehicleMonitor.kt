package com.atom.zepilot.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Connects to the van and keeps reading it, until [stop].
 *
 * Collect [events] before [start]. Nothing here blocks, and no function throws because of the
 * adapter or the van: what goes wrong is a [ConnectionState].
 */
class VehicleMonitor(
    private val transport: AdapterTransport,
    val definition: VehicleDefinition,
    /** The owner's van. It only tells how many cells to expect: nothing is asked or decoded by it. */
    val variant: VehicleVariant,
    private val scope: CoroutineScope,
    private val clock: EngineClock = EngineClock.System,
) {
    private val mutableEvents = MutableSharedFlow<MonitorEvent>(
        extraBufferCapacity = EVENT_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val mutableState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)

    /** Everything that happens, in order. */
    val events: SharedFlow<MonitorEvent> = mutableEvents.asSharedFlow()

    /** The last state sent in [events]. */
    val state: StateFlow<ConnectionState> = mutableState.asStateFlow()

    val log = AdapterLog(definition.privateRequests, clock)

    private val latest = LatestReadings(variant, clock)

    /** The last reading of each value, current or not: see [Reading.isFresh]. */
    val readings: StateFlow<Map<String, Reading>> = latest.all.asStateFlow()

    /** Held for one step of the polling, or for a whole [exclusive] block. */
    private val turn = Mutex()
    private val isPaused = MutableStateFlow(false)

    /** The van may have fallen asleep during a pause: it is listened to before anything is asked. */
    @Volatile
    private var wasPaused = false

    /** Ends a wait early when there may be something new to do. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var demand: Set<String> = emptySet()

    private sealed interface Phase {
        /** Nothing may be asked before the van was heard. */
        data object Searching : Phase
        data object Awake : Phase
        data class Asleep(val nextCheck: Instant) : Phase
    }

    /** What was learned since the transport was opened. */
    private inner class Connection {
        val session = ElmSession(transport, definition, scope, log)
        val scheduler = PollScheduler(definition)
        val runner = PollRunner(session, definition, scheduler, latest, clock, mutableEvents::tryEmit)

        @Volatile
        var phase: Phase = Phase.Searching
    }

    @Volatile
    private var connection: Connection? = null

    /** The van was looked for at least once, so that a lost connection is worth restoring. */
    @Volatile
    private var hasConnected = false

    @Volatile
    private var attempt = 0

    private var job: Job? = null

    /** How often the van is asked. */
    @Volatile
    var refreshRate: RefreshRate = RefreshRate.NORMAL
        set(value) {
            field = value
            wake.trySend(Unit)
        }

    init {
        log.onEntry = { mutableEvents.tryEmit(MonitorEvent.Log(it)) }
    }

    /** Connects. Does nothing while already running. */
    @Synchronized
    fun start() {
        if (job?.isActive == true) return
        val previous = job
        job = scope.launch {
            // It may still be closing the transport that this run opens.
            previous?.join()
            run()
        }
    }

    /** Disconnects, and returns once the transport is closed. */
    suspend fun stop() = withContext(NonCancellable) {
        val current = synchronized(this@VehicleMonitor) { job }
        current?.cancel()
        // Whoever holds the session or waits for an answer is told at once.
        connection?.session?.close()
        current?.join()
        if (synchronized(this@VehicleMonitor) { job } === current) setState(ConnectionState.Disconnected)
    }

    /**
     * Stops sending anything, for an app that goes to the background. The connection stays open. A
     * question under way is finished.
     */
    fun pause() {
        wasPaused = true
        isPaused.value = true
    }

    fun resume() {
        isPaused.value = false
    }

    /**
     * Signals on screen, by id. An array can be given as a whole (`cell`) or by element, and a
     * derived value brings the signals it is calculated from.
     */
    fun setDemand(signalIds: Set<String>) {
        demand = signalIds + signalIds.flatMap(DerivedValues::inputs)
        wake.trySend(Unit)
    }

    /**
     * Lends the session to the console, the fault scan or the clearing. The polling waits until
     * [block] returns. Throws [ElmError.Disconnected] when there is no connection.
     *
     * While the van sleeps, the adapter can still be asked about itself, but every request to the
     * van throws [ElmError.VehicleAsleep]: the network is listened to first, to know.
     */
    suspend fun <T> exclusive(block: suspend (ElmSession) -> T): T = turn.withLock {
        val current = connection
        val isUsable = state.value.let { it is ConnectionState.Connected || it == ConnectionState.VehicleAsleep }
        if (current == null || !isUsable) throw ElmError.Disconnected(null)
        makeSureOfTheVan(current)
        block(current.session)
    }

    /**
     * Listens again unless the van is known to be awake. An adapter that cannot listen is not made
     * to ask more often than the polling does.
     */
    private suspend fun makeSureOfTheVan(current: Connection) {
        when (phase(current)) {
            Phase.Awake -> return
            is Phase.Asleep -> if (!current.session.info.supportsMonitoring) return
            Phase.Searching -> Unit
        }
        lookForVan(current)
        // The polling was resting until the next check.
        wake.trySend(Unit)
    }

    private fun phase(current: Connection): Phase {
        if (wasPaused) {
            wasPaused = isPaused.value
            current.phase = Phase.Searching
        }
        return current.phase
    }

    private suspend fun run() {
        hasConnected = false
        attempt = 0
        latest.clear()
        while (true) {
            isPaused.first { !it }
            val current = Connection()
            connection = current
            var isOpen = false
            val error = try {
                setProgress(ConnectionStep.OPENING)
                current.session.open()
                isOpen = true
                setProgress(ConnectionStep.IDENTIFYING_ADAPTER)
                current.session.initialize()
                setProgress(ConnectionStep.LOOKING_FOR_VAN)
                follow(current)
            } catch (error: ElmError) {
                error
            } finally {
                connection = null
                withContext(NonCancellable) { current.session.close() }
            }
            val failure = when {
                error is ElmError.AdapterUnsupported -> ConnectionFailure.AdapterUnsupported(error.command)
                hasConnected -> if (attempt == RECONNECTIONS) ConnectionFailure.Lost else null
                !isOpen -> ConnectionFailure.Transport(error.message)
                error is ElmError.Disconnected -> ConnectionFailure.Lost
                else -> ConnectionFailure.AdapterSilent
            }
            if (failure != null) {
                setState(ConnectionState.Failed(failure))
                return
            }
            attempt++
            setState(ConnectionState.Reconnecting(attempt))
            delay(minOf(FIRST_RECONNECTION_DELAY * (1 shl (attempt - 1)), LONGEST_RECONNECTION_DELAY))
        }
    }

    /** The steps are only news the first time: later, "reconnecting" says it all. */
    private fun setProgress(step: ConnectionStep) {
        if (!hasConnected) setState(ConnectionState.Connecting(step))
    }

    /** Reads the van until the connection is lost, which is the error thrown. */
    private suspend fun follow(current: Connection): Nothing {
        while (true) {
            isPaused.first { !it }
            // Paused while waiting for its turn: nothing may be sent any more.
            val rest = turn.withLock { if (isPaused.value) Duration.ZERO else takeStep(current) }
            if (rest > Duration.ZERO) withTimeoutOrNull(rest) { wake.receive() }
        }
    }

    /** Does one thing and returns how long to wait before the next. */
    private suspend fun takeStep(current: Connection): Duration = when (val phase = phase(current)) {
        Phase.Awake -> askNext(current)
        Phase.Searching -> lookForVan(current)
        is Phase.Asleep -> {
            val rest = clock.now().durationUntil(phase.nextCheck)
            if (rest > Duration.ZERO) rest else lookForVan(current)
        }
    }

    private suspend fun askNext(current: Connection): Duration {
        current.scheduler.demand = demand
        current.scheduler.rate = refreshRate
        val rest = current.runner.runNext()
        setState(ConnectionState.Connected(current.session.info))
        if (current.scheduler.isVanSilent) current.phase = Phase.Searching
        return rest ?: Duration.ZERO
    }

    /** Finds out whether the van is awake, by listening if the adapter can. Returns how long to wait. */
    private suspend fun lookForVan(current: Connection): Duration {
        val session = current.session
        if (session.info.supportsMonitoring) {
            val isHeard = isVanHeard(session)
            // Trying is what tells whether the adapter can listen at all.
            if (isHeard || session.info.supportsMonitoring) return setAwake(current, isHeard, LISTENING_PAUSE)
        }
        return setAwake(current, isVanAnswering(session), ASKING_PAUSE)
    }

    /**
     * A living bus is never silent. The adapter may sleep with the van, and the first command after
     * that only wakes it: it gets a second chance. One that fails twice heard nothing, and nothing
     * is asked.
     */
    private suspend fun isVanHeard(session: ElmSession): Boolean {
        repeat(2) {
            try {
                return session.listen(duration = LISTENING_TIME).isNotEmpty()
            } catch (error: ElmError) {
                if (error.isLost) throw error
            }
        }
        return false
    }

    /** Without listening, one question, sent once, is what tells that the van is awake. */
    private suspend fun isVanAnswering(session: ElmSession): Boolean {
        val question = definition.requests.firstOrNull { it.demand == Demand.ALWAYS && it.layout == null } ?: return false
        val ecu = definition.ecu(question.ecu) ?: return false
        return answerOrNull { session.probe(ecu, question.send) } != null
    }

    private fun setAwake(current: Connection, isAwake: Boolean, pause: Duration): Duration {
        hasConnected = true
        attempt = 0
        current.session.isVanAsleep = !isAwake
        if (!isAwake) {
            current.scheduler.restartRounds()
            current.phase = Phase.Asleep(clock.now() + pause)
            setState(ConnectionState.VehicleAsleep, current)
            return pause
        }
        if (state.value == ConnectionState.VehicleAsleep) current.scheduler.wokeUp() else current.scheduler.restartRounds()
        current.phase = Phase.Awake
        setState(ConnectionState.Connected(current.session.info), current)
        return Duration.ZERO
    }

    /**
     * For a state found by whoever holds the session. Stopped in the meantime, it must not put the
     * connection back on screen: the check and the change are one step.
     */
    @Synchronized
    private fun setState(state: ConnectionState, from: Connection) {
        if (connection !== from) throw ElmError.Disconnected(null)
        setState(state)
    }

    @Synchronized
    private fun setState(state: ConnectionState) {
        if (mutableState.value == state) return
        mutableState.value = state
        mutableEvents.tryEmit(MonitorEvent.State(state))
    }

    private companion object {
        /** Enough for a slow collector to miss nothing in practice; the oldest events go first. */
        const val EVENT_BUFFER = 1024

        /** About two minutes, the time to come back within reach of the van. */
        const val RECONNECTIONS = 8
        val FIRST_RECONNECTION_DELAY = 1.seconds
        val LONGEST_RECONNECTION_DELAY = 30.seconds
        val LISTENING_TIME: Duration = 1500.milliseconds
        val LISTENING_PAUSE = 10.seconds
        val ASKING_PAUSE = 30.seconds
    }
}
