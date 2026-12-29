package com.atom.zepilot.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Lines out, text up to the prompt back. [ElmSession] makes sure there is one caller at a time.
 *
 * Whatever happens to a command, this class waits for its prompt before the next one. When the
 * prompt is lost, or when the adapter restarted by itself, [needsReset] says that it must be reset
 * first. No command goes to an adapter known to have restarted: without its settings it would send
 * the bytes to other computers than the one they are meant for.
 */
internal class ElmLink(
    private val transport: AdapterTransport,
    private val scope: CoroutineScope,
    private val log: AdapterLog,
) {
    /** What the adapter answered to a setting. */
    enum class SettingOutcome { ACCEPTED, REFUSED, UNCLEAR }

    private val received = ReplyBuffer()
    private var reader: Job? = null

    /** Completed when the line under way is written, or will never be. */
    @Volatile
    private var writing: CompletableDeferred<Unit>? = null

    /** The prompt or the settings of the adapter are lost. */
    private var isAstray = false

    suspend fun open() {
        connected { transport.open() }
        val incoming = transport.incoming
        reader = scope.launch {
            var reason: String? = null
            try {
                incoming.collect(received::append)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                reason = error.message
            } finally {
                received.close(reason)
            }
        }
    }

    suspend fun close() {
        received.close(null)
        writing?.completeExceptionally(ElmError.Disconnected(null))
        reader?.cancel()
        try {
            transport.close()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The link is being abandoned: a failure to close it changes nothing.
        }
    }

    /** Whether the adapter must be reset before the next command, also for what it said since the last one. */
    suspend fun needsReset(): Boolean {
        noticeRestart()
        return isAstray
    }

    /**
     * Sends a line and returns the text before the prompt. Text that is not [isReply] is skipped.
     *
     * Out of time or cancelled, it stops the adapter and waits for the prompt, so that a late reply
     * cannot be taken for the next command's.
     */
    suspend fun exchange(
        command: String,
        timeout: Duration = COMMAND_TIMEOUT,
        isReply: (String) -> Boolean = { true },
    ): String {
        prepare(command)
        val reply = interruptedIfCancelled {
            write("$command\r")
            withTimeoutOrNull(timeout) {
                var text = received.takeReply()
                while (!isReply(text)) text = received.takeReply()
                text
            }
        }
        if (reply == null) {
            interrupt()
            // Cancelled in the meantime, the caller expects its cancellation and not a failure.
            currentCoroutineContext().ensureActive()
            throw ElmError.Timeout(command)
        }
        logReceived(reply)
        if (command !in RESETS) {
            failIfRestarted(reply, command)
            failIfBroken(reply, command)
        }
        return reply
    }

    /**
     * Runs a command that does not end by itself until [isEnough] holds for the text received, the
     * [duration] is over, or the adapter gives its prompt anyway.
     */
    suspend fun observe(command: String, duration: Duration, isEnough: (String) -> Boolean): String {
        prepare(command)
        interruptedIfCancelled {
            write("$command\r")
            withTimeoutOrNull(duration) { received.await { isEnough(it) || received.hasPrompt(it) } }
        }
        val text = if (received.hasReply) received.takeReply().also(::logReceived) else interrupt()
        failIfRestarted(text, command)
        return text
    }

    /** Sends a setting. Only an `OK` says that the adapter took it. */
    suspend fun set(command: String): SettingOutcome = try {
        val reply = ElmReplyParser.parse(exchange(command), command)
        when {
            reply is ElmReply.Text && reply.lines.any { it.uppercase().endsWith("OK") } -> SettingOutcome.ACCEPTED
            reply is ElmReply.Failure && reply.failure == ElmFailure.UNKNOWN_COMMAND -> SettingOutcome.REFUSED
            else -> SettingOutcome.UNCLEAR
        }
    } catch (error: ElmError.Timeout) {
        // Some copies hang on the commands they do not know, but give their prompt back.
        if (isAstray) throw error
        SettingOutcome.UNCLEAR
    }

    suspend fun accepts(command: String): Boolean = set(command) == SettingOutcome.ACCEPTED

    /** First line answered to a question, null when the adapter does not know it. */
    suspend fun ask(command: String): String? = try {
        (ElmReplyParser.parse(exchange(command), command) as? ElmReply.Text)?.lines?.firstOrNull()
    } catch (error: ElmError.Timeout) {
        if (isAstray) throw error
        null
    }

    fun isUnknown(text: String, command: String): Boolean =
        (ElmReplyParser.parse(text, command) as? ElmReply.Failure)?.failure == ElmFailure.UNKNOWN_COMMAND

    /**
     * Resets the adapter with one of [RESETS]. The late reply to an older command must not pass for
     * the reset's own: only a greeting counts.
     */
    suspend fun reset(command: String): String {
        if (isAstray) awaitSilence()
        val text = exchange(command, RESET_TIMEOUT) { isGreeting(it, command) }
        isAstray = false
        return text
    }

    private fun isGreeting(text: String, command: String): Boolean =
        isUnknown(text, command) || (ElmReplyParser.parse(text) as? ElmReply.Text)?.lines?.any { it != command } == true

    /** Lets a late reply pass. Bounded, since an adapter left listening never stops talking. */
    private suspend fun awaitSilence() {
        withTimeoutOrNull(DRAIN_TIMEOUT) {
            do {
                received.clear()
                val isTalking = withTimeoutOrNull(SILENCE) { received.await(String::isNotEmpty) } != null
            } while (isTalking)
        }
    }

    /** The last look before a line leaves: nothing is sent for a caller that is gone. */
    private suspend fun prepare(command: String) {
        if (command !in RESETS) {
            noticeRestart()
            if (isAstray) throw ElmError.AdapterRestarted()
        }
        currentCoroutineContext().ensureActive()
        received.clear()
        log.add(AdapterLogEntry.Direction.SENT, command)
    }

    /**
     * Reads what came without being asked. Normally there is nothing. Text that never comes to its
     * prompt belongs to an answer that is still arriving.
     */
    private suspend fun noticeRestart() {
        if (received.isBlank) return
        val isComplete = withTimeoutOrNull(SILENCE) { received.await(received::endsWithPrompt) } != null
        val text = received.takeAll()
        logReceived(text)
        if (!isComplete || isRestart(text)) isAstray = true
    }

    private fun failIfRestarted(text: String, command: String) {
        if (!isRestart(text, command)) return
        isAstray = true
        throw ElmError.AdapterRestarted()
    }

    /** After an internal error, only a reset is sure to bring the adapter back to a known state. */
    private fun failIfBroken(text: String, command: String) {
        val failure = (ElmReplyParser.parse(text, command) as? ElmReply.Failure)?.failure
        if (failure != ElmFailure.INTERNAL_ERROR) return
        isAstray = true
        throw ElmError.Failed(failure)
    }

    /** Copies may describe themselves with the same words as their greeting. */
    private fun isRestart(text: String, command: String? = null): Boolean {
        val compact = text.filter { it > ' ' }.uppercase()
        return LOW_VOLTAGE_RESET in compact || (GREETING in compact && command !in DESCRIPTIONS)
    }

    private suspend fun <T> interruptedIfCancelled(action: suspend () -> T): T = try {
        action()
    } catch (error: CancellationException) {
        try {
            interrupt()
        } catch (_: ElmError.Disconnected) {
            // The caller expects its cancellation, and the next command reports the loss.
        }
        throw error
    }

    /**
     * Any character stops the adapter. It is a space because a lone carriage return would make it
     * repeat its last command. Returns what was received, up to the prompt if it came.
     *
     * It is not cancellable: leaving before the prompt would give this reply to the next command.
     */
    private suspend fun interrupt(): String = withContext(NonCancellable) {
        log.add(AdapterLogEntry.Direction.SENT, INTERRUPT)
        write(INTERRUPT)
        val reply = withTimeoutOrNull(DRAIN_TIMEOUT) { received.takeReply() }
        val text = reply ?: received.takeAll()
        if (reply == null || isRestart(text)) isAstray = true
        text.also(::logReceived)
    }

    /**
     * Writes in a coroutine of its own, so that a cancelled caller cannot leave half a line behind,
     * and a transport that never returns cannot hold its caller for ever.
     */
    private suspend fun write(text: String) {
        if (received.isClosed) throw ElmError.Disconnected(null)
        val written = CompletableDeferred<Unit>()
        writing = written
        val job = scope.launch {
            try {
                connected { transport.write(text.toByteArray(Charsets.ISO_8859_1)) }
                written.complete(Unit)
            } catch (error: ElmError.Disconnected) {
                written.completeExceptionally(error)
            }
        }
        // The engine is being shut down: the line will never be written.
        job.invokeOnCompletion { written.completeExceptionally(ElmError.Disconnected(null)) }
        val isWritten = withContext(NonCancellable) { withTimeoutOrNull(WRITE_TIMEOUT) { written.await() } } != null
        if (isWritten) return
        job.cancel()
        received.close(null)
        throw ElmError.Disconnected(null)
    }

    /** Transports throw what their platform throws: for the engine it is all a lost connection. */
    private suspend fun connected(action: suspend () -> Unit) {
        try {
            action()
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            // Nobody cancelled the engine: the transport gave up, for example after a time of its own.
            throw ElmError.Disconnected(error.message)
        } catch (error: ElmError.Disconnected) {
            throw error
        } catch (error: Exception) {
            throw ElmError.Disconnected(error.message)
        }
    }

    private fun logReceived(text: String) = text.split('\r', '\n', '\u0000')
        .filter { it.isNotBlank() }
        .forEach { log.add(AdapterLogEntry.Direction.RECEIVED, it) }

    companion object {
        val COMMAND_TIMEOUT = 2.seconds

        /** The complete reset, then the warm one. */
        val RESETS = listOf("ATZ", "ATWS")
        private val DESCRIPTIONS = setOf("ATI", "AT@1", "AT@2", "STI", "STDI", "STMFR")
        private const val GREETING = "ELM327V"
        private const val LOW_VOLTAGE_RESET = "LVRESET"
        private const val INTERRUPT = " "

        /** A link that takes longer than this for one line is as good as lost. */
        private val WRITE_TIMEOUT = 5.seconds
        private val RESET_TIMEOUT = 5.seconds
        private val DRAIN_TIMEOUT = 1.seconds
        private val SILENCE = 250.milliseconds
    }
}
