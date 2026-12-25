package app.opeka.core.route

import app.opeka.core.ride.WorkoutClock
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class RouteGeneratorTest {
    private val generator = RouteGenerator()
    private val speed = ViewConfig.DEFAULT.speedMps

    private fun step(role: Role, seconds: Int, pct: Double, toPct: Double = pct) = WorkoutStep(role, seconds, pct, toPct, null)

    private val warmup = step(Role.WARMUP, 600, 45.0, 75.0)
    private val work = step(Role.WORK, 300, 95.0)
    private val rest = step(Role.RECOVER, 120, 55.0)
    private val cooldown = step(Role.COOLDOWN, 300, 60.0, 45.0)
    private val intervals = listOf(warmup, work, rest, work, cooldown)

    private fun WorkoutClock.route(intensity: Int = 100, seed: Int = 7) = generator.route(steps, position, intensity, seed)
    private fun routeOf(vararg steps: WorkoutStep, intensity: Int = 100) = WorkoutClock(steps.toList()).route(intensity)
    private fun Route.slopeAfter(seconds: Number) = slopeAt(seconds.toDouble() * speed)
    private fun at(seconds: Number) = seconds.toDouble() * speed

    // VIEW-6
    @Test
    fun `the slope follows the target`() {
        for ((pct, slope) in listOf(55.0 to -1.0, 75.0 to 3.0, 95.0 to 7.0, 120.0 to 12.0, 20.0 to -3.0, 150.0 to 15.0)) {
            assertEquals(slope, routeOf(step(Role.WORK, 600, pct)).slopeAfter(300), 1e-9)
        }
        assertEquals("110% of 95%", 8.9, routeOf(work, intensity = 110).slopeAfter(150), 1e-9)
    }

    // VIEW-6
    @Test
    fun `a ramp changes the slope gradually and stops at the limits`() {
        val route = routeOf(step(Role.WARMUP, 600, 60.0, 80.0))
        assertEquals(listOf(0.0, 1.0, 2.0, 4.0), listOf(0, 150, 300, 600).map { route.slopeAfter(it) }.map { Math.round(it * 1000) / 1000.0 })
        val steep = routeOf(step(Role.WORK, 100, 115.0, 155.0))
        assertEquals(13.0, steep.slopeAfter(25), 1e-6)
        assertEquals(15.0, steep.slopeAfter(50), 1e-6)
        assertEquals(15.0, steep.slopeAfter(90), 1e-6)
    }

    // VIEW-6: a join takes 4 seconds, half of it on each side
    @Test
    fun `joins are smooth, also between very short steps`() {
        val route = routeOf(work, rest)
        assertEquals(listOf(7.0, 7.0, 3.0, -1.0, -1.0), listOf(290, 298, 300, 302, 310).map { route.slopeAfter(it) })
        val short = routeOf(*Array(20) { step(Role.WORK, if (it % 2 == 0) 1 else 3, if (it % 2 == 0) 120.0 else 55.0) })
        assertTrue(short.slopes.zipWithNext().all { (a, b) -> a.m < b.m })
        // Never steeper than the workout calls for.
        assertTrue(short.slopes.all { it.value in -1.0..12.0 })
    }

    // VIEW-5
    @Test
    fun `each stretch is as long as its time, and the position follows the workout clock`() {
        val clock = WorkoutClock(intervals)
        assertEquals(at(1620), clock.route().endM, 1e-9)
        assertEquals(listOf(at(600), at(1020)), clock.route().intervals)
        clock.advance(700_000)
        assertEquals(at(700), generator.metersAt(clock.position), 1e-9)
    }

    // VIEW-7
    @Test
    fun `start and finish without a warmup, a cooldown or roles`() {
        fun lines(vararg steps: WorkoutStep) = routeOf(*steps).let { listOf(it.startM, it.finishM) }
        val steady = step(Role.STEADY, 600, 65.0)
        assertEquals(listOf(at(600), at(1320)), lines(*intervals.toTypedArray()))
        assertEquals(listOf(0.0, at(300)), lines(work, cooldown))
        assertEquals(listOf(at(1200), at(1500)), lines(warmup, warmup, work))
        assertEquals("only a warmup at the beginning counts", listOf(0.0, at(300)), lines(work, warmup))
        assertEquals(listOf(at(600), at(1200)), lines(warmup, steady, cooldown))
        assertEquals("work before steady", listOf(0.0, at(300)), lines(work, steady))
        assertEquals("no usable role", listOf(0.0, at(420)), lines(rest, cooldown))
    }

    // VIEW-7, VIEW-9
    @Test
    fun `a skip goes on with the next step where the vehicle is`() {
        val clock = WorkoutClock(intervals)
        clock.advance(200_000)
        val before = generator.metersAt(clock.position)
        clock.skip()
        val route = clock.route()
        assertEquals(before, generator.metersAt(clock.position), 0.0)
        assertEquals("the start line is at the new step", at(200), route.startM!!, 1e-9)
        assertEquals(at(200 + 720), route.finishM!!, 1e-9)
        assertEquals(7.0, route.slopeAfter(210), 1e-9)
        assertEquals(at(200 + 1020), route.endM, 1e-9)
    }

    // VIEW-9
    @Test
    fun `a minute more makes the stretch longer and moves the finish`() {
        val clock = WorkoutClock(intervals)
        clock.advance(300_000)
        clock.extend()
        val route = clock.route()
        assertEquals(at(660), route.startM!!, 1e-9)
        assertEquals(at(1380), route.finishM!!, 1e-9)
        // The ramp was at 60% and reaches 75% over the 6 minutes left.
        assertEquals(0.0, route.slopeAfter(300), 0.02)
        assertEquals(1.5, route.slopeAfter(480), 0.01)
        assertEquals("no second interval start", listOf(at(660), at(1080)), route.intervals)
        clock.advance(400_000)
        clock.extend()
        assertEquals(listOf(at(660), at(1140)), clock.route().intervals)
    }

    // VIEW-9, VIEW-13
    @Test
    fun `changes during the ride keep every bend and the length`() {
        val clock = WorkoutClock(intervals)
        val planned = clock.route()
        val easier = clock.route(intensity = 90)
        assertEquals(planned.headings, easier.headings)
        assertEquals(planned.scenery, easier.scenery)
        assertEquals(planned.endM, easier.endM, 0.0)
        assertNotEquals(planned.slopes, easier.slopes)
        clock.extend()
        assertEquals(planned.headings, clock.route().headings.take(planned.headings.size))
    }

    // VIEW-7, TEST-1
    @Test
    fun `a ramp test shows its finish only once I stopped`() {
        val clock = WorkoutClock(listOf(warmup) + List(10) { step(Role.TEST, 60, 50.0 + 6 * it) } + cooldown)
        assertNull(clock.route().finishM)
        clock.advance(750_000)
        assertNull(clock.route().finishM)
        while (clock.step?.role == Role.TEST) clock.skip()
        assertEquals(at(750), clock.route().finishM!!, 1e-9)
        assertEquals(at(750 + 300), clock.route().endM, 1e-9)
    }

    // VIEW-13
    @Test
    fun `the same seed and workout always give the same road`() {
        assertEquals(WorkoutClock(intervals).route(), WorkoutClock(intervals).route())
        assertNotEquals(WorkoutClock(intervals).route().headings, WorkoutClock(intervals).route(seed = 8).headings)
        // Rebuilt from a saved position (RIDE-7).
        val clock = WorkoutClock(intervals)
        clock.advance(200_000)
        clock.skip()
        clock.advance(30_000)
        assertEquals(clock.route(), WorkoutClock(intervals, clock.position).route())
    }

    // VIEW-6, VIEW-11
    @Test
    fun `long rides bend gently and change their scenery`() {
        for (seed in listOf(1, -5, 123_456_789, Int.MIN_VALUE)) {
            val route = WorkoutClock(listOf(step(Role.STEADY, 3 * 3600, 65.0))).route(seed = seed)
            assertTrue(route.headings.all { abs(it.value) <= 35 })
            assertTrue(route.headings.last().m >= route.endM + ViewConfig.DEFAULT.viewM)
            val gaps = route.scenery.zipWithNext { a, b -> (b.m - a.m) / speed / 60 }
            assertTrue("$gaps", gaps.size in 8..18 && gaps.all { it in 9.99..20.01 })
            assertTrue(route.scenery.zipWithNext().none { (a, b) -> a.value == b.value })
            assertTrue(route.scenery.all { it.value in 0.0..3.0 })
        }
    }

    @Test
    fun `a finished ride and one from an old version still have a road`() {
        val clock = WorkoutClock(intervals)
        clock.advance(650_000)
        val old = WorkoutClock(intervals, clock.position.copy(doneStepsMs = emptyList())).route()
        assertNull(old.startM)
        assertEquals(at(600), old.fromM, 1e-9)
        assertEquals(at(1320), old.finishM!!, 1e-9)
        clock.advance(10_000_000)
        assertTrue(clock.isOver)
        assertEquals(at(1620), clock.route().endM, 1e-9)
        clock.route().slopeAt(0.0)
        val allSkipped = WorkoutClock(intervals)
        while (!allSkipped.isOver) allSkipped.skip()
        assertEquals(0.0, allSkipped.route().endM, 0.0)
    }

    // VIEW-3
    @Test
    fun `the road tells no watts and no name`() {
        val json = WorkoutClock(intervals).route().toJson()
        for (word in listOf("watt", "ftp", "pct", "name", "role")) assertFalse(word, word in json.lowercase())
    }
}
