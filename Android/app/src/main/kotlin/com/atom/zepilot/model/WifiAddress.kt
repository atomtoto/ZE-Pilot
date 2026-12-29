package com.atom.zepilot.model

/** Where a Wi-Fi adapter listens. */
data class WifiAddress(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"

    companion object {
        private val HOST = Regex("[A-Za-z0-9.:_-]+")

        /** What the owner typed, null when it cannot be an address. */
        fun parse(host: String, port: String): WifiAddress? {
            val name = host.trim()
            val number = port.trim().toIntOrNull() ?: return null
            return if (HOST.matches(name) && number in 1..65535) WifiAddress(name, number) else null
        }
    }
}
