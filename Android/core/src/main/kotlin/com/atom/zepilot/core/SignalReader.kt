package com.atom.zepilot.core

/** Asks the van for one signal right now, for the decisions that must not rest on an older reading. */
internal class SignalReader(private val session: ElmSession, private val definition: VehicleDefinition) {
    /**
     * Null when the van does not answer or has no value. Only uses requests that every version of
     * the computer answers the same way.
     */
    suspend fun read(signalId: String): Double? {
        for (request in definition.requests) {
            if (request.layout != null || request.signals.none { it.id == signalId }) continue
            val ecu = definition.ecu(request.ecu) ?: continue
            val reply = answerOrNull { session.request(ecu, request.send) } as? DiagnosticReply.Positive ?: continue
            // An answer that says "not available" is one: another request must not contradict it.
            SignalDecoder.decode(request, reply.data).firstOrNull { it.signalId == signalId }?.let { return it.value }
        }
        return null
    }
}
