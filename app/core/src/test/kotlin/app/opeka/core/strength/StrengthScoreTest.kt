package app.opeka.core.strength

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

// STR-18
class StrengthScoreTest {
    private val monday = LocalDate.parse("2027-01-04")
    private val later = LocalDate.parse("2027-12-31")

    private fun lift(vararg weights: Double, id: String = "a", reps: Int = 10, done: Boolean = true, unit: WeightUnit = WeightUnit.LB) =
        WorkoutExercise(
            id, "Invented", ExerciseKind.WEIGHT, targetSets = weights.size, weightUnit = unit,
            sets = weights.map { StrengthSet(reps, weight = it, done = done) },
        )

    private fun score(vararg weeks: List<WorkoutExercise>, today: LocalDate = later) =
        StrengthScore.weekly(weeks.mapIndexed { index, done -> monday.plusWeeks(index.toLong()) to done }, today).map { it.second }

    private fun check(expected: List<Double>, actual: List<Double>) = assertEquals(expected.toList(), actual.map { Math.round(it * 1e6) / 1e6 })

    @Test
    fun `an exercise counts from its third week, and changes multiply`() {
        check(listOf(100.0, 102.0, 104.04), score(listOf(lift(80.0)), listOf(lift(100.0)), listOf(lift(102.0)), listOf(lift(104.04))))
    }

    @Test
    fun `a recovery week is left out`() {
        val weeks = listOf(80.0, 100.0, 50.0, 102.0).mapIndexed { index, weight -> monday.plusWeeks(index.toLong()) to listOf(lift(weight)) }
        check(listOf(100.0, 102.0), StrengthScore.weekly(weeks, later) { it == monday.plusWeeks(2) }.map { it.second })
    }

    // 75% of the change in one-rep max and 25% of the change in total weight
    @Test
    fun `one more set moves only the total`() {
        check(listOf(100.0, 125.0), score(listOf(lift(1.0)), listOf(lift(100.0)), listOf(lift(100.0, 100.0))))
        check(listOf(100.0, 100 * (1 + 0.75 * (4 / 3.0 / 1.2 - 1) + 0.25)).map { Math.round(it * 1e6) / 1e6 },
            score(listOf(lift(1.0)), listOf(lift(90.0, reps = 6)), listOf(lift(90.0, reps = 10).copy(sets = listOf(StrengthSet(10, weight = 90.0, done = true), StrengthSet(2, weight = 90.0, done = true))))))
    }

    @Test
    fun `each exercise is compared only with its own last week, also after a gap`() {
        val b = { weight: Double -> lift(weight, id = "b") }
        check(
            listOf(100.0, 100.0, 105.0),
            score(listOf(lift(50.0), b(10.0)), listOf(lift(50.0), b(10.0)), listOf(b(10.0)), listOf(lift(55.0), b(10.0))),
        )
    }

    @Test
    fun `holds, bodyweight, per-side exercises and sets without a tick are left out`() {
        val others = listOf(
            lift(50.0).copy(perSide = true),
            lift(50.0).copy(kind = ExerciseKind.BODYWEIGHT),
            WorkoutExercise("c", "Invented hold", ExerciseKind.TIMED, targetSets = 1, sets = listOf(StrengthSet(holdS = 30, done = true))),
            lift(50.0, done = false),
        )
        assertEquals(emptyList<Double>(), score(others, others, others))
    }

    @Test
    fun `the week in progress waits, and units don't matter`() {
        val weeks = arrayOf(listOf(lift(100.0)), listOf(lift(100.0)), listOf(lift(45.359237, unit = WeightUnit.KG)))
        check(listOf(100.0), score(*weeks, today = monday.plusDays(20)))
        check(listOf(100.0, 100.0), score(*weeks, today = monday.plusDays(21)))
    }
}
