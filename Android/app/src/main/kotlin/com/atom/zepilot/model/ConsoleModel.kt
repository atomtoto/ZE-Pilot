package com.atom.zepilot.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.atom.zepilot.core.ConsoleGuard
import com.atom.zepilot.core.ConsoleInput
import com.atom.zepilot.core.ConsoleRefusal
import com.atom.zepilot.core.DiagnosticReply
import com.atom.zepilot.core.EcuDefinition
import com.atom.zepilot.core.ElmReply
import com.atom.zepilot.core.ElmSession
import com.atom.zepilot.core.EngineClock
import com.atom.zepilot.core.NegativeCode
import com.atom.zepilot.core.VehicleDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.Instant

/** What came of a line typed in the console. */
sealed interface ConsoleOutcome {
    /** The data, or the adapter's own words. */
    data class Reply(val text: String) : ConsoleOutcome
    data class RefusedByComputer(val code: NegativeCode) : ConsoleOutcome

    /** Nothing was sent. */
    data class RefusedByApp(val reason: ConsoleRefusal) : ConsoleOutcome
    data object Unreadable : ConsoleOutcome
    data class Failed(val problem: VanProblem) : ConsoleOutcome
}

/** [ecu] is null for a question to the adapter. */
data class ConsoleEntry(val id: Int, val date: Instant, val ecu: EcuDefinition?, val request: String, val outcome: ConsoleOutcome)

/** Read requests typed by the owner. [ConsoleGuard] decides what may leave. */
class ConsoleModel(
    private val van: VanAccess,
    definition: VehicleDefinition,
    private val scope: CoroutineScope,
    private val clock: EngineClock,
) {
    private val guard = ConsoleGuard(definition.policy)
    private val history = mutableStateListOf<ConsoleEntry>()
    private var lastId = 0

    /** The newest first. */
    val entries: List<ConsoleEntry> get() = history

    var isSending: Boolean by mutableStateOf(false)
        private set

    fun send(text: String, ecu: EcuDefinition) {
        if (isSending) return
        when (val input = guard.check(text)) {
            is ConsoleInput.Refused -> add(null, text.trim(), ConsoleOutcome.RefusedByApp(input.reason))
            is ConsoleInput.AdapterCommand -> run(null, input.command) { outcome(it.send(input.command)) }
            is ConsoleInput.VehicleRequest -> run(ecu, input.bytes.hex) { outcome(it.request(ecu, input.bytes)) }
        }
    }

    fun clear() = history.clear()

    private fun run(ecu: EcuDefinition?, request: String, block: suspend (ElmSession) -> ConsoleOutcome) {
        isSending = true
        scope.launch {
            try {
                val outcome = when (val answer = van.ask(block)) {
                    is VanAnswer.Success -> answer.value
                    is VanAnswer.Failure -> ConsoleOutcome.Failed(answer.problem)
                }
                add(ecu, request, outcome)
            } finally {
                isSending = false
            }
        }
    }

    private fun add(ecu: EcuDefinition?, request: String, outcome: ConsoleOutcome) {
        history.add(0, ConsoleEntry(++lastId, clock.now(), ecu, request, outcome))
        if (history.size > CAPACITY) history.removeAt(history.lastIndex)
    }

    private fun outcome(reply: DiagnosticReply): ConsoleOutcome = when (reply) {
        is DiagnosticReply.Positive -> ConsoleOutcome.Reply(reply.data.hex.chunked(2).joinToString(" "))
        is DiagnosticReply.Negative -> ConsoleOutcome.RefusedByComputer(reply.code)
        DiagnosticReply.Pending -> ConsoleOutcome.Failed(VanProblem.NO_ANSWER)
        DiagnosticReply.Mismatch -> ConsoleOutcome.Unreadable
    }

    /** The adapter answers a question with words. Anything else is not an answer to it. */
    private fun outcome(reply: ElmReply): ConsoleOutcome =
        if (reply is ElmReply.Text && reply.lines.isNotEmpty()) {
            ConsoleOutcome.Reply(reply.lines.joinToString("\n"))
        } else {
            ConsoleOutcome.Unreadable
        }

    private companion object {
        const val CAPACITY = 100
    }
}
