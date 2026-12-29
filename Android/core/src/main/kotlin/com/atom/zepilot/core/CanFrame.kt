package com.atom.zepilot.core

/** One frame seen on the bus. */
data class CanFrame(val id: Int, val data: Bytes) {
    override fun toString(): String = "${formatCanId(id)} ${data.hex}"
}

/** Three digits for a standard id, eight for an extended one, as the adapter writes them. */
internal fun formatCanId(id: Int): String = id.toHex(if (id <= 0x7FF) 3 else 8)
