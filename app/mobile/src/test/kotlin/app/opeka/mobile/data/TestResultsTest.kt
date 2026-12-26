package app.opeka.mobile.data

import app.opeka.core.workout.FirstTest
import app.opeka.mobile.ui.TestRides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TestResultsTest {
    private fun test(sport: String, values: String) =
        TestPlans.of(TestPlans.workout("t", "2027-01-05", sport, """"name":"Test","minutes":45,"test":true,"test_values":$values""")).workouts.single()

    private val ramp = test("indoor_bike", """{"ftp_percent":75}""")
    private val sample = TestRides.detail.samples.first()

    /** [watts] of each second. The ramp starts at [from] and ends at [until]. */
    private fun ride(watts: List<Int>, from: Int?, until: Int? = null, plan: PlannedWorkout? = ramp) = RideDetail(
        TestRides.detail.summary.copy(planJson = plan?.toJson()),
        watts.mapIndexed { second, it -> sample.copy(seq = second.toLong(), tMs = second * 1000L, powerW = it, state = "riding") },
        listOfNotNull(
            from?.let { RideDetail.Event(it * 1000L, "test_start", emptyMap()) },
            until?.let { RideDetail.Event(it * 1000L, "test_end", emptyMap()) },
        ),
    )

    // TEST-1
    @Test
    fun `FTP is 75 percent of the best minute of the ramp`() {
        val watts = List(60) { 300 } + List(60) { 100 } + List(60) { 160 } + List(30) { 200 } + List(90) { 90 }
        // 30 s at 160 W and 30 s at 200 W. The faster start before the ramp doesn't count.
        assertEquals(TestValue(Stat.FTP, 135.0), ride(watts, from = 61, until = 209).testedFtp())
    }

    @Test
    fun `there is no result without a whole minute of the ramp`() {
        val watts = List(300) { 150 }
        assertNull(ride(watts, from = null).testedFtp())
        assertNull(ride(watts, from = 100, until = 140).testedFtp())
        assertNull("not a test", ride(watts, from = 100, plan = null).testedFtp())
    }

    // TEST-8: without a plan, 75% too. At the highest target the FTP may be higher.
    @Test
    fun `a first test gives an FTP, and says when it reached its limit`() {
        val test = ride(List(120) { 200 }, from = 0, until = 119, plan = null)
        val first = test.copy(summary = test.summary.copy(workout = FirstTest.GENTLE.workout("t"), ftpUsed = 100))
        assertEquals(TestValue(Stat.FTP, 150.0), first.testedFtp())
        assertFalse(first.reachedLimit)
        val limit = first.copy(events = first.events.map { if (it.type == "test_end") it.copy(data = mapOf("by" to "limit")) else it })
        assertTrue(limit.reachedLimit)
        assertNull("100 W is only the reference", first.summary.ftp)
        assertNull("no stress from it", first.metric()?.stress)
    }

    // TEST-2
    @Test
    fun `the run gives threshold pace and heart rate`() {
        val run = test("run", """{"minutes":30,"hr_minutes":20}""")
        assertEquals(listOf(TestValue(Stat.RUN_THRESHOLD, 600.0), TestValue(Stat.RUN_HR, 150.0)), run.runResult(3 * MILE, 150))
        assertEquals(listOf(TestValue(Stat.RUN_THRESHOLD, 600.0)), run.runResult(3 * MILE, null))
        assertEquals(emptyList<TestValue>(), run.runResult(0.0, null))
    }

    // TEST-3: (time of 400 - time of 200) / 2
    @Test
    fun `the swims give a pace per 100 yards`() {
        val swim = test("swim", """{"first_yards":400,"second_yards":200}""")
        assertEquals(listOf(TestValue(Stat.SWIM_THRESHOLD, 125.0)), swim.swimResult(490.0, 240.0))
        val withPool = test("swim", """{"first_yards":400,"second_yards":200,"pool_pace_over":8}""")
        assertEquals("P30", listOf(TestValue(Stat.SWIM_THRESHOLD, 125.0), TestValue(Stat.POOL_PACE, 133.0)), withPool.swimResult(490.0, 240.0))
        assertEquals("mixed up", emptyList<TestValue>(), swim.swimResult(240.0, 490.0))
        assertEquals(emptyList<TestValue>(), swim.swimResult(490.0, null))
        assertEquals(listOf("400 yd", "200 yd"), swim.testDistances)
    }

    // TEST-3, UI-15: 100 m take 125 s, so 100 yd take 114.3 s
    @Test
    fun `a test in meters gives the same pace per 100 yards`() {
        val swim = test("swim", """{"first_meters":400,"second_meters":200,"pool_pace_over":8}""")
        assertEquals(listOf("400 m", "200 m"), swim.testDistances)
        val (threshold, pool) = swim.swimResult(490.0, 240.0)
        assertEquals(114.3, threshold.value, 1e-9)
        assertEquals(122.3, pool.value, 1e-9)
    }

    private companion object {
        const val MILE = 1609.344
    }
}
