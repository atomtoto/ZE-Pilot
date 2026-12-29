package com.atom.zepilot.ui

import com.atom.zepilot.ui.components.ChartPoint
import com.atom.zepilot.ui.components.ChartScale
import com.atom.zepilot.ui.components.ChartSeries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartDataTest {
    @Test
    fun cutsTheLineWhereNothingIsKnown() {
        val points = listOf(0.0, 1.0, 20.0, 21.0).map { ChartPoint(it, it) }
        val series = ChartSeries.of(points) { points[it].x - points[it - 1].x > 5 }
        assertEquals(listOf(points.take(2), points.drop(2)), series.runs)
        assertEquals(points[2], series.nearest(18.0, within = 5.0))
        assertNull("nobody knows what it was", series.nearest(10.0, within = 5.0))
        assertFalse(ChartSeries.of(points.take(1)) { false }.isDrawable)
    }

    @Test
    fun keepsThePeaksOfALongRecording() {
        val points = List(10_000) { ChartPoint(it.toDouble(), if (it == 4321) 99.0 else 1.0) }
        val thinned = ChartSeries.of(points) { false }.thinned(0.0, 9999.0, count = 300)
        assertTrue(thinned.runs.single().size <= 602)
        assertEquals(99.0, thinned.highest!!.y, 0.0)
        assertEquals(thinned.runs.single(), thinned.runs.single().sortedBy { it.x })
    }

    @Test
    fun choosesRoundNumbers() {
        fun ticks(low: Double, high: Double, step: Double) = ChartScale.around(low, high, step).ticks
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0), ticks(3.0, 58.0, 1.0))
        assertEquals(listOf(-10.0, 0.0, 10.0, 20.0), ticks(-4.0, 17.0, 0.1))
        assertEquals("a constant still has a scale", listOf(20.0, 21.0), ticks(20.0, 20.0, 1.0))
        for ((low, high) in listOf(0.0 to 0.0, 3.944 to 3.961, 350.2 to 398.7, -30.0 to 50.0)) {
            val scale = ChartScale.around(low, high, 0.001)
            assertTrue("$low $high in $scale", scale.bottom <= low + 1e-6 && scale.top >= high - 1e-6)
            assertTrue("$low $high in $scale", scale.ticks.size in 2..6)
        }
    }
}
