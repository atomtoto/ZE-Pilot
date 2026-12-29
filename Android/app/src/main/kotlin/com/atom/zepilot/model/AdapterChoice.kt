package com.atom.zepilot.model

import com.atom.zepilot.core.SimulatedScenario

/** What the owner connects to. */
sealed interface AdapterChoice {
    /** Name of the adapter, null when it gives none. */
    val name: String?

    data class Bluetooth(val address: String, override val name: String?) : AdapterChoice

    data class Wifi(val host: String, val port: Int, override val name: String?) : AdapterChoice

    data class Demo(val scenario: SimulatedScenario) : AdapterChoice {
        override val name: String? get() = null
    }
}
