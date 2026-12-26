package app.opeka.core.route

import app.opeka.core.ftms.Readings
import app.opeka.core.ride.RideState
import app.opeka.core.ride.RideStatus
import app.opeka.core.ride.WorkoutClock
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import java.io.File
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewFeedTest {
    private val steps = listOf(
        WorkoutStep(Role.WARMUP, 300, 50.0, 70.0, null), WorkoutStep(Role.WORK, 300, 95.0, 95.0, null), WorkoutStep(Role.COOLDOWN, 300, 60.0, 45.0, null),
    )
    private val clock = WorkoutClock(steps)
    private val look = WorldLook(WorldTheme.MOUNTAIN, TimeOfDay.DAWN)
    private val feed = ViewFeed(7, look)

    private fun ride(watts: Int? = 100, status: RideStatus = RideStatus.RIDING, intensity: Int = 100) = RideState(
        "Invented name", status, started = true, readings = Readings(null, 85.0, watts, trainerSendsCadence = true), ftpWatts = 173,
        steps = steps, position = clock.position, clockRuns = status == RideStatus.RIDING, plannedWatts = 100.0, intensityPercent = intensity,
    )

    private fun send(ride: RideState, nowMs: Long = 0): List<JsonObject> = feed.messages(ride, nowMs).map { Json.parseToJsonElement(it).jsonObject }
    private fun types(sent: List<JsonObject>) = sent.map { it.getValue("type").jsonPrimitive.content }

    // VIEW-2, VIEW-9
    @Test
    fun `the road is sent at first and after every change of it, and the state always`() {
        assertEquals(listOf("world", "route", "state"), types(send(ride())))
        assertEquals(listOf("state"), types(send(ride())))
        clock.advance(10_000)
        assertEquals("""{"type":"state","m":120.0,"moving":true,"onTarget":false}""", feed.messages(ride(), 1).single())
        assertEquals(listOf("route", "state"), types(send(ride(intensity = 105))))
        clock.extend()
        assertEquals(listOf("route", "state"), types(send(ride(intensity = 105))))
        clock.skip()
        assertEquals(listOf("route", "state"), types(send(ride(intensity = 105))))
        assertEquals("false", send(ride(status = RideStatus.PAUSED, intensity = 105)).single()["moving"].toString())
        feed.change(WorldLook(WorldTheme.COAST, TimeOfDay.DUSK, Weather.FOG, leastReduction = 2, ViewSetup(ViewPreset.LOW, setOf(ViewToggle.CUE, ViewToggle.CAP))))
        assertEquals("""{"type":"world","theme":"coast","time":"dusk","weather":"fog","least":2,"preset":"low","off":["cap","cue"]}""", feed.messages(ride(intensity = 105), 2).first())
        assertEquals(listOf("state"), types(send(ride(intensity = 105))))
    }

    // VIEW-11, VIEW-12
    @Test
    fun `no theme comes twice in a row, and each has its own times of day and weather`() {
        repeat(50) { seed ->
            WorldTheme.entries.forEach { assertNotEquals(it, WorldTheme.next(it.wire, Random(seed))) }
        }
        assertEquals(WorldTheme.entries.toSet(), (0..50).map { WorldTheme.next(null, Random(it)) }.toSet())
        assertEquals(WorldTheme.MOUNTAIN, WorldTheme.of("simple"))
        assertEquals(listOf(TimeOfDay.SUNSET, TimeOfDay.DUSK), WorldTheme.COAST.times)
        assertEquals(8, WorldTheme.entries.size)
        assertEquals(listOf(TimeOfDay.NIGHT), WorldTheme.NEON.times)
        assertEquals(listOf(Weather.CLEAR, Weather.FOG, Weather.RAIN), WorldTheme.NEON.weathers)
        assertEquals(listOf(Weather.CLEAR, Weather.CLOUDY, Weather.FOG), WorldTheme.COAST.weathers)
        assertEquals(Weather.entries, WorldTheme.CITY.weathers)
        // The page must allow the same ones.
        val page = File("../../world/src/themes.ts").readText()
        WorldTheme.entries.forEach { theme ->
            assertTrue(theme.name, """${theme.wire}: { times: [${theme.times.joinToString { "\"${it.wire}\"" }}], weathers: [${theme.weathers.joinToString { "\"${it.wire}\"" }}] }""" in page)
        }
    }

    // VIEW-14
    @Test
    fun `the page knows the same presets and switches, and a phone starts with low`() {
        val page = File("../../world/src/options.ts").readText()
        ViewPreset.entries.forEach { assertTrue(it.name, "  ${it.wire}: { longSide:" in page) }
        assertTrue("TOGGLES = [${ViewToggle.entries.joinToString { "\"${it.wire}\"" }}]" in page)
        assertEquals(ViewPreset.HIGH, ViewPreset.defaultFor(800))
        assertEquals(ViewPreset.LOW, ViewPreset.defaultFor(411))
        assertEquals(null, ViewPreset.of("medium"))
    }

    @Test
    fun `reaching the next step sends no new road`() {
        send(ride())
        clock.advance(301_000)
        assertEquals(1, clock.position.stepIndex)
        assertEquals(listOf("state"), types(send(ride())))
    }

    // VIEW-3
    @Test
    fun `no name, watts, FTP or readings reach the view`() {
        val other = ride(watts = 20).copy(
            workoutName = "Another", ftpWatts = 290, readings = Readings(9.0, 61.0, 20, trainerSendsCadence = true), sentWatts = 30, plannedWatts = 240.0,
        )
        assertEquals(feed.messages(ride(watts = 987), 0), ViewFeed(7, look).messages(other, 0))
    }

    // VIEW-10
    @Test
    fun `on target needs 3 seconds within 5 percent`() {
        val target = OnTarget()
        fun ride(watts: Int?, status: RideStatus = RideStatus.RIDING) = this.ride(watts, status)
        fun hold(watts: Int, fromMs: Long, toMs: Long) = (fromMs..toMs step 250).map { target.isOn(ride(watts), it) }.last()
        assertFalse(hold(105, 0, 2_750))
        assertTrue(hold(105, 3_000, 3_000))
        assertTrue(hold(95, 3_250, 9_000))
        assertFalse(hold(94, 9_250, 13_000))
        assertTrue(hold(100, 13_250, 17_000))
        assertFalse("missing power", target.isOn(ride(null), 17_250))
        assertFalse("it starts again", target.isOn(ride(100), 17_500))
        assertTrue(hold(100, 17_750, 21_000))
        assertFalse("released", target.isOn(ride(100, RideStatus.RELEASED), 21_250))
        // One reading in a while, as after a slow packet.
        target.isOn(ride(100), 30_000)
        assertTrue(target.isOn(ride(300), 34_000))
        assertFalse(target.isOn(ride(300), 36_000))
    }

    // VIEW-2
    @Test
    fun `only three messages of the view are accepted`() {
        assertEquals(FromView.Ready, FromView.read("""{"type":"ready"}"""))
        assertEquals(FromView.Failed, FromView.read("""{"type":"error","reason":"context_lost"}"""))
        assertEquals(FromView.Performance(58, 40), FromView.read("""{"type":"performance","fps":58,"slowestMs":40}"""))
        assertEquals(
            FromView.Performance(60, 17, 3.4, 8, null, 1, 2200, 1376, 120, 149, 174_000),
            FromView.read("""{"type":"performance","fps":60,"slowestMs":17,"cpuMs":3.4,"slowestCpuMs":8,"gpuMs":null,"level":1,"width":2200,"height":1376,"refreshHz":120,"calls":149,"triangles":174000}"""),
        )
        for (other in listOf(
            null, "", "ready", "[]", """{"type":"pause"}""", """{"type":"performance"}""", """{"type":"ready","watts":200}""",
            """{"type":"error","reason":"${"x".repeat(600)}"}""",
        )) assertNull(other, FromView.read(other))
    }

    @Test
    fun `nothing is sent about a ride that has no steps yet`() {
        assertEquals(listOf("world"), types(send(RideState("Invented"))))
    }

    // VIEW-10
    @Test
    fun `a view that comes back is on target at once`() {
        val shared = OnTarget()
        // Watched without a view.
        for (second in 0L..5) shared.isOn(ride(), second * 1000)
        assertTrue(ViewFeed(7, look, shared).messages(ride(), 5_250).last().endsWith("\"onTarget\":true}"))
        assertTrue(ViewFeed(7, look).messages(ride(), 5_250).last().endsWith("\"onTarget\":false}"))
    }
}
