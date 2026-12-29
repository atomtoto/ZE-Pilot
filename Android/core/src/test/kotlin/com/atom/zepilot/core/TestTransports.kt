@file:OptIn(ExperimentalCoroutinesApi::class)

package com.atom.zepilot.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import java.io.IOException
import java.time.Instant

private val START: Instant = Instant.parse("2026-01-01T12:00:00Z")

/** The virtual time of the test, as a date. */
val TestScope.clock: EngineClock get() = EngineClock { START.plusMillis(testScheduler.currentTime) }

/**
 * An adapter that answers what a test decides. [answer] returns the text before the prompt, or null
 * to stay silent. Settings are accepted unless the test says otherwise.
 */
class ScriptedAdapter(private val answer: (String) -> String?) : AdapterTransport {
    override val label = "Scripted"
    private var channel = Channel<ByteArray>(Channel.UNLIMITED)
    override var incoming: Flow<ByteArray> = emptyFlow()
        private set

    /** Complete lines received, in order. */
    val commands = mutableListOf<String>()

    /** Spaces received on their own, which stop the adapter. */
    var interruptions = 0
        private set

    /** Text given when it is stopped, prompt included. Null when it does not react. */
    var onInterrupt: String? = "STOPPED\r\r>"

    /** Whether the reply to a command ends with the usual prompt. */
    var addsPrompt: (String) -> Boolean = { true }

    /** Commands meant for the van, without the settings of the adapter. */
    val vehicleCommands: List<String> get() = commands.filterNot { it.startsWith("AT") || it.startsWith("ST") }

    override suspend fun open() {
        channel = Channel(Channel.UNLIMITED)
        incoming = channel.receiveAsFlow()
    }

    override suspend fun write(bytes: ByteArray) {
        val text = String(bytes, Charsets.ISO_8859_1)
        if (text == " ") {
            interruptions++
            onInterrupt?.let(::push)
            return
        }
        check(text.endsWith("\r")) { "Not a whole line: $text" }
        val command = text.dropLast(1)
        check(command.isNotEmpty()) { "A lone carriage return repeats the last command" }
        commands += command
        val reply = answer(command) ?: return
        push(if (addsPrompt(command)) "$reply\r\r>" else reply)
    }

    /** Gives text at any moment. */
    fun push(text: String) {
        channel.trySend(text.toByteArray(Charsets.ISO_8859_1))
    }

    fun drop() {
        channel.close(IOException("Out of reach"))
    }

    override suspend fun close() {
        channel.close()
    }

    companion object {
        /** Usual answers of a good adapter, for the commands a test does not care about. */
        fun setting(command: String): String? = when {
            command == "ATZ" || command == "ATI" -> "ELM327 v1.5"
            command == "AT@1" -> "OBDII to RS232 Interpreter"
            command == "ATRV" -> "12.6V"
            command.startsWith("ST") -> "?"
            command.startsWith("AT") -> "OK"
            else -> null
        }

        /** Answers vehicle requests from [replies], by the exact line sent. */
        fun with(vararg replies: Pair<String, String>): ScriptedAdapter {
            val table = replies.toMap()
            return ScriptedAdapter { table[it] ?: setting(it) ?: "NO DATA" }
        }
    }
}

/** Passes everything on to [inner], and remembers when each line was sent. */
class SpyTransport(private val inner: AdapterTransport, private val scope: TestScope) : AdapterTransport by inner {
    class Line(val time: Long, val text: String)

    private val partial = StringBuilder()
    val lines = mutableListOf<Line>()

    val vehicleLines: List<Line> get() = lines.filterNot { it.text.startsWith("AT") || it.text.startsWith("ST") }

    override val incoming: Flow<ByteArray> get() = inner.incoming

    override suspend fun write(bytes: ByteArray) {
        for (char in String(bytes, Charsets.ISO_8859_1)) {
            if (char == '\r') {
                lines += Line(scope.currentTime, partial.toString().trim())
                partial.setLength(0)
            } else {
                partial.append(char)
            }
        }
        inner.write(bytes)
    }
}

/**
 * Answers some lines instead of [inner], which never sees them. [answer] returns the text before
 * the prompt, or null to let the line through.
 */
class InterceptingAdapter(
    private val inner: AdapterTransport,
    private val answer: (String) -> String?,
) : AdapterTransport by inner {
    private val own = Channel<ByteArray>(Channel.UNLIMITED)

    override val incoming: Flow<ByteArray> get() = merge(own.receiveAsFlow(), inner.incoming)

    override suspend fun write(bytes: ByteArray) {
        val reply = answer(String(bytes, Charsets.ISO_8859_1).trim())
        if (reply == null) inner.write(bytes) else own.send("$reply\r\r>".toByteArray(Charsets.ISO_8859_1))
    }
}

/** A link that at some point takes no more bytes, without saying that it is lost. */
class StuckTransport(private val inner: AdapterTransport) : AdapterTransport by inner {
    var isStuck = false

    override val incoming: Flow<ByteArray> get() = inner.incoming

    override suspend fun write(bytes: ByteArray) {
        if (isStuck) awaitCancellation()
        inner.write(bytes)
    }
}

/** An open and initialised session on [transport]. */
suspend fun readySession(transport: AdapterTransport, scope: CoroutineScope): ElmSession =
    ElmSession(transport, Protocol.definition, scope).apply {
        open()
        initialize()
    }
