package com.atom.zepilot.core

/** Part number and versions of a computer, by field id of the definition. */
data class EcuIdentification(val ecuId: String, val fields: Map<String, String>)

/** Reads what the computers say about themselves. Use it inside [VehicleMonitor.exclusive]. */
class IdentificationReader(private val session: ElmSession, private val definition: VehicleDefinition) {
    /** Null when the computer does not answer or has no such request. */
    suspend fun read(ecu: EcuDefinition): EcuIdentification? {
        if (!ecu.identification) return null
        val identification = definition.identification
        val reply = answerOrNull { session.request(ecu, identification.send) } as? DiagnosticReply.Positive
        return reply?.let { identification.decode(ecu.id, it.data) }
    }
}

internal fun IdentificationDefinition.decode(ecuId: String, data: Bytes): EcuIdentification? {
    if (data.size < minimumLength) return null
    val values = fields.associate { field ->
        val bytes = data.slice(field.offset, field.offset + field.length)
        field.id to when (field.format) {
            IdentificationFormat.HEX -> bytes.hex
            IdentificationFormat.ASCII -> bytes.printableText()
        }
    }
    return EcuIdentification(ecuId, values.filterValues { it.isNotEmpty() })
}

/** The printable characters only: computers pad their texts with zeros or spaces. */
internal fun Bytes.printableText(): String =
    indices.map { this[it] }.filter { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() }.trim()
