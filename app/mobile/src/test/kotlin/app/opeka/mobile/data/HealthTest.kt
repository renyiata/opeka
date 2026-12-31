package app.opeka.mobile.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class HealthTest {
    private val today = LocalDate.parse("2027-01-20")
    private val injury = InjuryIllness("injury", "2027-01-04", location = "knee", severity = 5)

    private fun health(record: InjuryIllness, vararg checks: Pair<Int, Int>, workouts: List<LoggedWorkout> = emptyList(), plan: SeasonPlan = season) = Health(
        today,
        listOf("one" to record),
        checks.map { (day, rating) -> InjuryCheck("one", "2027-01-%02d".format(day), rating) },
        dayWorkouts(workouts.mapIndexed { index, it -> LogEntry("log-$index", it) }, emptyList(), emptyMap(), today, ZoneId.of("UTC"), plan),
        plan,
    )

    private val season = TestPlans.season(TestPlans.run("run", "2027-01-20"))

    private fun ran(day: Int, reason: String? = null) = LoggedWorkout(LoggedSport.RUN, "2027-01-%02d".format(day), 1200, endReason = reason)

    // PAIN-4: the same cases as server/tests/test_health.py
    @Test
    fun `an injury is over after a week without a high rating`() {
        fun isOver(vararg checks: Pair<Int, Int>) = health(injury, *checks).toCheck.isEmpty()
        assertEquals(false, isOver())
        assertEquals(false, isOver(6 to 2, 12 to 2))
        assertEquals(true, isOver(6 to 2, 13 to 1))
        assertEquals(false, isOver(6 to 2, 8 to 3, 9 to 2, 13 to 2))
        assertEquals(true, isOver(6 to 2, 8 to 3, 9 to 2, 16 to 2))
    }

    // PAIN-2
    @Test
    fun `another sport is offered for a high rating or one that rises with each run`() {
        fun offered(record: InjuryIllness, vararg checks: Pair<Int, Int>) = health(record, *checks, workouts = listOf(ran(12), ran(15))).otherSport != null
        assertEquals(true, offered(injury))
        // The rating that PAIN-2 names, and the one below it.
        assertEquals(true, offered(injury.copy(severity = 4)))
        assertEquals(false, offered(injury.copy(severity = 3)))
        assertEquals(false, offered(injury, 18 to 3))
        assertEquals(true, offered(injury, 12 to 1, 15 to 2, 20 to 3))
        assertEquals(false, offered(injury, 12 to 1, 15 to 3, 20 to 3))
        assertEquals(false, offered(injury.copy(location = "shoulder")))
    }

    // PAIN-1
    @Test
    fun `hard workouts need a yes only if they were held`() {
        fun asks(record: InjuryIllness, vararg checks: Pair<Int, Int>, workouts: List<LoggedWorkout> = emptyList()) =
            health(record, *checks, workouts = workouts).toClear.isNotEmpty()
        assertEquals(true, asks(injury, 6 to 2, 13 to 1))
        assertEquals(false, asks(injury, 6 to 2, 12 to 1))
        assertEquals(false, asks(injury.copy(severity = 2), 13 to 1))
        val shoulder = injury.copy(location = "shoulder")
        assertEquals(false, asks(shoulder, 6 to 2, 13 to 1))
        assertEquals(true, asks(shoulder, 6 to 2, 13 to 1, workouts = listOf(ran(5, "injury"))))
        assertEquals(false, asks(injury.copy(clearedOn = "2027-01-14"), 6 to 2, 13 to 1))
        assertEquals(false, asks(injury.copy(notClearedOn = "2027-01-14"), 6 to 2, 13 to 1))
        assertEquals(true, asks(injury.copy(notClearedOn = "2027-01-13"), 6 to 2, 13 to 1))
    }

    @Test
    fun `what began before the season or is missing`() {
        val old = health(injury.copy(day = "2026-12-01"))
        assertEquals(true, old.toCheck.isEmpty())
        assertEquals(null, health(injury, workouts = listOf(ran(6, "injury"))).unlogged)
        assertEquals("illness", health(injury, workouts = listOf(ran(6, "illness"))).unlogged)
        assertEquals(null, health(injury, workouts = listOf(ran(6, "time"))).unlogged)
    }

    // STR-9, STR-8
    @Test
    fun `sets after a break`() {
        fun sets(plan: PlannedWorkout, sets: Int): Int {
            val lift = LogEntry("lift", Exercise("Plank", app.opeka.core.strength.ExerciseKind.TIMED, sets = sets, holdS = 30, lower = 0))
            return dayWorkouts(listOf(lift), emptyList(), emptyMap(), today, ZoneId.of("UTC"), SeasonPlan(listOf(plan))).single().exercises.single().targetSets
        }
        val lower = TestPlans.of(TestPlans.lift("lift", "2027-01-20")).workouts.single()
        assertEquals(2, sets(lower, 3))
        assertEquals(2, sets(lower.copy(halfSets = false, fewerSets = 1), 3))
        assertEquals(1, sets(lower.copy(halfSets = false, fewerSets = 1), 1))
    }
}
