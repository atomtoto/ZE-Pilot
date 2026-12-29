package com.atom.zepilot.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The dialogue with one adapter over one connection.
 *
 * Exactly one command is in flight: every function waits for its turn. Everything meant for the van
 * goes through [RequestPolicy], and nothing else can be sent.
 */
class ElmSession(
    transport: AdapterTransport,
    definition: VehicleDefinition,
    scope: CoroutineScope,
    val log: AdapterLog = AdapterLog(definition.privateRequests),
) {
    private val policy = definition.policy
    private val link = ElmLink(transport, scope, log)
    private val setup = AdapterSetup(link)
    private val turn = Mutex()

    /** Requests answered by a single frame: the adapter can be told to stop waiting after it. */
    private val quickRequests = mutableSetOf<RequestKey>()
    private val slowRequests = mutableSetOf<RequestKey>()
    private var refusesQuickReplies = false

    private val layouts = mutableMapOf<String, LayoutDetection>()

    /** Set by the monitor. No request leaves while it holds. */
    @Volatile
    internal var isVanAsleep = false

    /** What is known about the adapter so far. It can lose abilities as they are tried. */
    val info: AdapterInfo get() = setup.info

    internal val selectedEcu: String? get() = setup.selectedEcu

    /** Opens the transport. Throws [ElmError.Disconnected] when the adapter cannot be reached. */
    suspend fun open() = link.open()

    /** Closes the transport. Whoever waits for a reply gets [ElmError.Disconnected]. */
    suspend fun close() = link.close()

    /** Resets and sets up the adapter, then asks what it is. The first command does it if this did not. */
    suspend fun initialize(): AdapterInfo = turn.withLock { setup.initialize() }

    /** Sends one of the adapter questions the console allows. */
    suspend fun send(command: String, timeout: Duration = ElmLink.COMMAND_TIMEOUT): ElmReply {
        require(ConsoleGuard.isAdapterQuestion(command)) { "$command could change the adapter" }
        return operation { ElmReplyParser.parse(link.exchange(command, timeout), command) }
    }

    /**
     * Reads from a computer. Throws [NotReadOnly] for anything but a read, and [ElmError] when no
     * usable answer came. A refusal by the computer is an answer.
     */
    suspend fun request(ecu: EcuDefinition, bytes: Bytes): DiagnosticReply {
        policy.validateRead(bytes)
        return turn.withLock {
            checkTheVanIsAwake()
            putInOrder()
            val reply = read(ecu, bytes)
            if (reply == DiagnosticReply.Pending) askPatiently(ecu, bytes) else reply
        }
    }

    /** Asks once and never again, whatever happens, to find out whether the van is awake. */
    internal suspend fun probe(ecu: EcuDefinition, bytes: Bytes): DiagnosticReply {
        policy.validateRead(bytes)
        return operation { ask(ecu, bytes).reply }
    }

    /** Finds which version of [ecu] is fitted. The result is kept for the whole connection. */
    suspend fun layout(ecu: EcuDefinition): LayoutDetection {
        turn.withLock { layouts[ecu.id] }?.let { return it }
        val detection = LayoutDetector.detect(ecu) { probe -> answerOrNull { request(ecu, probe) } }
        if (detection is LayoutDetection.Detected || detection == LayoutDetection.Unknown) {
            turn.withLock { layouts[ecu.id] = detection }
        }
        return detection
    }

    /**
     * Listens until a frame arrives, of the id [frame] if given, or until [duration] is over.
     * Nothing is transmitted on the bus. Empty when the adapter cannot listen. Throws
     * [ElmError.AdapterRestarted] when it restarted meanwhile: it can be asked again.
     */
    suspend fun listen(frame: Int? = null, duration: Duration): List<CanFrame> = operation {
        if (!info.supportsMonitoring) return@operation emptyList()
        fun wanted(text: String) = ElmReplyParser.frames(text).filter { frame == null || it.id == frame }

        if (!setup.listenTo(frame)) {
            setup.monitoringIsRefused()
            return@operation emptyList()
        }
        val text = link.observe(MONITOR, duration) { received ->
            // The last line may still be arriving.
            '\r' in received && wanted(received.substringBeforeLast('\r')).isNotEmpty()
        }
        val frames = wanted(text)
        if (frames.isEmpty() && isMonitoringRefused(text)) setup.monitoringIsRefused()
        frames
    }

    /** 12 V battery voltage at the socket, null when the adapter does not measure it. */
    suspend fun readVoltage(): Double? = operation { setup.readVoltage() }

    /**
     * Clears the faults of one computer: the only write there is, reached through [FaultClearer].
     *
     * It is sent once. It is never repeated, never shortened, and cannot be cancelled half-way, so
     * that its outcome is always looked at. Cancelled while the adapter is made ready, nothing is sent.
     *
     * Throws [ElmError.AdapterRestarted] without sending it when the adapter must be set up first:
     * that takes seconds, and the speed checked before would no longer be known.
     */
    internal suspend fun clearFaults(ecu: EcuDefinition, layoutId: String?, bytes: Bytes): DiagnosticReply {
        policy.validateClear(bytes, ecu.id, layoutId)
        return turn.withLock {
            checkTheVanIsAwake()
            if (!setup.isReady || link.needsReset()) throw ElmError.AdapterRestarted()
            makeReady(ecu, bytes, isPatient = true)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) { send(ecu, bytes, isPatient = true).reply }
        }
    }

    private fun checkTheVanIsAwake() {
        if (isVanAsleep) throw ElmError.VehicleAsleep()
    }

    private suspend fun read(ecu: EcuDefinition, bytes: Bytes): DiagnosticReply {
        val key = RequestKey(ecu.id, bytes)
        if (key in quickRequests && !refusesQuickReplies) {
            readQuickly(key, ecu)?.let { return it }
            // The plain request that follows a shortcut without result is its second attempt, unless
            // the adapter did not even send the first.
            if (!refusesQuickReplies) return ask(ecu, bytes).reply
        }
        val answer = try {
            ask(ecu, bytes)
        } catch (error: ElmError) {
            if (!error.isWorthRetrying) throw error
            ask(ecu, bytes)
        }
        if (answer.isSingleFrame && answer.reply.isClear && key !in slowRequests) quickRequests += key
        return answer.reply
    }

    /** Null when the shortcut gave no result, and the request must be sent plainly. */
    private suspend fun readQuickly(key: RequestKey, ecu: EcuDefinition): DiagnosticReply? {
        try {
            val reply = ask(ecu, key.bytes, isQuick = true).reply
            if (reply != DiagnosticReply.Pending) return reply
            forgetQuick(key)
        } catch (_: ElmError.Incomplete) {
            // The answer has outgrown a single frame, as a list of faults does.
            forgetQuick(key)
        } catch (error: ElmError.Failed) {
            when {
                error.failure == ElmFailure.UNKNOWN_COMMAND -> refusesQuickReplies = true
                error.failure == ElmFailure.NO_DATA || error.failure == ElmFailure.DATA_ERROR -> forgetQuick(key)
                !error.isWorthRetrying -> throw error
            }
        }
        return null
    }

    private fun forgetQuick(key: RequestKey) {
        quickRequests -= key
        slowRequests += key
    }

    /** The computer asked for time: it is asked once more, with an adapter that waits longer. */
    private suspend fun askPatiently(ecu: EcuDefinition, bytes: Bytes): DiagnosticReply {
        delay(PENDING_DELAY)
        return ask(ecu, bytes, isPatient = true).reply
    }

    /** One request, one command: nothing is repeated here. The next one restores the normal wait. */
    private suspend fun ask(
        ecu: EcuDefinition,
        bytes: Bytes,
        isQuick: Boolean = false,
        isPatient: Boolean = false,
    ): Answer {
        makeReady(ecu, bytes, isPatient)
        return send(ecu, bytes, isQuick, isPatient)
    }

    private suspend fun makeReady(ecu: EcuDefinition, bytes: Bytes, isPatient: Boolean) {
        setup.setPatience(isPatient)
        if (bytes.size == AMBIGUOUS_LENGTH && !info.addsLengthByte) setup.confirmFraming()
        setup.select(ecu)
    }

    /** To the computer the adapter was made ready for. */
    private suspend fun send(ecu: EcuDefinition, bytes: Bytes, isQuick: Boolean = false, isPatient: Boolean): Answer {
        // Normally the app writes the ISO-TP length itself, which adapters then send untouched.
        val length = if (info.addsLengthByte) "" else bytes.size.toHex(2)
        val command = length + bytes.hex + if (isQuick) ONE_ANSWER else ""
        val text = link.exchange(command, if (isPatient) PATIENT_TIMEOUT else REQUEST_TIMEOUT)
        return Answer.read(text, command, ecu.responseId, bytes)
    }

    private fun isMonitoringRefused(text: String): Boolean =
        link.isUnknown(text, MONITOR) || ElmReplyParser.parse(text, MONITOR) == ElmReply.Text(listOf("OK"))

    /** Takes the turn, and first puts the adapter back in order if it lost its prompt or its settings. */
    private suspend fun <T> operation(block: suspend () -> T): T = turn.withLock {
        putInOrder()
        block()
    }

    private suspend fun putInOrder() {
        if (!setup.isReady || link.needsReset()) setup.initialize()
    }

    private data class RequestKey(val ecuId: String, val bytes: Bytes)

    private companion object {
        const val MONITOR = "ATMA"

        /** The length that is also the service that clears the faults of every computer. */
        const val AMBIGUOUS_LENGTH = 4

        /** Appended to a request, it makes the adapter return after this number of answers. */
        const val ONE_ANSWER = "1"
        val REQUEST_TIMEOUT = 3.seconds
        val PATIENT_TIMEOUT = 6.seconds
        val PENDING_DELAY = 500.milliseconds
    }
}

/**
 * Null when the computer is silent, or when the adapter restarted instead of asking it. An answer
 * that came but cannot be used is a [DiagnosticReply.Mismatch]. A lost connection or adapter still
 * throws, since asking the next question would be pointless.
 */
internal suspend fun answerOrNull(request: suspend () -> DiagnosticReply): DiagnosticReply? = try {
    request()
} catch (error: ElmError) {
    when {
        error.isLost -> throw error
        error.isBrokenAnswer -> DiagnosticReply.Mismatch
        else -> null
    }
}

/** The adapter's text turned into the computer's reply. */
private class Answer(val reply: DiagnosticReply, val isSingleFrame: Boolean) {
    companion object {
        /** Throws [ElmError] when the text holds no complete message of [responseId]. */
        fun read(text: String, command: String, responseId: Int, request: Bytes): Answer =
            when (val reply = ElmReplyParser.parse(text, command)) {
                is ElmReply.Failure -> throw ElmError.Failed(reply.failure)
                is ElmReply.Text ->
                    throw reply.lines.firstOrNull()?.let(ElmError::Incomplete) ?: ElmError.Failed(ElmFailure.NO_DATA)
                is ElmReply.Frames -> read(reply.frames.filter { it.id == responseId }, responseId, request)
                is ElmReply.Payload -> {
                    if (!reply.isComplete) throw ElmError.Incomplete(null)
                    val isSingle = reply.messages.singleOrNull()?.let { it.size <= RequestPolicy.MAXIMUM_LENGTH } == true
                    Answer(DiagnosticReply.interpret(reply.messages, request), isSingle)
                }
            }

        private fun read(frames: List<CanFrame>, responseId: Int, request: Bytes): Answer {
            if (frames.isEmpty()) throw ElmError.Failed(ElmFailure.NO_DATA)
            val messages = try {
                IsoTpAssembler.assemble(frames, responseId)
            } catch (error: IsoTpError) {
                throw ElmError.Incomplete(error.message)
            }
            return Answer(DiagnosticReply.interpret(messages, request), frames.size == 1)
        }
    }
}
