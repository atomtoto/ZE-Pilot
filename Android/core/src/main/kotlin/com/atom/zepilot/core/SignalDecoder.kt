package com.atom.zepilot.core

/** One signal taken out of a reply. An invalid one keeps its raw bytes but has no value. */
data class DecodedValue(
    val signalId: String,
    val value: Double?,
    val text: String?,
    val raw: Bytes,
) {
    val isValid: Boolean get() = value != null || text != null
}

/** Turns reply bytes into values, exactly as the definition describes them. */
object SignalDecoder {
    /** Empty when the length is not the one this layout has: a wrong layout must not be read. */
    fun decode(source: SignalSource, data: Bytes): List<DecodedValue> {
        if (!source.accepts(data.size)) return emptyList()
        return source.signals.flatMap { signal ->
            List(signal.count ?: 1) { decode(signal, it, data) }
        }
    }

    private fun decode(signal: SignalDefinition, index: Int, data: Bytes): DecodedValue {
        val start = signal.elementOffset(index)
        val raw = data.slice(start, start + signal.length)
        return DecodedValue(
            signalId = signal.elementId(index),
            value = if (signal.kind == SignalKind.TEXT) null else value(signal, raw),
            text = if (signal.kind == SignalKind.TEXT) raw.printableText().ifEmpty { null } else null,
            raw = raw,
        )
    }

    private fun value(signal: SignalDefinition, bytes: Bytes): Double? {
        val shift = bytes.size * 8 - signal.firstBit - signal.bitCount
        val raw = (bytes.unsigned(0, bytes.size) ushr shift) and ((1L shl signal.bitCount) - 1)
        if (raw in signal.invalidRaw) return null
        if (signal.kind == SignalKind.STATE && raw !in signal.states) return null
        val negative = signal.signed && raw >= (1L shl (signal.bitCount - 1))
        val number = if (negative) raw - (1L shl signal.bitCount) else raw
        val value = number * signal.scale + signal.add
        return value.takeIf { isInRange(it, signal) }
    }

    /** The margin only absorbs rounding: 899 × 0.1 must not fall outside of a limit of 89.9. */
    private fun isInRange(value: Double, signal: SignalDefinition): Boolean =
        value >= (signal.min ?: Double.NEGATIVE_INFINITY) - ROUNDING &&
            value <= (signal.max ?: Double.POSITIVE_INFINITY) + ROUNDING

    private const val ROUNDING = 1e-9
}
