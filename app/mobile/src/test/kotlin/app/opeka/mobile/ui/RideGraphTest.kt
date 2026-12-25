package app.opeka.mobile.ui

import app.opeka.mobile.data.SampleRow
import org.junit.Assert.assertEquals
import org.junit.Test

class RideGraphTest {
    private fun sample(second: Long, power: Int?) =
        SampleRow("ride-1", second, second * 1_000, 0, null, power, null, null, "riding")

    // RIDE-7: a gap is marked, not filled
    @Test
    fun `the line breaks at missing readings and missing samples`() {
        val samples = listOf(sample(0, 90), sample(1, 91), sample(2, null), sample(3, 0), sample(9, 95), sample(10, 96))
        assertEquals(
            listOf(listOf(0L to 90, 1_000L to 91), listOf(3_000L to 0), listOf(9_000L to 95, 10_000L to 96)),
            runsOf(samples) { it.powerW },
        )
    }
}
