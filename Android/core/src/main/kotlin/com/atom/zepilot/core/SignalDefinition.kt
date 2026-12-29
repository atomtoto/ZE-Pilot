package com.atom.zepilot.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** How well a signal is known on one version of the van. */
@Serializable
enum class EvidenceLevel {
    /** Compared with a reference on that van. */
    @SerialName("confirmed") CONFIRMED,

    /** That van, or its battery, answered with a plausible value. */
    @SerialName("seen") SEEN,

    /** Known from the computer's published layout only. */
    @SerialName("published") PUBLISHED,
}

@Serializable
enum class SignalKind {
    @SerialName("number") NUMBER,
    @SerialName("state") STATE,
    @SerialName("text") TEXT,
}

/**
 * One value inside a reply or a broadcast frame: where it is, how to scale it, and what proves it.
 *
 * [offset] counts from the first byte after the echo, [bitOffset] from the most significant bit of
 * the [length] bytes. With a [count], it is an array whose elements are [stride] bytes apart.
 */
@Serializable
data class SignalDefinition(
    val id: String,
    val name: LocalizedText,
    val category: String,
    val unit: String? = null,
    val kind: SignalKind = SignalKind.NUMBER,
    val decimals: Int = 0,
    val offset: Int,
    val length: Int,
    val bitOffset: Int? = null,
    val bitLength: Int? = null,
    val signed: Boolean = false,
    val scale: Double = 1.0,
    val add: Double = 0.0,
    val invalidRaw: List<Long> = emptyList(),
    val min: Double? = null,
    val max: Double? = null,
    val states: Map<Long, LocalizedText> = emptyMap(),
    val count: Int? = null,
    val stride: Int? = null,
    val firstIndex: Int = 1,
    val evidence: Map<String, EvidenceLevel> = emptyMap(),
    val sources: List<String> = emptyList(),
    val note: LocalizedText? = null,
    val help: LocalizedText? = null,
) {
    val isArray: Boolean get() = count != null

    /** Ids of the readings this signal gives: itself, or `<id>.<number>` for each element. */
    val elementIds: List<String> get() = List(count ?: 1, ::elementId)

    /** Null when nothing is known about this signal on that version of the van. */
    fun evidence(variant: VehicleVariant): EvidenceLevel? = evidence[variant.id]

    /** Meaning of a state [value], null when the signal is not a state or the value is not listed. */
    fun stateName(value: Double): LocalizedText? = states[value.toLong()]

    internal fun elementId(index: Int): String = if (isArray) "$id.${firstIndex + index}" else id

    internal fun elementOffset(index: Int): Int = offset + index * (stride ?: length)

    /** Position of the extracted bits, for the signals that give only part of it too. */
    internal val firstBit: Int get() = bitOffset ?: 0
    internal val bitCount: Int get() = bitLength ?: (length * 8 - firstBit)

    /** An array is wanted as a whole: its elements come in the same reply. */
    internal fun isWanted(demand: Set<String>): Boolean = id in demand || (isArray && elementIds.any(demand::contains))
}
