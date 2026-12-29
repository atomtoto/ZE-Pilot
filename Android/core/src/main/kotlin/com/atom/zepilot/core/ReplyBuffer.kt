package com.atom.zepilot.core

import kotlinx.coroutines.channels.Channel

/**
 * Text received and not used yet. The text stays here until it is taken, so a reader that is
 * cancelled or runs out of time loses nothing.
 */
internal class ReplyBuffer {
    private val text = StringBuilder()
    private val arrivals = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    var isClosed = false
        private set

    fun append(bytes: ByteArray) {
        synchronized(text) { text.append(String(bytes, Charsets.ISO_8859_1)) }
        arrivals.trySend(Unit)
    }

    /** Ends every present and future wait with [ElmError.Disconnected]. */
    fun close(reason: String?) {
        isClosed = true
        arrivals.close(ElmError.Disconnected(reason))
    }

    fun clear() = synchronized(text) { text.setLength(0) }

    /** Takes everything received so far, prompts included. */
    fun takeAll(): String = synchronized(text) { text.toString().also { text.setLength(0) } }

    /** Nothing but line ends and prompts. */
    val isBlank: Boolean get() = peek().none { it > ' ' && it != PROMPT }

    /** Waits until [condition] holds for everything received so far, without taking it. */
    suspend fun await(condition: (String) -> Boolean) {
        while (!condition(peek())) arrivals.receive()
    }

    /** Waits for the prompt and takes the text before it. */
    suspend fun takeReply(): String {
        await(::hasPrompt)
        return synchronized(text) {
            val end = text.indexOf(PROMPT.toString())
            val reply = text.substring(0, end)
            text.delete(0, end + 1)
            reply
        }
    }

    val hasReply: Boolean get() = hasPrompt(peek())

    fun hasPrompt(received: String): Boolean = received.contains(PROMPT)

    /** Nothing more is owed: the adapter gave its prompt after everything it said. */
    fun endsWithPrompt(received: String): Boolean = received.lastOrNull { it > ' ' } == PROMPT

    private fun peek(): String = synchronized(text) { text.toString() }

    private companion object {
        const val PROMPT = '>'
    }
}
