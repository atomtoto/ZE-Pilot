package com.atom.zepilot.model

import com.atom.zepilot.core.AdapterNames

/** A device heard by the phone. [signal] is in dBm. */
data class FoundDevice(val address: String, val name: String?, val signal: Int)

/** The devices around, sorted so that the adapter is easy to find. */
data class FoundAdapters(
    /** Known by their name, in the order they were heard: a list that moves is hard to tap. */
    val adapters: List<FoundDevice> = emptyList(),
    /** Everything else, the closest first. */
    val others: List<FoundDevice> = emptyList(),
) {
    companion object {
        fun sort(devices: Collection<FoundDevice>, names: AdapterNames): FoundAdapters {
            val (adapters, others) = devices.partition { device -> device.name?.let(names::match) != null }
            // By steps, so that two devices as far as each other do not keep changing places.
            return FoundAdapters(adapters, others.sortedByDescending { it.signal / SIGNAL_STEP })
        }

        private const val SIGNAL_STEP = 10
    }
}
