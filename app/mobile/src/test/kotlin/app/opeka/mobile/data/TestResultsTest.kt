package app.opeka.mobile.data

import app.opeka.mobile.ui.TestRides
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    // TEST-2
    @Test
    fun `the run gives threshold pace and heart rate`() {
        val run = test("run", """{"minutes":30,"hr_minutes":20}""")
        assertEquals(listOf(TestValue(Stat.RUN_THRESHOLD, 600.0), TestValue(Stat.RUN_HR, 150.0)), run.runResult(3.0, 150))
        assertEquals(listOf(TestValue(Stat.RUN_THRESHOLD, 600.0)), run.runResult(3.0, null))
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
    }
}
