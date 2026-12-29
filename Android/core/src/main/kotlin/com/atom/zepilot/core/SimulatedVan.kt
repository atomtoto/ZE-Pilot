package com.atom.zepilot.core

/**
 * The computers of a demo van. Answers are built from the same definition as the one that decodes
 * them, for one variant. Nothing here pretends to be a capture: the identification number, part
 * numbers and faults are made up.
 */
internal class SimulatedVan(private val definition: VehicleDefinition, variant: VehicleVariant) {
    private val isLarge = variant.id == "ze33"
    private val fittedLayouts =
        if (isLarge) setOf("lbc.lg", "bcb.7kw", "peb.inv") else setOf("lbc.aesc", "bcb.gen1", "peb.gen1")
    private val missingEcus = if (isLarge) setOf("lbc2", "tpms") else setOf("lbc2", "tpms", "vccu")

    private class StoredFault(val code: Int, val failureType: Int, val status: Int)

    private val faults: MutableMap<String, List<StoredFault>> = mutableMapOf(
        "evc" to listOf(StoredFault(0x0560, 0x16, 0x28)),
        "bcb" to listOf(StoredFault(if (isLarge) 0x066D else 0x0112, 0x16, 0x28)),
    )

    /** Computer that listens to the CAN id [tx], if this van has it. */
    fun ecu(tx: String): EcuDefinition? = definition.ecus.firstOrNull { it.tx == tx && it.id !in missingEcus }

    /** The whole answer, echo included. Null for a request that is not even a service. */
    fun answer(ecu: EcuDefinition, request: Bytes, values: SimulatedValues): Bytes? {
        val service = request.getOrNull(0) ?: return null
        val data = when (service) {
            0x14 -> clear(ecu, request)
            0x17, 0x19 -> faultList(ecu, request) ?: faultRecord(ecu, request)
            0x21, 0x22 -> identification(ecu, request) ?: signals(ecu, request, values)
            else -> null
        }
        if (data == null) return Bytes.of(0x7F, service, refusal(service))
        val echoLength = when (service) {
            0x22 -> 2
            0x19, 0x21 -> 1
            else -> 0
        }
        return Bytes.of(service + 0x40) + request.slice(1, 1 + echoLength) + data
    }

    /** Frames the van sends by itself, in the order of the definition. */
    fun broadcasts(values: SimulatedValues): List<CanFrame> = definition.broadcasts.map {
        CanFrame(it.canId, SignalEncoder.encode(it, values))
    }

    private fun refusal(service: Int): Int = when (service) {
        0x22 -> 0x31
        0x21 -> 0x12
        else -> 0x11
    }

    private fun layoutId(ecu: EcuDefinition): String? = ecu.layouts.firstOrNull { it.id in fittedLayouts }?.id

    private fun signals(ecu: EcuDefinition, request: Bytes, values: SimulatedValues): Bytes? = definition.requests
        .firstOrNull { it.ecu == ecu.id && it.send == request && (it.layout == null || it.layout in fittedLayouts) }
        ?.let { SignalEncoder.encode(it, values) }

    /** Made-up versions, with the supplier code by which the battery computer is recognised. */
    private fun identification(ecu: EcuDefinition, request: Bytes): Bytes? {
        val identification = definition.identification
        if (!ecu.identification || request != identification.send) return null
        val data = ByteArray(identification.minimumLength)
        for (field in identification.fields) {
            val text = if (field.format == IdentificationFormat.ASCII) "DEMO0".take(field.length) else "\u0001"
            text.forEachIndexed { index, char -> data[field.offset + index] = char.code.toByte() }
        }
        val probe = ecu.layout(layoutId(ecu))?.probes?.firstOrNull { it.send == request }
        probe?.ascii?.forEachIndexed { index, char -> data[probe.offset + index] = char.code.toByte() }
        return Bytes.of(data)
    }

    private fun faultList(ecu: EcuDefinition, request: Bytes): Bytes? {
        val description = ecu.faults(layoutId(ecu)) ?: return null
        if (request != description.send) return null
        val stored = faults[ecu.id].orEmpty()
        if (description.format == FaultFormat.KWP) {
            return stored.fold(Bytes.of(stored.size)) { list, fault ->
                list + Bytes.of(fault.code shr 8, fault.code and 0xFF, fault.status)
            }
        }
        return stored.fold(Bytes.of(0xFF)) { list, fault -> list + identity(fault) + Bytes.of(fault.status) }
    }

    /** Extended record of a stored fault: code, failure type, status, record number, value. */
    private fun faultRecord(ecu: EcuDefinition, request: Bytes): Bytes? {
        if (request.size != 6 || request.slice(0, 2) != RECORD_REQUEST) return null
        val fault = faults[ecu.id]?.firstOrNull { identity(it) == request.slice(2, 5) } ?: return null
        val detail = ecu.faults(layoutId(ecu))?.details?.firstOrNull { it.record == request.slice(5) } ?: return null
        val value = DETAILS.getValue(detail.kind)
        val bytes = IntArray(detail.length) { (value shr ((detail.length - 1 - it) * 8)) and 0xFF }
        return identity(fault) + Bytes.of(fault.status) + detail.record + Bytes.of(*bytes)
    }

    private fun clear(ecu: EcuDefinition, request: Bytes): Bytes? {
        if (request != ecu.faults(layoutId(ecu))?.clear) return null
        faults.remove(ecu.id)
        return Bytes.EMPTY
    }

    private fun identity(fault: StoredFault) = Bytes.of(fault.code shr 8, fault.code and 0xFF, fault.failureType)

    private companion object {
        val RECORD_REQUEST = Bytes.of(0x19, 0x06)
        val DETAILS = mapOf(
            FaultDetailKind.DISTANCE to 47930,
            FaultDetailKind.FIRST_SEEN_AT to 46500,
            FaultDetailKind.LAST_SEEN_AT to 47930,
            FaultDetailKind.DISTANCE_PRESENT to 12,
            FaultDetailKind.OCCURRENCES to 3,
            FaultDetailKind.CYCLES_SINCE to 9,
        )
    }
}
