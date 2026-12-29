package com.atom.zepilot.core

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * An immutable run of unsigned bytes.
 *
 * `ByteArray` compares by identity and holds signed values; this one compares by content, so it
 * can be used in value types and as a map key, and [get] returns 0 to 255.
 */
@Serializable(with = BytesSerializer::class)
class Bytes private constructor(private val storage: ByteArray) {
    val size: Int get() = storage.size
    val indices: IntRange get() = storage.indices

    fun isEmpty(): Boolean = storage.isEmpty()
    fun isNotEmpty(): Boolean = storage.isNotEmpty()

    operator fun get(index: Int): Int = storage[index].toInt() and 0xFF

    fun getOrNull(index: Int): Int? = if (index in storage.indices) get(index) else null

    /** Bytes from [start] up to, not including, [end]. */
    fun slice(start: Int, end: Int = size): Bytes = Bytes(storage.copyOfRange(start, end))

    operator fun plus(other: Bytes): Bytes = Bytes(storage + other.storage)

    /** Big-endian number held by [length] bytes, four at most. */
    fun unsigned(offset: Int, length: Int): Long {
        require(length in 1..4) { "A number has 1 to 4 bytes, not $length" }
        var number = 0L
        for (index in offset until offset + length) number = (number shl 8) or get(index).toLong()
        return number
    }

    fun toByteArray(): ByteArray = storage.copyOf()

    /** Upper-case digits without spaces, the form the adapter expects. */
    val hex: String
        get() = buildString(size * 2) {
            for (index in storage.indices) {
                append(DIGITS[this@Bytes[index] shr 4])
                append(DIGITS[this@Bytes[index] and 0xF])
            }
        }

    override fun equals(other: Any?): Boolean = other is Bytes && storage.contentEquals(other.storage)
    override fun hashCode(): Int = storage.contentHashCode()
    override fun toString(): String = hex

    companion object {
        private const val DIGITS = "0123456789ABCDEF"

        val EMPTY = Bytes(ByteArray(0))

        fun of(vararg values: Int): Bytes = Bytes(ByteArray(values.size) { values[it].toByte() })

        fun of(array: ByteArray): Bytes = Bytes(array.copyOf())

        /** Null when [text] is not an even number of hexadecimal digits. */
        fun fromHex(text: String): Bytes? {
            if (text.length % 2 != 0 || !text.isHex()) return null
            return Bytes(ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() })
        }
    }
}

/** [digits] upper-case digits at least. Unlike `String.format`, it never follows the phone's language. */
internal fun Int.toHex(digits: Int): String = toString(16).uppercase().padStart(digits, '0')

/** Only the digits 0-9 and A-F in either case: `Char.digitToInt` would also accept other scripts. */
internal fun String.isHex(): Boolean = all { it in '0'..'9' || it in 'A'..'F' || it in 'a'..'f' }

/** Reads and writes [Bytes] as hexadecimal text. */
object BytesSerializer : KSerializer<Bytes> {
    override val descriptor = PrimitiveSerialDescriptor("com.atom.zepilot.core.Bytes", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): Bytes {
        val text = decoder.decodeString()
        return Bytes.fromHex(text)?.takeIf { it.isNotEmpty() }
            ?: throw SerializationException("\"$text\" is not hexadecimal")
    }

    override fun serialize(encoder: Encoder, value: Bytes) = encoder.encodeString(value.hex)
}
