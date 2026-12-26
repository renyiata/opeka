package app.opeka.core.workout

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WithoutFtpTest {
    // TEST-8
    @Test
    fun `the first tests rise in watts to a fixed limit`() {
        fun ramp(test: FirstTest) = test.workout("t").expand().filter { it.role == Role.TEST }.map { (it.fromPct * test.referenceWatts / 100).toInt() }
        assertEquals((50..200 step 10).toList(), ramp(FirstTest.GENTLE))
        assertEquals((100..400 step 20).toList(), ramp(FirstTest.STANDARD))
        FirstTest.entries.forEach { assertEquals(listOf(it.startWatts, it.mostWatts), listOf(ramp(it).first(), ramp(it).last())) }
    }

    // TEST-8: the numbers in the library are the ones the app uses
    @Test
    fun `the values are those of rule P55`() {
        val rule = File("../../library/rules.yaml").readText().substringAfter("id: P55-WITHOUT-VALUES").substringBefore("\n  - id:")
        fun line(name: String) = Regex("$name: \\{(.*)\\}").find(rule)!!.groupValues[1].split(", ").map { it.substringAfter(": ").toInt() }
        FirstTest.entries.forEach { assertEquals(listOf(it.startWatts, it.stepWatts, it.mostWatts), line(it.name.lowercase() + "_test")) }
        assertEquals(listOf(ByFeel.START_WATTS, ByFeel.STEP_WATTS, ByFeel.MOST_WATTS), line("by_feel"))
        assertTrue("pool_pace_s_per_100yd: $USUAL_POOL_PACE_S\n" in rule)
    }

    @Test
    fun `a ride by feel is as long as the planned one and survives being saved`() {
        val planned = SampleWorkouts.load().first()
        val ride = ByFeel.of(planned, "new")
        assertEquals(planned.expand().sumOf { it.seconds }, ride.expand().sumOf { it.seconds })
        assertTrue(ride.isByFeel)
        assertEquals(ride, WorkoutJson.parse(WorkoutJson.write(ride)))
        assertFalse("other workouts are written as before", "reference_watts" in WorkoutJson.write(planned))
    }

    @Test
    fun `no other reference is accepted`() {
        val ride = ByFeel.of(SampleWorkouts.load().first(), "new")
        listOf(0, 99, 200, 1000).forEach { watts ->
            assertThrows(IllegalArgumentException::class.java) { ride.copy(referenceWatts = watts) }
        }
        assertThrows(IllegalArgumentException::class.java) { FirstTest.GENTLE.workout("t").copy(referenceWatts = 400) }
    }
}
