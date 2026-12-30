package com.atom.zepilot.core

import kotlinx.serialization.Serializable
import kotlin.math.abs

/** The same quantity, as two computers report it. */
@Serializable
data class TwinDefinition(
    /** The one shown when both agree, then the other. */
    val signals: List<String>,
    /** The largest difference that is only rounding, in the unit of the values. */
    val tolerance: Double,
)

/** The lines a list of values needs. [differing] twins are told apart only by their computer. */
data class DistinctValues(val ids: List<String>, val differing: Set<String>)

/**
 * [ids], in their order, without the twins that would only repeat a line. Of two twins, the one that
 * has a [value] stays, and the first when both agree or neither has one.
 */
fun VehicleDefinition.distinctValues(ids: List<String>, value: (String) -> Double?): DistinctValues {
    val hidden = mutableSetOf<String>()
    val differing = mutableSetOf<String>()
    for (twin in twins.filter { ids.containsAll(it.signals) }) {
        val (first, second) = twin.signals
        val one = value(first)
        val other = value(second)
        when {
            one != null && other != null && abs(one - other) > twin.tolerance -> differing += twin.signals
            one == null && other != null -> hidden += first
            else -> hidden += second
        }
    }
    return DistinctValues(ids.filterNot { it in hidden }, differing)
}
