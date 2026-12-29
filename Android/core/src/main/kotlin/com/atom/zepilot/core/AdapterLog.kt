package com.atom.zepilot.core

import java.time.Instant

data class AdapterLogEntry(val date: Instant, val direction: Direction, val text: String) {
    enum class Direction { SENT, RECEIVED }
}

/**
 * The last lines exchanged with the adapter, to understand a problem and to share it.
 *
 * [privateRequests] are the requests whose answers identify the van.
 */
class AdapterLog(
    private val privateRequests: Set<Bytes> = emptySet(),
    private val clock: EngineClock = EngineClock.System,
) {
    private val lines = ArrayDeque<AdapterLogEntry>()

    /** Called for each new entry, by the coroutine that talks to the adapter. */
    @Volatile
    internal var onEntry: ((AdapterLogEntry) -> Unit)? = null

    val entries: List<AdapterLogEntry> get() = synchronized(lines) { lines.toList() }

    internal fun add(direction: AdapterLogEntry.Direction, text: String) {
        val entry = AdapterLogEntry(clock.now(), direction, text)
        synchronized(lines) {
            if (lines.size == CAPACITY) lines.removeAt(0)
            lines.add(entry)
        }
        onEntry?.invoke(entry)
    }

    /**
     * The entries with the vehicle identification number masked, as text and inside frames.
     *
     * Received lines at the start are hidden, since their request already left the log. An answer
     * may also come late, after an interruption or a reset: only another question to the van ends it.
     */
    fun redacted(): List<AdapterLogEntry> {
        val result = mutableListOf<AdapterLogEntry>()
        val answer = mutableListOf<AdapterLogEntry>()
        var isPrivate = true
        var isIdentityAsked = false
        fun finishAnswer() {
            result += LogRedaction.redact(answer, isPrivate)
            answer.clear()
        }
        for (entry in entries) {
            if (entry.direction == AdapterLogEntry.Direction.SENT) {
                finishAnswer()
                if (!isAdapterLine(entry.text)) isIdentityAsked = isPrivate(entry.text)
                isPrivate = isIdentityAsked
                result += entry
            } else {
                answer += entry
            }
        }
        finishAnswer()
        return result
    }

    /** The space interrupts the adapter. */
    private fun isAdapterLine(line: String): Boolean = line.isBlank() || line.startsWith("AT") || line.startsWith("ST")

    /** The command may start with the length byte and end with the number of answers expected. */
    private fun isPrivate(command: String): Boolean =
        privateRequests.any { command.removePrefix(it.size.toHex(2)).startsWith(it.hex) }

    private companion object {
        const val CAPACITY = 500
    }
}
