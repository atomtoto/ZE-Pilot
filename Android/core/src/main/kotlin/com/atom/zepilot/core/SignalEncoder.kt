package com.atom.zepilot.core

import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * The inverse of [SignalDecoder], for the simulated van: it answers through the same definition as
 * the real one, so the demo exercises the whole engine.
 */
internal object SignalEncoder {
    /** Bytes of [source] holding [values]. A signal without a value reads as "not available". */
    fun encode(source: SignalSource, values: SimulatedValues): Bytes {
        val data = ByteArray(source.minimumLength)
        for (signal in source.signals) {
            repeat(signal.count ?: 1) { index ->
                val id = signal.elementId(index)
                val start = signal.elementOffset(index)
                if (signal.kind == SignalKind.TEXT) {
                    values.texts[id]?.take(signal.length)?.forEachIndexed { i, char -> data[start + i] = char.code.toByte() }
                } else {
                    val raw = values.numbers[id]?.let { raw(it, signal) } ?: signal.invalidRaw.firstOrNull() ?: 0L
                    put(raw, signal, data, start)
                }
            }
        }
        return Bytes.of(data)
    }

    private fun raw(value: Double, signal: SignalDefinition): Long {
        val number = ((value - signal.add) / signal.scale).roundToLong()
        val span = 2.0.pow(signal.bitCount).toLong()
        val limits = if (signal.signed) -span / 2 until span / 2 else 0 until span
        return number.coerceIn(limits.first, limits.last) and (span - 1)
    }

    /** Bits are merged, since several signals can share a byte. */
    private fun put(raw: Long, signal: SignalDefinition, data: ByteArray, start: Int) {
        val shifted = raw shl (signal.length * 8 - signal.firstBit - signal.bitCount)
        for (index in 0 until signal.length) {
            val byte = (shifted ushr ((signal.length - 1 - index) * 8)).toInt() and 0xFF
            data[start + index] = (data[start + index].toInt() or byte).toByte()
        }
    }
}
