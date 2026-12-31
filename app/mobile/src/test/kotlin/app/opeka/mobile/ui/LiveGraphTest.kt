package app.opeka.mobile.ui

import app.opeka.mobile.data.SampleRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The graph during a ride (RIDE-3). */
class LiveGraphTest {
    private fun point(second: Long, power: Int?) = TracePoint(second * 1_000, power, null)
    private fun power(trace: List<TracePoint>, from: Long, to: Long) = averages(trace, from, to) { it.powerW?.toDouble() }

    @Test
    fun `power is averaged and a gap stays open`() {
        val trace = listOf(point(0, 100), point(1, 110), point(2, 120), point(4, null), point(5, null), point(6, 90))
        assertEquals(listOf(listOf(1_000L to 105.0, 3_000L to 120.0), listOf(7_000L to 90.0)), power(trace, 0, 60_000))
    }

    @Test
    fun `one step shows only its own time`() {
        val trace = (0L..99L).map { point(it, it.toInt()) }
        val line = power(trace, 50_000, 60_000).single()
        assertEquals(51_000L to 50.5, line.first())
        assertEquals(60_000L, line.last().first)
    }

    @Test
    fun `a long ride is drawn with few points`() {
        val trace = (0L until 10_800L).map { point(it, 100) }
        assertEquals(300, power(trace, 0, 10_800_000).single().size)
    }

    @Test
    fun `a pause has no place in the graph`() {
        val sample = SampleRow("ride-1", 0, 0, 0, null, 0, 0.0, null, "paused")
        assertNull(TracePoint.of(sample))
        assertEquals(TracePoint(0, 0, 0.0), TracePoint.of(sample.copy(state = "riding")))
    }
}
