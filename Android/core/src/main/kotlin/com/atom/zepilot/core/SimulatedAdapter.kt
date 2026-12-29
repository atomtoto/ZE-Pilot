package com.atom.zepilot.core

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit

/**
 * An adapter plugged into a demo van. The engine cannot tell it from a real one: it speaks the same
 * bytes through the same interface.
 */
class SimulatedAdapter(
    definition: VehicleDefinition,
    private val variant: VehicleVariant,
    scenario: SimulatedScenario = SimulatedScenario.DRIVING,
    private val quirks: SimulatedQuirks = SimulatedQuirks(),
    private val clock: EngineClock = EngineClock.System,
    override val label: String = "Simulator",
) : AdapterTransport {
    private val van = SimulatedVan(definition, variant)
    private var remainingCommands = quirks.disconnectAfter

    @Volatile
    private var startDate: Instant? = null

    /** What happens on the wire: a reply to give, or the end of a wait. */
    private var output = Channel<String>(Channel.UNLIMITED)
    private var emulator = ElmEmulator(van, quirks)
    private val line = StringBuilder()

    @Volatile
    private var isOpen = false

    override var incoming: Flow<ByteArray> = emptyFlow()
        private set

    /** What the van is doing. Changing it starts the new scenario from its beginning. */
    @Volatile
    var scenario: SimulatedScenario = scenario
        set(value) {
            startDate = clock.now()
            field = value
        }

    override suspend fun open() {
        if (startDate == null) startDate = clock.now()
        output = Channel(Channel.UNLIMITED)
        emulator = ElmEmulator(van, quirks)
        line.setLength(0)
        isOpen = true
        incoming = stream(output, emulator)
    }

    override suspend fun write(bytes: ByteArray) {
        for (byte in bytes) receive(byte.toInt().toChar())
    }

    override suspend fun close() {
        isOpen = false
        output.close()
    }

    private fun receive(char: Char) {
        if (!isOpen) throw IOException("The simulated adapter is closed")
        when {
            // Like the real one, it swallows the character that stops it.
            emulator.isMonitoring -> output.trySend(emulator.stopMonitoring())
            char != '\r' -> line.append(char)
            else -> {
                val command = line.toString()
                line.setLength(0)
                remainingCommands = remainingCommands?.minus(1)
                output.trySend(emulator.execute(command, values(), scenario != SimulatedScenario.ASLEEP))
                if (remainingCommands == 0) {
                    remainingCommands = null
                    isOpen = false
                    output.close(IOException("The simulated connection dropped"))
                }
            }
        }
    }

    private fun values(): SimulatedValues {
        val elapsed = startDate?.durationUntil(clock.now()) ?: Duration.ZERO
        return SimulatedValues.at(elapsed.toDouble(DurationUnit.SECONDS), scenario, variant)
    }

    /** Replies as they are ready and, while monitoring, the frames the van sends by itself. */
    private fun stream(output: Channel<String>, emulator: ElmEmulator): Flow<ByteArray> = flow {
        var frameIndex = 0
        while (true) {
            val reply = if (emulator.isMonitoring) {
                withTimeoutOrNull(BROADCAST_INTERVAL) { output.receiveCatching() }
            } else {
                output.receiveCatching()
            }
            if (reply == null) {
                if (scenario == SimulatedScenario.ASLEEP) continue
                val frames = van.broadcasts(values())
                emulator.monitored(frames[frameIndex++ % frames.size])?.let { emit(it.toByteArray(Charsets.ISO_8859_1)) }
                continue
            }
            if (reply.isClosed) {
                reply.exceptionOrNull()?.let { throw it }
                break
            }
            delay(quirks.latency)
            reply.getOrThrow().chunked(quirks.chunkSize).forEach { emit(it.toByteArray(Charsets.ISO_8859_1)) }
        }
    }

    private companion object {
        val BROADCAST_INTERVAL = 25.milliseconds
    }
}
