package com.atom.zepilot.core

/** A fault stored by a computer. */
data class Fault(
    val ecuId: String,
    val layoutId: String?,
    val code: Int,
    /** What went wrong, for the computers that say it. */
    val failureType: Int?,
    val status: Int,
    /** Present right now. */
    val isActive: Boolean,
    /** Confirmed and kept in memory. */
    val isStored: Boolean,
    /** Null when no name is published for this computer. */
    val title: LocalizedText?,
    val failure: LocalizedText?,
    /** Concerns the high-voltage system: not something to repair at home. */
    val isHighVoltage: Boolean,
) {
    /** The usual notation, such as `P0A0D-13`. */
    val codeText: String
        get() {
            val base = "PCBU"[code shr 14] + (code and 0x3FFF).toHex(4)
            return if (failureType == null) base else "$base-${failureType.toHex(2)}"
        }
}

/** Bits of the ISO 14229 fault status. */
enum class FaultStatusBit(internal val mask: Int) {
    TEST_FAILED(0x01),
    TEST_FAILED_THIS_CYCLE(0x02),
    PENDING(0x04),
    CONFIRMED(0x08),
    NOT_COMPLETED_SINCE_CLEAR(0x10),
    FAILED_SINCE_CLEAR(0x20),
    NOT_COMPLETED_THIS_CYCLE(0x40),
    WARNING_INDICATOR(0x80);

    fun isSet(status: Int): Boolean = status and mask != 0
}

/** A figure kept with a fault, such as the distance at which it appeared. */
data class FaultDetail(val kind: FaultDetailKind, val value: Long)
