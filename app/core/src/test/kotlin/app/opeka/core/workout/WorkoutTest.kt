package app.opeka.core.workout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import kotlin.math.roundToInt

class WorkoutTest {
    private val sampleFtp = 140
    private val bundled = SampleWorkouts.load().associateBy { it.id }
    private val threshold = bundled.getValue("sample-threshold-3x10")

    private fun wattsAt(step: WorkoutStep, elapsedMs: Long) =
        percentOfFtpToWatts(step.percentAt(elapsedMs), sampleFtp).roundToInt()

    // RIDE-2: requirements section 7, example workout
    @Test
    fun `threshold example has 8 steps and lasts 65 minutes`() {
        val steps = threshold.expand()
        assertEquals(8, steps.size)
        assertEquals(65 * 60, steps.sumOf { it.seconds })
        assertEquals(
            listOf(Role.WARMUP, Role.WORK, Role.RECOVER, Role.WORK, Role.RECOVER, Role.WORK, Role.RECOVER, Role.COOLDOWN),
            steps.map { it.role },
        )
    }

    // RIDE-2
    @Test
    fun `threshold example gives the documented watts at the sample FTP`() {
        val steps = threshold.expand()
        assertEquals(70, wattsAt(steps[0], 0))
        assertEquals(105, wattsAt(steps[0], 600_000))
        assertEquals(133, wattsAt(steps[1], 0))
        assertEquals(133, wattsAt(steps[1], 600_000))
        assertEquals(77, wattsAt(steps[2], 0))
        assertEquals(84, wattsAt(steps[7], 0))
        assertEquals(63, wattsAt(steps[7], 600_000))
    }

    // RIDE-3
    @Test
    fun `repeated steps know their round`() {
        val steps = threshold.expand()
        assertNull(steps.first().repeat)
        assertEquals(RepeatPosition(2, 3), steps[3].repeat)
        assertEquals(RepeatPosition(3, 3), steps[6].repeat)
    }

    // RIDE-2
    @Test
    fun `a ramp changes evenly and stops at its ends`() {
        val ramp = threshold.expand().first()
        assertEquals(62.5, ramp.percentAt(300_000), 1e-9)
        assertEquals(50.0, ramp.percentAt(-1), 1e-9)
        assertEquals(75.0, ramp.percentAt(700_000), 1e-9)
    }

    // RIDE-8: architecture section 3
    @Test
    fun `starting week rides are bundled`() {
        assertEquals(3, bundled.size)
        val short = bundled.getValue("endurance-45").expand().single()
        assertEquals(45 * 60, short.seconds)
        assertEquals(85, wattsAt(short, 0))
        val long = bundled.getValue("endurance-60").expand().single()
        assertEquals(60 * 60, long.seconds)
        assertEquals(88, wattsAt(long, 0))
    }

    @Test
    fun `a minimal valid file is accepted`() {
        assertEquals("Test", WorkoutJson.parse(file()).name)
    }

    @Test
    fun `bad files are rejected`() {
        val bad = mapOf(
            "not JSON" to "hello",
            "cut off" to file().dropLast(5),
            "unknown schema" to file(schema = "2"),
            "blank id" to file(id = " "),
            "version 0" to file(version = "0"),
            "other sport" to file(sport = "run"),
            "no steps" to file(steps = ""),
            "missing pct" to file(steps = """{"type":"steady","role":"work","seconds":60}"""),
            "unknown field" to file(steps = """{"type":"steady","role":"work","seconds":60,"pct":60,"watts":90}"""),
            "unknown type" to file(steps = """{"type":"sprint","role":"work","seconds":60,"pct":60}"""),
            "unknown role" to file(steps = """{"type":"steady","role":"rest","seconds":60,"pct":60}"""),
            "zero seconds" to file(steps = """{"type":"steady","role":"work","seconds":0,"pct":60}"""),
            "negative pct" to file(steps = """{"type":"steady","role":"work","seconds":60,"pct":-1}"""),
            "pct not a number" to file(steps = """{"type":"steady","role":"work","seconds":60,"pct":NaN}"""),
            "infinite pct" to file(steps = """{"type":"steady","role":"work","seconds":60,"pct":1e999}"""),
            "negative ramp end" to
                file(steps = """{"type":"ramp","role":"work","seconds":60,"from_pct":50,"to_pct":-5}"""),
            "zero repeats" to file(steps = """{"type":"repeat","count":0,"steps":[$STEADY]}"""),
            "empty repeat" to file(steps = """{"type":"repeat","count":2,"steps":[]}"""),
            "nested repeat" to file(
                steps = """{"type":"repeat","count":2,"steps":[{"type":"repeat","count":2,"steps":[$STEADY]}]}""",
            ),
            "too long" to file(steps = """{"type":"repeat","count":2147483647,"steps":[$STEADY]}"""),
        )
        for ((reason, text) in bad) {
            assertThrows(reason, InvalidWorkoutException::class.java) { WorkoutJson.parse(text) }
        }
    }

    private fun file(
        schema: String = "1",
        id: String = "test",
        version: String = "1",
        sport: String = "bike",
        steps: String = STEADY,
    ) = """{"schema":$schema,"id":"$id","version":$version,"name":"Test","sport":"$sport","steps":[$steps]}"""

    private companion object {
        const val STEADY = """{"type":"steady","role":"work","seconds":60,"pct":60}"""
    }

    // RIDE-7
    @Test
    fun `a workout is the same after writing and reading it`() {
        SampleWorkouts.load().forEach { assertEquals(it, WorkoutJson.parse(WorkoutJson.write(it))) }
    }
}
