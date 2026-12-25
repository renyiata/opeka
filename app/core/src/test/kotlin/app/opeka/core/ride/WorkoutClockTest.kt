package app.opeka.core.ride

import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkoutClockTest {
    private val ramp = WorkoutStep(Role.WARMUP, 600, 50.0, 75.0, null)
    private val work = WorkoutStep(Role.WORK, 600, 95.0, 95.0, null)
    private val clock = WorkoutClock(listOf(ramp, work))

    // RIDE-2
    @Test
    fun `a ramp moves evenly and the next step starts at its own target`() {
        assertEquals(50.0, clock.percent!!, 0.0)
        clock.advance(300_000)
        assertEquals(62.5, clock.percent!!, 1e-9)
        assertEquals(300_000, clock.stepLeftMs)
        assertEquals(900_000, clock.workoutLeftMs)
        clock.advance(300_000)
        assertEquals(work, clock.step)
        assertEquals(95.0, clock.percent!!, 0.0)
    }

    // RIDE-2
    @Test
    fun `time past the end of a step counts toward the next`() {
        clock.advance(600_250)
        assertEquals(250, clock.position.stepElapsedMs)
        assertEquals(600_250, clock.position.workoutMs)
    }

    // RIDE-2
    @Test
    fun `the clock stops at the end of the workout`() {
        clock.advance(5_000_000)
        assertTrue(clock.isOver)
        assertEquals(1_200_000, clock.position.workoutMs)
        assertEquals(0, clock.workoutLeftMs)
        assertNull(clock.percent)
    }

    // RIDE-4
    @Test
    fun `extending a ramp spreads the rest over the remaining time plus a minute`() {
        clock.advance(300_000)
        clock.extend()
        assertEquals("no jump", 62.5, clock.percent!!, 1e-9)
        assertEquals(360_000, clock.stepLeftMs)
        clock.advance(180_000)
        assertEquals(68.75, clock.percent!!, 1e-9)
        clock.extend()
        assertEquals(68.75, clock.percent!!, 1e-9)
        clock.advance(239_999)
        assertEquals(75.0, clock.percent!!, 0.001)
        clock.advance(1)
        assertEquals(work, clock.step)
    }

    // RIDE-4
    @Test
    fun `extending a steady step keeps its target`() {
        clock.skip()
        clock.advance(599_000)
        clock.extend()
        assertEquals(61_000, clock.stepLeftMs)
        assertEquals(95.0, clock.percent!!, 0.0)
    }

    // RIDE-4
    @Test
    fun `skipping does not count the part skipped, and skipping the last step ends the workout`() {
        clock.advance(10_000)
        clock.skip()
        assertEquals(work, clock.step)
        assertEquals(10_000, clock.position.workoutMs)
        clock.skip()
        assertTrue(clock.isOver)
        clock.skip()
        clock.extend()
        assertTrue(clock.isOver)
    }

    // RIDE-7
    @Test
    fun `it goes on from a saved position, including an extended ramp`() {
        clock.advance(200_000)
        clock.extend()
        clock.advance(100_000)
        val restored = WorkoutClock(listOf(ramp, work), clock.position)
        clock.advance(50_000)
        restored.advance(50_000)
        assertEquals(clock.position, restored.position)
        assertEquals(clock.percent!!, restored.percent!!, 0.0)
    }

    // RIDE-3: the graph keeps power above the step it was ridden in
    @Test
    fun `done steps are as long as they were ridden`() {
        val planned = listOf(ramp, work).map { it.seconds * 1000L }
        assertEquals(planned, clock.stepsMs)
        clock.extend()
        assertEquals(listOf(planned[0] + 60_000, planned[1]), clock.stepsMs)
        clock.advance(100_000)
        clock.skip()
        assertEquals(listOf(100_000, planned[1]), clock.stepsMs)
        assertEquals(clock.stepsMs, WorkoutClock(listOf(ramp, work), clock.position).stepsMs)
    }

    // RIDE-2
    @Test
    fun `the threshold workout lasts 65 minutes`() {
        val steps = SampleWorkouts.load().first { it.id == "sample-threshold-3x10" }.expand()
        assertEquals(65 * 60_000L, WorkoutClock(steps).workoutLeftMs)
    }
}
