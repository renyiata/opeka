package app.opeka.core.load

import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.Role
import app.opeka.core.workout.WorkoutStep
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.WorkoutExercise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoadTest {
    private fun step(minutes: Int, pct: Double, role: Role = Role.STEADY) = WorkoutStep(role, minutes * 60, pct, pct, null)

    private fun expected(vararg steps: WorkoutStep) = ExpectedRpe.of(steps.toList())!!

    private val warmup = step(10, 50.0, Role.WARMUP)

    // RPE-1: the worked examples in requirements section 7
    @Test
    fun `an easy ride feels harder the longer it is`() {
        assertEquals(2.5, expected(step(30, 65.0)).rpe, 1e-9)
        assertEquals(3.5, expected(step(45, 65.0)).rpe, 1e-9)
        assertEquals(3.5, expected(step(119, 65.0)).rpe, 1e-9)
        assertEquals(4.5, expected(step(180, 65.0)).rpe, 1e-9)
        assertEquals(1.5, expected(step(30, 50.0)).rpe, 1e-9)
    }

    // RPE-2
    @Test
    fun `intervals in one zone ignore everything around them`() {
        val threshold = SampleWorkouts.load().single { it.id == "sample-threshold-3x10" }
        assertEquals(ExpectedRpe(7.5, Zone.THRESHOLD), ExpectedRpe.of(threshold.expand()))
    }

    // RPE-3, RPE-8: the worked examples. On a tie the higher zone counts.
    @Test
    fun `later work counts more`() {
        val tempo = step(20, 85.0, Role.WORK)
        val threshold = step(20, 95.0, Role.WORK)
        assertEquals(ExpectedRpe(6.75, Zone.THRESHOLD), expected(warmup, tempo, threshold))
        assertEquals(ExpectedRpe(6.25, Zone.THRESHOLD), expected(warmup, threshold, tempo))
        assertEquals(Zone.TEMPO, expected(warmup, step(21, 85.0, Role.WORK), threshold).zone)
    }

    // RPE-5 and its acceptance test in section 13
    @Test
    fun `only a rating far outside the normal range leads to a question`() {
        val easy = expected(step(60, 65.0))
        assertEquals(RpeCheck.FAR_HARDER, easy.check(8))
        assertEquals(RpeCheck.USUAL, easy.check(7))
        assertEquals(RpeCheck.USUAL, easy.check(1))
        // More than 4 above, although it is below 8.
        assertEquals(RpeCheck.FAR_HARDER, expected(step(30, 65.0)).check(7))
        val vo2 = expected(warmup, step(20, 110.0, Role.WORK))
        assertEquals(RpeCheck.FAR_EASIER, vo2.check(2))
        assertEquals(RpeCheck.FAR_EASIER, vo2.check(4))
        assertEquals(RpeCheck.USUAL, vo2.check(5))
        assertEquals(RpeCheck.USUAL, vo2.check(10))
    }

    // Requirements section 8: a workout cut short
    @Test
    fun `a ride that never reached its main set counts as the whole workout`() {
        val whole = listOf(warmup, step(20, 95.0, Role.WORK))
        assertNull(ExpectedRpe.of(listOf(warmup)))
        assertEquals(7.5, ExpectedRpe.ofRidden(listOf(warmup), whole)!!.rpe, 1e-9)
        val longRide = listOf(step(130, 65.0))
        assertEquals(2.5, ExpectedRpe.ofRidden(listOf(step(20, 65.0)), longRide)!!.rpe, 1e-9)
    }

    // LOAD: the table in requirements section 8
    @Test
    fun `stress from RPE follows the table`() {
        val perHour = (1..10).map { Stress.fromRpe(3600, it.toDouble()) }
        assertEquals(listOf(20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 100.0, 120.0, 140.0), perHour)
        assertEquals(45.0, Stress.fromRpe(3600, 3.5), 1e-9)
        assertEquals(35.0, Stress.fromRpe(1800, 6.0), 1e-9)
        assertEquals(90.0, Stress.fromRpe(3600, 7.5), 1e-9)
    }

    @Test
    fun `one hour at FTP is 100`() {
        assertEquals(100.0, Stress.fromPower(List(3600) { 140.0 }, 140)!!, 1e-9)
        assertEquals(25.0, Stress.fromPower(List(3600) { 70.0 }, 140)!!, 1e-9)
        assertEquals(100.0, Stress.planned(listOf(step(60, 100.0)))!!, 1e-9)
    }

    @Test
    fun `hard parts weigh more than the average power`() {
        val uneven = List(1800) { 100.0 } + List(1800) { 200.0 }
        assertEquals(170.8, Stress.normalizedPower(uneven)!!, 0.3)
    }

    // Missing data is never 0.
    @Test
    fun `seconds without a reading are left out`() {
        val gaps = List(3600) { if (it % 100 < 40) null else 140.0 }
        assertEquals(140.0, Stress.normalizedPower(gaps)!!, 1e-6)
        assertNull(Stress.fromPower(List(3600) { null }, 140))
        assertNull(Stress.fromPower(List(29) { 140.0 }, 140))
        assertNull(Stress.fromPower(emptyList(), 140))
    }

    // UI-4: the zone table
    @Test
    fun `an easy ride stays low in the graph`() {
        val ends = listOf(0.0, 55.0, 56.0, 75.0, 76.0, 90.0, 91.0, 105.0, 120.0, 300.0).map(::effortOf)
        assertEquals(listOf(0.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0), ends)
    }

    // UI-13
    @Test
    fun `difficulty follows the expected RPE`() {
        assertEquals(
            listOf(Difficulty.EASY, Difficulty.MEDIUM, Difficulty.MEDIUM, Difficulty.HARD),
            listOf(4.9, 5.0, 7.9, 8.0).map(Difficulty::of),
        )
    }

    // UI-12
    @Test
    fun `durations are written in one way`() {
        assertEquals(
            listOf("0 min", "45 min", "1 hr", "1 hr, 5 min", "2 hr", "2 hr, 5 min"),
            listOf(0L, 2700, 3599, 3900, 7200, 7500).map(::durationText),
        )
    }

    // STR-17
    @Test
    fun `a strength workout is estimated from its sets`() {
        val workout = StrengthSets(listOf(3, 2, 2))
        assertEquals(1050, workout.seconds)
        assertEquals(7.0, workout.rpe, 1e-9)
        assertEquals("only the 30 seconds of each of 30 sets", 20.0, StrengthSets(List(10) { 3 }).stress, 1e-9)
        assertEquals("the same from the length alone", 20.0, StrengthSets.stressOfTime(75 * 60, 7.0), 1e-9)
        assertEquals(listOf(30, 120, 30, 120, 30, 180, 30, 120, 30, 180, 30, 120, 30), workout.blocks().map { it.seconds })
        assertEquals(listOf(7.0), workout.blocks().map { it.at(0.0) }.filter { it > 0 }.distinct())
        assertEquals("one set of one exercise", 30, StrengthSets(listOf(1)).seconds)
    }

    // STR-20
    @Test
    fun `lower body sets count double, and take no longer`() {
        val upper = WorkoutExercise("a", "Invented lift", ExerciseKind.WEIGHT, targetSets = 15)
        val lower = upper.copy(exerciseId = "b", lower = true)
        assertEquals(10.0, StrengthSets(listOf(15), listOf(upper)).stress, 1e-9)
        assertEquals(20.0, StrengthSets(listOf(15), listOf(lower)).stress, 1e-9)
        assertEquals("the whole body in the taper", 30.0, StrengthSets(listOf(15, 15), listOf(lower, upper)).stress, 1e-9)
        assertEquals(StrengthSets(listOf(15), listOf(upper)).seconds, StrengthSets(listOf(15), listOf(lower)).seconds)
    }

    // LOG-7, LOG-8 for sports without a zone table entry
    @Test
    fun `other sports are checked against the effort they were designed for`() {
        assertEquals(RpeCheck.FAR_HARDER, checkRpe(4.0, easy = true, reported = 8))
        assertEquals(RpeCheck.USUAL, checkRpe(4.0, easy = false, reported = 8))
        assertEquals(RpeCheck.FAR_EASIER, checkRpe(7.5, easy = false, reported = 3))
    }

    // UI-4
    @Test
    fun `a ramp follows the zone table along its way`() {
        val ramp = EffortBlock.ofSteps(listOf(WorkoutStep(Role.WARMUP, 600, 55.0, 75.0, null))).single()
        assertEquals(2.0, ramp.at(0.0), 1e-9)
        assertEquals(4.0, ramp.at(1.0), 1e-9)
        assertEquals(effortOf(65.0), ramp.at(0.5), 1e-9)
    }
}
