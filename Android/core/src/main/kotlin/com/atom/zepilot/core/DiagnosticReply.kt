package com.atom.zepilot.core

/** What a computer answered to a request. */
sealed interface DiagnosticReply {
    /** [data] is what follows the echo of the service and of the identifier. */
    data class Positive(val data: Bytes) : DiagnosticReply
    data class Negative(val code: NegativeCode) : DiagnosticReply

    /** The answer is not about this request, so nothing in it can be trusted. */
    data object Mismatch : DiagnosticReply

    /** The computer asked for more time and has not answered yet. */
    data object Pending : DiagnosticReply

    /** An answer about this request, whether it gives something or refuses. */
    val isClear: Boolean get() = this is Positive || this is Negative

    companion object {
        /** Reads the [messages] received after [request]. "Wait" messages before the answer are skipped. */
        fun interpret(messages: List<Bytes>, request: Bytes): DiagnosticReply {
            var isPending = false
            for (message in messages) {
                when (val reply = interpret(message, request)) {
                    Pending -> isPending = true
                    Mismatch -> Unit
                    else -> return reply
                }
            }
            return if (isPending) Pending else Mismatch
        }

        private fun interpret(message: Bytes, request: Bytes): DiagnosticReply {
            val service = request.getOrNull(0) ?: return Mismatch
            if (message.getOrNull(0) == NEGATIVE) {
                val code = message.getOrNull(2)
                if (code == null || message[1] != service) return Mismatch
                return if (code == RESPONSE_PENDING) Pending else Negative(NegativeCode(code))
            }
            val echo = 1 + identifierLength(service)
            if (request.size < echo || message.size < echo || message[0] != service + POSITIVE_OFFSET) return Mismatch
            if ((1 until echo).any { message[it] != request[it] }) return Mismatch
            return Positive(message.slice(echo))
        }

        /** Bytes of the request that the answer repeats after the service. */
        private fun identifierLength(service: Int): Int = when (service) {
            0x02, 0x22 -> 2
            0x01, 0x09, 0x19, 0x1A, 0x21 -> 1
            else -> 0
        }

        private const val NEGATIVE = 0x7F
        private const val RESPONSE_PENDING = 0x78
        private const val POSITIVE_OFFSET = 0x40
    }
}

/** Reason given by a computer for refusing a request. */
@JvmInline
value class NegativeCode(val value: Int) {
    /** ISO 14229 name, null for a code outside of the common ones. */
    val name: String?
        get() = when (value) {
            0x10 -> "generalReject"
            0x11 -> "serviceNotSupported"
            0x12 -> "subFunctionNotSupported"
            0x13 -> "incorrectMessageLengthOrInvalidFormat"
            0x14 -> "responseTooLong"
            0x21 -> "busyRepeatRequest"
            0x22 -> "conditionsNotCorrect"
            0x24 -> "requestSequenceError"
            0x31 -> "requestOutOfRange"
            0x33 -> "securityAccessDenied"
            0x35 -> "invalidKey"
            0x36 -> "exceededNumberOfAttempts"
            0x37 -> "requiredTimeDelayNotExpired"
            0x72 -> "generalProgrammingFailure"
            0x78 -> "requestCorrectlyReceivedResponsePending"
            0x7E -> "subFunctionNotSupportedInActiveSession"
            0x7F -> "serviceNotSupportedInActiveSession"
            else -> null
        }

    /** The computer does not have this request at all, so asking again is pointless. */
    val meansUnsupported: Boolean get() = value in listOf(0x11, 0x12, 0x31, 0x7F)

    override fun toString(): String = name ?: value.toHex(2)
}
