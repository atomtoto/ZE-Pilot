package com.atom.zepilot.core

/** A request that could change something in the van was stopped before it reached the adapter. */
class NotReadOnly(val service: Int?) : Exception(
    if (service == null) "An empty request is not a read" else "Service ${service.toHex(2)} is not an allowed read",
)

/**
 * The gate every byte meant for the van goes through.
 *
 * A read must be allowed twice, by the definition and by [READ_SERVICES] here: a mistake in the
 * data file cannot let a write out. Clearing faults is the single exception, and only with the
 * exact bytes the definition gives for that computer.
 */
class RequestPolicy internal constructor(private val readServices: Set<Int>, ecus: List<EcuDefinition>) {
    private val ecusById = ecus.associateBy { it.id }

    /** Throws [NotReadOnly] for anything but a read of 1 to 7 bytes. */
    fun validateRead(bytes: Bytes) {
        val service = bytes.getOrNull(0)
        if (service == null || bytes.size > MAXIMUM_LENGTH || !isRead(service)) throw NotReadOnly(service)
    }

    internal fun isRead(service: Int): Boolean = service in readServices && service in READ_SERVICES

    /** Throws [NotReadOnly] unless [bytes] is the fault clearing published for this computer. */
    fun validateClear(bytes: Bytes, ecuId: String, layoutId: String? = null) {
        val allowed = ecusById[ecuId]?.faults(layoutId)?.clear
        if (allowed == null || bytes != allowed || bytes != CLEAR_ALL_FAULTS) throw NotReadOnly(bytes.getOrNull(0))
    }

    internal companion object {
        /** A single CAN frame carries at most 7 bytes after its length. */
        const val MAXIMUM_LENGTH = 7

        /** Standard services that only read. No session (10), tester present (3E) or security (27). */
        val READ_SERVICES = setOf(0x01, 0x02, 0x03, 0x07, 0x09, 0x0A, 0x17, 0x19, 0x1A, 0x21, 0x22)

        /** ISO 14229 ClearDiagnosticInformation for every group of faults. */
        val CLEAR_ALL_FAULTS = Bytes.of(0x14, 0xFF, 0xFF, 0xFF)
    }
}
