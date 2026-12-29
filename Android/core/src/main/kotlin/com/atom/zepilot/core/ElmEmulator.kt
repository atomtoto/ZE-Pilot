package com.atom.zepilot.core

import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** What a simulated adapter does differently from a good one. Used by the tests. */
data class SimulatedQuirks(
    /** Commands answered with `?`, by their beginning: `ATFCSH` stands for every address. */
    val refusedCommands: Set<String> = emptySet(),
    /** Spaces stay although `ATS0` was accepted. */
    val insertSpaces: Boolean = false,
    /** The echo stays although `ATE0` was accepted. */
    val echo: Boolean = false,
    /** The second frame of long answers is lost. */
    val dropConsecutiveFrame: Boolean = false,
    /** Longest piece of text given at once, as Bluetooth packets cut it. */
    val chunkSize: Int = Int.MAX_VALUE,
    /** Time before each reply. */
    val latency: Duration = 20.milliseconds,
    /** The connection drops once, after this number of commands. */
    val disconnectAfter: Int? = null,
)

/**
 * The command interpreter of an ELM327, with a [van] at the other end of the bus. It has no notion
 * of time: [SimulatedAdapter] gives it the values of the moment.
 */
internal class ElmEmulator(private val van: SimulatedVan, private val quirks: SimulatedQuirks) {
    private var echoes = true
    private var lineFeeds = false
    private var spaces = true
    private var addsLength = true
    private var header = ""
    private var filter: Int? = null
    private var flowControlHeader: String? = null
    private var hasFlowControlData = false
    private var usesFlowControlHeader = false

    /** Set by `ATMA`, until any character is received. */
    @Volatile
    var isMonitoring = false
        private set

    /** Text answered to a line, prompt included. Empty while monitoring starts. */
    fun execute(line: String, values: SimulatedValues, isAwake: Boolean): String {
        val command = line.filterNot { it.isWhitespace() }.uppercase()
        val echo = if (echoes || quirks.echo) line + newLine else ""
        if (command == "ATMA" && !isRefused(command)) {
            isMonitoring = true
            return echo
        }
        val lines = when {
            isRefused(command) -> listOf(UNKNOWN)
            command.startsWith("AT") -> listOf(setting(command.drop(2), isAwake, values))
            command.isNotEmpty() && command.isHex() -> request(command, values, isAwake)
            else -> listOf(UNKNOWN)
        }
        return echo + lines.joinToString("") { it + newLine } + newLine + PROMPT
    }

    fun stopMonitoring(): String {
        isMonitoring = false
        return "STOPPED$newLine$newLine$PROMPT"
    }

    /** A frame sent by the van, as `ATMA` shows it. Null when the filter hides it. */
    fun monitored(frame: CanFrame): String? =
        if (filter == null || filter == frame.id) format(frame) + newLine else null

    private val newLine: String get() = if (lineFeeds) "\r\n" else "\r"

    private fun isRefused(command: String) = quirks.refusedCommands.any { command.startsWith(it) }

    private fun setting(command: String, isAwake: Boolean, values: SimulatedValues): String {
        when {
            command == "Z" || command == "WS" -> {
                reset()
                return VERSION
            }
            command == "I" -> return VERSION
            command == "@1" -> return "Simulated adapter"
            command == "RV" -> return "%.1fV".format(Locale.ROOT, values.numbers["lowVoltage.battery"])
            command == "DP" -> return "ISO 15765-4 (CAN 11/500)"
            command == "DPN" -> return "6"
            command == "IGN" -> return if (isAwake) "ON" else "OFF"
            command == "E0" || command == "E1" -> echoes = command == "E1"
            command == "L0" || command == "L1" -> lineFeeds = command == "L1"
            command == "S0" || command == "S1" -> spaces = command == "S1"
            command == "CAF0" || command == "CAF1" -> addsLength = command == "CAF1"
            command == "H1" || command == "AL" || command == "SP6" -> Unit
            command.matches(ADAPTIVE_TIMING) || command.matches(WAIT) -> Unit
            command.matches(HEADER) -> header = command.drop(2)
            command == "AR" || command == "CRA" -> filter = null
            command.matches(FILTER) -> filter = command.drop(3).toInt(16)
            command.matches(FLOW_CONTROL_HEADER) -> flowControlHeader = command.drop(4)
            command.matches(FLOW_CONTROL_DATA) -> hasFlowControlData = true
            command == "FCSM0" -> usesFlowControlHeader = false
            command == "FCSM1" && flowControlHeader != null && hasFlowControlData -> usesFlowControlHeader = true
            else -> return UNKNOWN
        }
        return "OK"
    }

    private fun reset() {
        echoes = true
        lineFeeds = false
        spaces = true
        addsLength = true
        header = ""
        filter = null
        flowControlHeader = null
        hasFlowControlData = false
        usesFlowControlHeader = false
    }

    /** An odd last digit is the number of frames after which the adapter stops waiting. */
    private fun request(command: String, values: SimulatedValues, isAwake: Boolean): List<String> {
        val expectedFrames = if (command.length % 2 == 1) command.last().digitToInt(16) else null
        val bytes = Bytes.fromHex(command.dropLast(command.length % 2)) ?: return listOf(UNKNOWN)
        val request = if (addsLength) bytes else unframed(bytes)
        val ecu = van.ecu(header)
        if (!isAwake || request == null || ecu == null || filter != ecu.responseId) return listOf(NO_DATA)
        val answer = van.answer(ecu, request, values) ?: return listOf(NO_DATA)
        var frames = segment(answer, ecu.responseId)
        // Without flow control, a computer stops after its first frame.
        if (frames.size > 1 && !answersFlowControl(ecu)) frames = frames.take(1)
        if (quirks.dropConsecutiveFrame) frames = frames.filterIndexed { index, _ -> index != 1 }
        return frames.take(expectedFrames ?: frames.size).map(::format)
    }

    /** The bytes after an ISO-TP length, null when the length is wrong. */
    private fun unframed(bytes: Bytes): Bytes? =
        if (bytes.getOrNull(0) == bytes.size - 1 && bytes.size > 1) bytes.slice(1) else null

    /** By itself, the adapter only knows the usual pairs of diagnostic ids, 8 apart. */
    private fun answersFlowControl(ecu: EcuDefinition): Boolean =
        if (usesFlowControlHeader) flowControlHeader == ecu.tx else ecu.tx.toInt(16) + 8 == ecu.responseId

    private fun segment(message: Bytes, id: Int): List<CanFrame> {
        if (message.size <= 7) return listOf(CanFrame(id, padded(Bytes.of(message.size) + message)))
        val first = CanFrame(id, Bytes.of(0x10 or (message.size shr 8), message.size and 0xFF) + message.slice(0, 6))
        return listOf(first) + (6 until message.size step 7).mapIndexed { index, start ->
            val data = message.slice(start, minOf(start + 7, message.size))
            CanFrame(id, padded(Bytes.of(0x20 or ((index + 1) and 0xF)) + data))
        }
    }

    private fun padded(data: Bytes): Bytes = data + Bytes.of(*IntArray(8 - data.size) { PADDING })

    private fun format(frame: CanFrame): String {
        val digits = frame.data.hex.chunked(2)
        return if (spaces || quirks.insertSpaces) {
            formatCanId(frame.id) + " " + digits.joinToString("") { "$it " }
        } else {
            formatCanId(frame.id) + digits.joinToString("")
        }
    }

    private companion object {
        const val VERSION = "ELM327 v2.3"
        const val UNKNOWN = "?"
        const val NO_DATA = "NO DATA"
        const val PROMPT = ">"
        const val PADDING = 0xAA
        val ADAPTIVE_TIMING = Regex("AT[0-2]")
        val WAIT = Regex("ST[0-9A-F]{2}")
        val HEADER = Regex("SH[0-9A-F]{3}")
        val FILTER = Regex("CRA[0-9A-F]{3}")
        val FLOW_CONTROL_HEADER = Regex("FCSH[0-9A-F]{3}")
        val FLOW_CONTROL_DATA = Regex("FCSD([0-9A-F]{2}){1,5}")
    }
}
