package com.atom.zepilot.core

/** The two ways of writing a Bluetooth UUID: 128 bits, or 16 for those of the Bluetooth base. */
object BluetoothUuid {
    private const val BASE_START = "0000"
    private const val BASE_END = "-0000-1000-8000-00805F9B34FB"
    private val LONG = Regex("[0-9A-F]{8}(-[0-9A-F]{4}){3}-[0-9A-F]{12}")

    /** The shortest form in upper case, so that equal UUIDs are equal texts. */
    fun short(uuid: String): String {
        val upper = uuid.uppercase()
        val isShortened = upper.length == 36 && upper.startsWith(BASE_START) && upper.endsWith(BASE_END)
        return if (isShortened) upper.substring(4, 8) else upper
    }

    /** The 128-bit form, which `java.util.UUID` reads. */
    fun long(uuid: String): String =
        if (uuid.length == 4) BASE_START + uuid.uppercase() + BASE_END else uuid.uppercase()

    internal fun isValid(uuid: String): Boolean = LONG.matches(long(uuid))
}
