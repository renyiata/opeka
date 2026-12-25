package app.opeka.mobile.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// UI-9
class LongestTest {
    private val today = LocalDate.parse("2027-01-31")

    private fun longest(vararg logs: LoggedWorkout, sport: LoggedSport = LoggedSport.RUN): Longest? {
        val entries = logs.mapIndexed { index, it -> LogEntry("$index", it) }
        return Longest.of(dayWorkouts(entries, emptyList(), emptyMap(), today, ZoneId.of("UTC")), today, sport)
    }

    private fun run(day: Int, meters: Double?, seconds: Long = 1800) = LoggedWorkout(LoggedSport.RUN, "2027-01-%02d".format(day), seconds, distanceM = meters)

    @Test
    fun `only the last 14 days count`() {
        assertEquals(5000.0, longest(run(17, 9000.0), run(18, 5000.0), run(30, 3000.0))!!.distanceM!!, 0.0)
        assertNull("recent, so nothing to add", longest(run(18, 5000.0))!!.daysAgo(today))
    }

    @Test
    fun `after a break the last value stays, with how long ago that was`() {
        val old = longest(run(1, 20000.0), run(5, 8000.0), run(17, 6000.0))!!
        assertEquals(8000.0 to 14L, old.distanceM to old.daysAgo(today))
    }

    @Test
    fun `without distances the time counts`() {
        assertEquals(2400L to null, longest(run(20, null, 2400), run(21, null, 1200))!!.let { it.seconds to it.distanceM })
        assertNull(longest(run(20, 5000.0), sport = LoggedSport.SWIM))
    }
}
