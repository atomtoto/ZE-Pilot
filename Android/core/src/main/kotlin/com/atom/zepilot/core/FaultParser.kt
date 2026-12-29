package com.atom.zepilot.core

/** Reads the lists of faults, after the echo of the request. */
class FaultParser(private val catalog: FaultCatalog) {
    /** Null when the list is not made of whole records: half a list would hide faults. */
    fun parse(data: Bytes, format: FaultFormat, ecuId: String, layoutId: String?): List<Fault>? = when (format) {
        FaultFormat.UDS -> uds(data, ecuId, layoutId)
        FaultFormat.KWP -> kwp(data, ecuId, layoutId)
    }

    /** A mask, then a 2-byte code, a failure type and a status for each fault. */
    private fun uds(data: Bytes, ecuId: String, layoutId: String?): List<Fault>? {
        if (data.isEmpty() || (data.size - 1) % UDS_RECORD != 0) return null
        return (1 until data.size step UDS_RECORD).mapNotNull { start ->
            val status = data[start + 3]
            fault(
                ecuId, layoutId, code(data, start), data[start + 2], status,
                isActive = FaultStatusBit.TEST_FAILED.isSet(status),
                isStored = FaultStatusBit.CONFIRMED.isSet(status),
            )
        }
    }

    /** A count, then a 2-byte code and a status for each fault. */
    private fun kwp(data: Bytes, ecuId: String, layoutId: String?): List<Fault>? {
        val count = data.getOrNull(0) ?: return null
        if (data.size != 1 + count * KWP_RECORD) return null
        return List(count) { 1 + it * KWP_RECORD }.mapNotNull { start ->
            val status = data[start + 2]
            fault(
                ecuId, layoutId, code(data, start), failureType = null, status,
                isActive = status and KWP_PRESENT != 0,
                isStored = status and KWP_REMEMBERED != 0,
            )
        }
    }

    private fun code(data: Bytes, start: Int): Int = data.unsigned(start, 2).toInt()

    /** Null for the empty records that some computers pad their list with. */
    private fun fault(
        ecuId: String,
        layoutId: String?,
        code: Int,
        failureType: Int?,
        status: Int,
        isActive: Boolean,
        isStored: Boolean,
    ): Fault? {
        if (code == 0) return null
        val name = catalog.name(ecuId, layoutId, code)
        return Fault(
            ecuId, layoutId, code, failureType, status, isActive, isStored,
            title = name?.title,
            failure = failureType?.let(catalog::failure),
            isHighVoltage = name?.isHighVoltage ?: false,
        )
    }

    private companion object {
        const val UDS_RECORD = 4
        const val KWP_RECORD = 3
        const val KWP_PRESENT = 0x20
        const val KWP_REMEMBERED = 0x40
    }
}
