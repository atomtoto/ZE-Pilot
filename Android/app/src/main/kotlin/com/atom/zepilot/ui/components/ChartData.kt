package com.atom.zepilot.ui.components

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** One number at [x] seconds. */
data class ChartPoint(val x: Double, val y: Double)

/** Numbers over time. Each run is a line: between two runs nothing is known, so nothing is drawn. */
class ChartSeries(val runs: List<List<ChartPoint>>) {
    private val points: List<ChartPoint> = runs.flatten()
    val lowest: ChartPoint? = points.minByOrNull { it.y }
    val highest: ChartPoint? = points.maxByOrNull { it.y }

    /** Enough to draw a line. */
    val isDrawable: Boolean get() = points.size > 1

    /** The point closest to [x], unless nothing was known around it. */
    fun nearest(x: Double, within: Double): ChartPoint? =
        points.minByOrNull { abs(it.x - x) }?.takeIf { abs(it.x - x) <= within }

    /** At most two points for each of [count] slices of time: the extremes, so that no peak is lost. */
    fun thinned(start: Double, end: Double, count: Int): ChartSeries {
        if (points.size <= 2 * count || end <= start) return this
        val slice = (end - start) / count
        return ChartSeries(
            runs.map { run ->
                run.groupBy { floor((it.x - start) / slice) }.values.flatMap { group ->
                    val lowest = group.minBy { it.y }
                    val highest = group.maxBy { it.y }
                    listOf(lowest, highest).distinct().sortedBy { it.x }
                }
            },
        )
    }

    companion object {
        /** Cuts [points] where [isCut] says that two neighbours are not joined. */
        fun of(points: List<ChartPoint>, isCut: (Int) -> Boolean): ChartSeries {
            val runs = mutableListOf<MutableList<ChartPoint>>()
            points.forEachIndexed { index, point ->
                if (index == 0 || isCut(index)) runs += mutableListOf<ChartPoint>()
                runs.last() += point
            }
            return ChartSeries(runs)
        }
    }
}

/** Round numbers around what is drawn: [ticks] from the bottom of the chart to its top. */
data class ChartScale(val ticks: List<Double>) {
    val bottom: Double get() = ticks.first()
    val top: Double get() = ticks.last()

    companion object {
        /** [smallestStep] is the last digit shown: finer lines would have the same label twice. */
        fun around(lowest: Double, highest: Double, smallestStep: Double): ChartScale {
            val span = maxOf(highest - lowest, 2 * smallestStep)
            val step = maxOf(roundStep(span / INTERVALS), smallestStep)
            val first = floor(lowest / step + ROUNDING)
            val last = maxOf(ceil(highest / step - ROUNDING), first + 1)
            return ChartScale(List((last - first).toInt() + 1) { (first + it) * step })
        }

        /** 1, 2 or 5 times a power of ten. */
        private fun roundStep(step: Double): Double {
            val power = 10.0.pow(floor(log10(step)))
            val factor = listOf(1.0, 2.0, 5.0, 10.0).first { it * power >= step * (1 - ROUNDING) }
            return factor * power
        }

        private const val INTERVALS = 3
        private const val ROUNDING = 1e-9
    }
}
