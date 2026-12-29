package com.atom.zepilot.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One computer of the van: its addresses, how to read its faults, and the versions it exists in. */
@Serializable
data class EcuDefinition(
    val id: String,
    val name: LocalizedText,
    val tx: String,
    val rx: String,
    val identification: Boolean = false,
    val faults: FaultsDefinition? = null,
    val layouts: List<LayoutDefinition> = emptyList(),
) {
    val responseId: Int get() = rx.toInt(16)

    fun layout(id: String?): LayoutDefinition? = layouts.firstOrNull { it.id == id }

    /** A layout's own fault description replaces the computer's. */
    fun faults(layoutId: String?): FaultsDefinition? = layout(layoutId)?.faults ?: faults
}

/** A version of a computer, recognised by the answers to its probes. */
@Serializable
data class LayoutDefinition(
    val id: String,
    val name: LocalizedText,
    val probes: List<LayoutProbe>,
    val faults: FaultsDefinition? = null,
)

/** A read request whose answer has this length, and this text at [offset], only on one layout. */
@Serializable
data class LayoutProbe(
    val send: Bytes,
    val minimumLength: Int,
    val maximumLength: Int? = null,
    val offset: Int = 0,
    val ascii: String? = null,
) {
    fun matches(data: Bytes): Boolean {
        if (data.size < minimumLength || data.size > (maximumLength ?: Int.MAX_VALUE)) return false
        val expected = ascii ?: return true
        return data.size >= offset + expected.length &&
            expected.indices.all { data[offset + it] == expected[it].code }
    }
}

@Serializable
enum class FaultFormat {
    /** ISO 14229: code, failure type, status. */
    @SerialName("uds") UDS,

    /** The older ISO 14230: code and status. */
    @SerialName("kwp") KWP,
}

@Serializable
data class FaultsDefinition(
    val send: Bytes,
    val format: FaultFormat,
    val details: List<FaultDetailDefinition> = emptyList(),
    val clear: Bytes? = null,
    val fallback: FaultFallback? = null,
)

/** Asked when the first fault request is refused or not answered. */
@Serializable
data class FaultFallback(val send: Bytes, val format: FaultFormat)

@Serializable
enum class FaultDetailKind {
    @SerialName("distance") DISTANCE,
    @SerialName("cyclesSince") CYCLES_SINCE,
    @SerialName("occurrences") OCCURRENCES,
    @SerialName("firstSeenAt") FIRST_SEEN_AT,
    @SerialName("lastSeenAt") LAST_SEEN_AT,
    @SerialName("distancePresent") DISTANCE_PRESENT,
}

/** An extended record kept with a fault: its number, its meaning, and the bytes of its value. */
@Serializable
data class FaultDetailDefinition(val record: Bytes, val kind: FaultDetailKind, val length: Int)
