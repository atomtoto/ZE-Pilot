package com.atom.zepilot.core

/** Why the adapter or the van gave no usable answer. */
sealed class ElmError(message: String) : Exception(message) {
    /** The connection is closed. [reason] comes from the transport. */
    class Disconnected(val reason: String?) : ElmError(reason ?: "The adapter is disconnected")

    /** The adapter gave no prompt in time. */
    class Timeout(val command: String) : ElmError("No reply to $command in time")

    /** The adapter restarted by itself, for example after its own sleep, and forgot its settings. */
    class AdapterRestarted : ElmError("The adapter restarted")

    /** Nothing answers at the other end, or not like an ELM327. */
    class AdapterSilent : ElmError("The adapter does not answer")

    /** The adapter refused a command the engine cannot do without. */
    class AdapterUnsupported(val command: String) : ElmError("The adapter does not support $command")

    /** The adapter reported a failure instead of an answer. */
    class Failed(val failure: ElmFailure) : ElmError("The adapter reported $failure")

    /** Part of the answer is missing or unreadable. */
    class Incomplete(detail: String?) : ElmError("Incomplete answer: ${detail ?: "unreadable"}")

    /** The van's network is silent: nothing was sent, so as not to wake it. */
    class VehicleAsleep : ElmError("The van is asleep and was not asked")

    /** The same request may work a second time. */
    internal val isWorthRetrying: Boolean
        get() = this is Incomplete || (this is Failed && failure in RETRIED)

    /** Asking the next question would be pointless, not only this one. */
    internal val isLost: Boolean
        get() = this is Disconnected || this is AdapterSilent || this is AdapterUnsupported || this is VehicleAsleep

    /** The computer did answer, but part of it was lost on the way. */
    internal val isBrokenAnswer: Boolean get() = this is Incomplete || (this is Failed && failure in BROKEN_ANSWERS)

    private companion object {
        val BROKEN_ANSWERS = setOf(
            ElmFailure.BUFFER_FULL, ElmFailure.DATA_ERROR, ElmFailure.RX_ERROR, ElmFailure.FLOW_CONTROL_TIMEOUT,
        )
        val RETRIED = setOf(ElmFailure.NO_DATA, ElmFailure.CAN_ERROR, ElmFailure.BUFFER_FULL, ElmFailure.DATA_ERROR)
    }
}
