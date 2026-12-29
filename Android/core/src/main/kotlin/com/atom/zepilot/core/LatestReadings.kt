package com.atom.zepilot.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Duration

/** The last reading of each value, and the values calculated from them. */
internal class LatestReadings(private val variant: VehicleVariant, private val clock: EngineClock) {
    val all = MutableStateFlow<Map<String, Reading>>(emptyMap())

    /** Returns everything that changed: the [new] readings, then the calculated values. */
    fun add(new: List<Reading>): List<Reading> {
        val known = all.value + new.associateBy { it.signalId }
        val changed = if (new.any { isInput(it.signalId) }) new + derived(known) else new
        all.value = known + changed.associateBy { it.signalId }
        return changed
    }

    fun clear() {
        all.value = emptyMap()
    }

    /**
     * The calculated values that changed. One that can no longer be calculated becomes invalid at
     * once, instead of staying on screen until it is too old.
     */
    private fun derived(known: Map<String, Reading>): List<Reading> {
        val now = clock.now()
        val calculated = DerivedValues.calculate(known, variant, now)
        val ids = calculated.map { it.signalId }.toSet()
        val lost = DerivedValues.signals.map { it.id }
            .filter { it !in ids && known[it]?.status == ReadingStatus.VALID }
            .map { Reading(it, date = now, status = ReadingStatus.INVALID, freshFor = Duration.ZERO) }
        return calculated.filter { known[it.signalId] != it } + lost
    }

    private companion object {
        val INPUTS = DerivedValues.signals.flatMap { DerivedValues.inputs(it.id) }.toSet()

        /** An element such as `cell.12` is recognised by its array. */
        fun isInput(id: String): Boolean = id in INPUTS || id.substringBeforeLast('.') in INPUTS
    }
}
