package com.atom.zepilot.core

/** Which version of a computer is fitted. */
sealed interface LayoutDetection {
    data class Detected(val layout: LayoutDefinition) : LayoutDetection

    /** The computer answered, but like none of the known versions: its values must not be read. */
    data object Unknown : LayoutDetection

    /** The computer is silent for now. */
    data object NoAnswer : LayoutDetection

    /** It answered, but not in a way that tells its version: it is asked again later. */
    data object Inconclusive : LayoutDetection
}

/**
 * Recognises the version of a computer by its own answers. The variant of the van chosen by the
 * owner is deliberately not used: a battery or a charger can have been replaced.
 */
object LayoutDetector {
    /**
     * Tries the first probe of every layout, then the second ones. [ask] returns null when the
     * computer does not answer. The same request is asked once. Only clear answers count: a computer
     * that is busy for a moment must not pass for an unknown one.
     */
    suspend fun detect(ecu: EcuDefinition, ask: suspend (Bytes) -> DiagnosticReply?): LayoutDetection {
        val answers = mutableMapOf<Bytes, DiagnosticReply>()
        for (rank in 0 until (ecu.layouts.maxOfOrNull { it.probes.size } ?: 0)) {
            for (layout in ecu.layouts) {
                val probe = layout.probes.getOrNull(rank) ?: continue
                val reply = answers.getOrPut(probe.send) { ask(probe.send) ?: return LayoutDetection.NoAnswer }
                when {
                    reply is DiagnosticReply.Positive ->
                        if (probe.matches(reply.data)) return LayoutDetection.Detected(layout)
                    reply is DiagnosticReply.Negative && reply.code.meansUnsupported -> continue
                    else -> return LayoutDetection.Inconclusive
                }
            }
        }
        return LayoutDetection.Unknown
    }
}
