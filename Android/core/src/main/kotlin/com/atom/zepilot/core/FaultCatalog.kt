package com.atom.zepilot.core

import kotlinx.serialization.Serializable

/** Name of one code, or of a numbered range of codes, for one computer. */
@Serializable
internal data class FaultNameEntry(
    val ecu: String,
    val layout: String? = null,
    val code: Bytes? = null,
    val from: Bytes? = null,
    val to: Bytes? = null,
    val firstNumber: Int = 1,
    val name: LocalizedText,
    val highVoltage: Boolean = false,
) {
    val codes: IntRange
        get() = if (code != null) code.asCode()..code.asCode() else from.asCode()..to.asCode()

    private fun Bytes?.asCode(): Int = this?.unsigned(0, size)?.toInt() ?: 0
}

data class FaultName(val title: LocalizedText, val isHighVoltage: Boolean)

/** Published fault names. The same code means different things in different computers. */
class FaultCatalog internal constructor(
    entries: List<FaultNameEntry>,
    failureTypes: Map<String, LocalizedText>,
) {
    private class Name(val entry: FaultNameEntry, val codes: IntRange)

    private val failuresByType = failureTypes.mapKeys { it.key.toInt(16) }
    private val namesByEcu = entries.map { Name(it, it.codes) }.groupBy { it.entry.ecu }

    /** Null when the name is not known: another computer's name for the code is never borrowed. */
    fun name(ecuId: String, layoutId: String?, code: Int): FaultName? {
        val found = namesByEcu[ecuId]?.firstOrNull {
            code in it.codes && (it.entry.layout == null || it.entry.layout == layoutId)
        } ?: return null
        val number = code - found.codes.first + found.entry.firstNumber
        return FaultName(found.entry.name.map { it.replace("{n}", number.toString()) }, found.entry.highVoltage)
    }

    fun failure(type: Int): LocalizedText? = failuresByType[type]
}
