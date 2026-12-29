package com.atom.zepilot.core

/** What a computer answered when asked for its faults. */
sealed interface EcuScanResult {
    data class Faults(val faults: List<Fault>) : EcuScanResult
    data object None : EcuScanResult
    data object NoAnswer : EcuScanResult
    data class Refused(val code: NegativeCode) : EcuScanResult

    /** It answered, but not with a list that can be trusted. */
    data object Unreadable : EcuScanResult
}

/** Reads the faults of one computer at a time. Use it inside [VehicleMonitor.exclusive]. */
class FaultReader(private val session: ElmSession, private val definition: VehicleDefinition) {
    private val parser = FaultParser(definition.faultCatalog)

    /** Throws [ElmError] only when the connection or the adapter is lost. */
    suspend fun read(ecu: EcuDefinition): EcuScanResult {
        val layoutId = when (val detection = detect(ecu)) {
            LayoutDetection.NoAnswer -> return EcuScanResult.NoAnswer
            // What does not depend on the version can still be read.
            LayoutDetection.Unknown, LayoutDetection.Inconclusive -> null
            is LayoutDetection.Detected -> detection.layout.id
        }
        // Without a published request nothing is asked, so nothing answers.
        val faults = ecu.faults(layoutId) ?: return EcuScanResult.NoAnswer
        val result = ask(ecu, layoutId, faults.send, faults.format)
        val fallback = faults.fallback ?: return result
        if (result != EcuScanResult.NoAnswer && result !is EcuScanResult.Refused) return result
        // The first refusal says more than a silence.
        return ask(ecu, layoutId, fallback.send, fallback.format).takeIf { it != EcuScanResult.NoAnswer } ?: result
    }

    /** Figures the computer keeps with this fault. What it refuses or cuts short is left out. */
    suspend fun details(fault: Fault): List<FaultDetail> {
        val ecu = definition.ecu(fault.ecuId) ?: return emptyList()
        val failureType = fault.failureType ?: return emptyList()
        val identity = Bytes.of(fault.code shr 8, fault.code and 0xFF, failureType)
        return ecu.faults(fault.layoutId)?.details.orEmpty().mapNotNull { detail ->
            val request = EXTENDED_RECORD + identity + detail.record
            val reply = answerOrNull { session.request(ecu, request) } as? DiagnosticReply.Positive
            reply?.let { value(it.data, identity, detail) }?.let { FaultDetail(detail.kind, it) }
        }
    }

    /** The answer repeats the fault, its status and the record number before the value. */
    private fun value(data: Bytes, identity: Bytes, detail: FaultDetailDefinition): Long? {
        val valueStart = identity.size + 1 + detail.record.size
        if (data.size < valueStart + detail.length) return null
        val isAsked = data.slice(0, identity.size) == identity &&
            data.slice(identity.size + 1, valueStart) == detail.record
        return if (isAsked) data.unsigned(valueStart, detail.length) else null
    }

    private suspend fun detect(ecu: EcuDefinition): LayoutDetection =
        if (ecu.layouts.isEmpty()) LayoutDetection.Unknown else session.layout(ecu)

    private suspend fun ask(ecu: EcuDefinition, layoutId: String?, send: Bytes, format: FaultFormat): EcuScanResult =
        when (val reply = answerOrNull { session.request(ecu, send) }) {
            null, DiagnosticReply.Pending -> EcuScanResult.NoAnswer
            is DiagnosticReply.Negative -> EcuScanResult.Refused(reply.code)
            is DiagnosticReply.Positive -> {
                val faults = parser.parse(reply.data, format, ecu.id, layoutId)
                when {
                    faults == null -> EcuScanResult.Unreadable
                    faults.isEmpty() -> EcuScanResult.None
                    else -> EcuScanResult.Faults(faults)
                }
            }
            DiagnosticReply.Mismatch -> EcuScanResult.Unreadable
        }

    private companion object {
        /** ISO 14229 ReadDTCInformation, reportDTCExtendedDataRecordByDTCNumber. */
        val EXTENDED_RECORD = Bytes.of(0x19, 0x06)
    }
}
