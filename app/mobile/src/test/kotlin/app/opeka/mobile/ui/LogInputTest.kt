package app.opeka.mobile.ui

import app.opeka.core.ride.EndReason
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthSet
import app.opeka.core.strength.WeightUnit
import app.opeka.core.workout.SampleWorkouts
import app.opeka.mobile.data.CustomWorkout
import app.opeka.mobile.data.Exercise
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideAnswers
import app.opeka.mobile.data.rideOrNull
import app.opeka.mobile.data.strengthOrNull
import java.time.LocalDate
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every value is invented. */
class LogInputTest {
    @After
    fun usualUnits() {
        Shown.units = UnitChoice()
    }

    private val today = LocalDate.parse("2027-01-05")
    private val blank = LoggedWorkout(LoggedSport.SWIM, "2027-01-05", 1050, water = "pool")

    // LOG-2
    @Test
    fun `what is left blank stays blank`() {
        assertEquals(mapOf(Field.MINUTES to "18", Field.STATUS to "completed", Field.WATER to "pool"), blank.toInput())
        assertEquals("the exact planned duration is kept", blank, blank.toInput().toLog(blank))
        assertNull("a duration is needed", (blank.toInput() - Field.MINUTES).toLog(blank))
    }

    // LOG-2
    @Test
    fun `the planned time stays marked as estimated until I type one`() {
        val planned = blank.copy(durationEstimated = true)
        assertEquals(true, planned.toInput().toLog(planned)!!.durationEstimated)
        assertEquals(true, (planned.toInput() + (Field.DISTANCE to "1000")).toLog(planned)!!.durationEstimated)
        val typed = planned.toInput().withTime(Field.MINUTES, "").withTime(Field.MINUTES, "18").toLog(planned)!!
        assertNull("the same time, but mine", typed.durationEstimated)
        assertNull(planned.toInput().withTime(Field.MINUTES, "21").toLog(planned)!!.durationEstimated)
        assertNull("and it stays mine", typed.toInput().toLog(typed)!!.durationEstimated)
    }

    @Test
    fun `entered values are stored in metric units`() {
        val input = blank.toInput() + mapOf(
            Field.HOURS to "1", Field.MINUTES to "5", Field.DISTANCE to "1500", Field.HR to "0", Field.NOTES to "  ",
        )
        val log = input.toLog(blank)!!
        assertEquals(3900, log.durationS)
        assertEquals(1371.6, log.distanceM!!, 1e-9)
        assertNull("0 bpm is no heart rate", log.avgHr)
        assertNull(log.notes)
        val run = blank.copy(sport = LoggedSport.RUN, water = null)
        val ran = (run.toInput() + mapOf(Field.DISTANCE to "3.1", Field.ELEVATION to "100", Field.FLUIDS to "20")).toLog(run)!!
        assertEquals(4988.9664, ran.distanceM!!, 1e-9)
        assertEquals(30.48, ran.elevationM!!, 1e-9)
        assertEquals(591, ran.fluidsMl)
        assertEquals("20", ran.toInput()[Field.FLUIDS])
    }

    @Test
    fun `entered in metric units, the same is stored (UI-15)`() {
        Shown.units = UnitChoice(metric = true, pool = "25m")
        val swum = (blank.toInput() + (Field.DISTANCE to "1500")).toLog(blank)!!
        assertEquals(1500.0, swum.distanceM!!, 1e-9)
        val run = blank.copy(sport = LoggedSport.RUN, water = null)
        val ran = (run.toInput() + mapOf(Field.DISTANCE to "10.25", Field.ELEVATION to "100", Field.FLUIDS to "500")).toLog(run)!!
        assertEquals(10250.0, ran.distanceM!!, 1e-9)
        assertEquals(100.0, ran.elevationM!!, 1e-9)
        assertEquals(500, ran.fluidsMl)
        assertEquals("10.25 km", distanceWithUnit(ran.distanceM, LoggedSport.RUN))
    }

    // LOG-3: the form shows rounded values
    @Test
    fun `a correction changes only what I typed`() {
        val run = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 1815, distanceM = 5000.0, fluidsMl = 500)
        assertEquals(run.copy(rpe = 4), run.toInput().withRpe(4).toLog(run))
    }

    // LOG-6
    @Test
    fun `only a workout cut short has a reason`() {
        val short = blank.toInput() + mapOf(Field.STATUS to "partial", Field.END_REASON to "time")
        assertEquals("time", short.toLog(blank)!!.endReason)
        assertNull((short + (Field.STATUS to "completed")).toLog(blank)!!.endReason)
    }

    // LOG-7
    @Test
    fun `a new rating drops the reason for the old one`() {
        val input = RideAnswers(rpe = 9, rpeReason = "weather", reason = EndReason.TOO_HARD).toInput()
        assertEquals(RideAnswers(rpe = 9, rpeReason = "weather", reason = EndReason.TOO_HARD), input.toAnswers(RideAnswers()))
        assertEquals(RideAnswers(rpe = 5, reason = EndReason.TOO_HARD), input.withRpe(5).toAnswers(RideAnswers()))
    }

    @Test
    fun `only numbers can be typed`() {
        assertEquals("123", numberTyped("1a2-34", 3))
        assertEquals("3.12", numberTyped("3,125", 5, decimals = true))
        assertEquals("3.1", numberTyped("3.1.", 5, decimals = true))
    }

    // CUST-7
    @Test
    fun `a custom workout needs a duration and an effort`() {
        val run = CustomInput(LoggedSport.RUN, minutes = "30", byTime = true)
        assertNull(run.toCustom(today))
        assertNull(run.copy(minutes = "0", effort = 4).toCustom(today))
        assertEquals(CustomWorkout(LoggedSport.RUN, "Run", "2027-01-05", 1800, 4.0), run.copy(effort = 4).toCustom(today))
    }

    // CUST-7
    @Test
    fun `a custom swim and run go by distance, and my pace gives the time`() {
        val swim = CustomInput(LoggedSport.SWIM, effort = 3)
        assertNull("no time without a distance", swim.copy(minutes = "30").toCustom(today, 1.0))
        val made = swim.copy(distance = "1500").toCustom(today, 120 / 91.44)!!
        assertEquals(1800, made.durationS)
        assertEquals(1371.6, made.distanceM!!, 1e-6)
        assertEquals("1500", CustomInput.of(made, 1.0).distance)

        val run = CustomInput(LoggedSport.RUN, distance = "5", effort = 4)
        assertNull("without a pace the time is needed", run.toCustom(today))
        assertEquals(2700, run.copy(minutes = "45").toCustom(today)!!.durationS)
        val byPace = run.copy(minutes = "45").toCustom(today, 600 / 1609.344)!!
        assertEquals(3000, byPace.durationS)
        assertEquals("5", CustomInput.of(byPace).distance)
        val byTime = run.copy(byTime = true, minutes = "45").toCustom(today, 600 / 1609.344)!!
        assertEquals(2700, byTime.durationS)
        assertNull(byTime.distanceM)
        assertTrue(CustomInput.of(byTime).byTime)
    }

    // CUST-1
    @Test
    fun `a planned swim is changed from about its distance`() {
        val planned = CustomWorkout(LoggedSport.SWIM, "Swim", "2027-01-05", 1790, 3.0)
        assertEquals("1500", CustomInput.of(planned, 120 / 91.44).distance)
    }

    @Test
    fun `a custom ride needs complete steps within the cap`() {
        assertNull(CustomInput().toCustom(today))
        assertNull(CustomInput(steps = listOf("10" to "50", "10" to "")).toCustom(today))
        assertNull(CustomInput(steps = listOf("10" to "151")).toCustom(today))
        val made = CustomInput(name = " Mine ", steps = listOf("10" to "50", "" to "", "20" to "95")).toCustom(today)!!
        assertEquals("Mine", made.name)
        assertEquals(1800, made.durationS)
        assertEquals(listOf(50.0, 95.0), made.rideOrNull()!!.expand().map { it.fromPct })
        assertEquals("what was typed comes back", listOf("10" to "50", "20" to "95"), CustomInput.of(made).steps)
    }

    // STR-17
    @Test
    fun `strength needs only exercises and sets`() {
        assertNull(CustomInput(LoggedSport.STRENGTH).toCustom(today))
        val made = CustomInput(LoggedSport.STRENGTH, exercises = listOf("a", "b", "c").map(TestRides.lift::toDo)).toCustom(today)!!
        assertEquals(listOf(2, 2, 2), made.strengthOrNull()!!.sets)
        assertEquals(7.0, made.targetRpe!!, 1e-9)
        assertEquals(listOf("a", "b", "c"), CustomInput.of(made).exercises.map { it.exerciseId })
    }

    // UI-7
    @Test
    fun `instructions give the watts for my FTP`() {
        val threshold = SampleWorkouts.load().single { it.id == "sample-threshold-3x10" }
        assertEquals("3 × 10 min at 133 W, with 5 min at 77 W after each.", threshold.instructions(140)[1])
        assertEquals("10 min warm-up, 70 to 105 W.", threshold.instructions(140)[0])
    }

    // STR-15, SYS-5
    @Test
    fun `sets are saved as entered, and untouched ones keep their exact values`() {
        val exact = TestRides.lift.copy(weight = 102.125).toDo("a")
        val shown = LoggedWorkout(LoggedSport.STRENGTH, "2027-01-05", 1800, setsJson = Json.encodeToString(listOf(exact)))
        val input = shown.toInput()
        assertEquals(shown, input.toLog(shown))
        val typed = input.exerciseInputs().map { it.with(0, it.sets[0].copy(count = "7", done = true)) }
        val sets = input.with(Field.SETS, typed.asText()).toLog(shown)!!.exercises().single().sets
        assertEquals(listOf(StrengthSet(7, weight = 102.125, done = true), StrengthSet(8, weight = 102.125)), sets)
        val hold = ExerciseInput.of(TestRides.hold.toDo("b")).allDone()
        assertEquals(listOf(StrengthSet(holdS = 30, done = true)), hold.toExercise().sets)
        assertEquals("a blank field is null, never 0", null, hold.with(0, SetInput(done = true)).toExercise().sets.single().holdS)
        assertEquals(emptyList<StrengthSet>(), hold.skipped().toExercise().sets)
        assertEquals("30 s", hold.toExercise().doneText())
        assertEquals("1 × 30 s per side", hold.exercise.targetText())
        assertEquals("2 × 8 at 100 lb", TestRides.lift.toDo("a").targetText())
    }

    // STR-1
    @Test
    fun `an exercise needs a name, sets, and reps, time or weight`() {
        val lift = ExerciseDraft("Invented", sets = "2", count = "8", weight = "100")
        assertEquals(Exercise("Invented", ExerciseKind.WEIGHT, sets = 2, reps = 8, weight = 100.0, weightUnit = WeightUnit.LB, step = 5.0), lift.toExercise())
        listOf(lift.copy(name = " "), lift.copy(sets = "0"), lift.copy(count = ""), lift.copy(weight = "")).forEach { assertNull(it.toExercise()) }
        val hold = lift.copy(kind = ExerciseKind.TIMED, weight = "")
        assertEquals(Exercise("Invented", ExerciseKind.TIMED, sets = 2, holdS = 8, step = 5.0), hold.toExercise())
        val placed = TestRides.lift.copy(lower = 3, step = 5.0)
        assertEquals("its places stay", placed, ExerciseDraft.of(placed).toExercise(placed))
    }

    // STR-10
    @Test
    fun `an exercise has its own step, and 0 never changes it`() {
        val draft = ExerciseDraft.of(TestRides.lift)
        assertEquals("the usual step is filled in", "5", draft.step)
        assertEquals("+5 lb after a successful week", TestRides.lift.stepText())
        val heavy = draft.copy(step = "10").toExercise(TestRides.lift)!!
        assertEquals(10.0, heavy.step)
        assertEquals("+10 lb after a successful week", heavy.stepText())
        assertEquals("10", ExerciseDraft.of(heavy).step)
        assertEquals("never changes", draft.copy(step = "0").toExercise(TestRides.lift)!!.stepText())
        val pullUp = Exercise("Invented pull", ExerciseKind.BODYWEIGHT, sets = 2, reps = 8)
        assertEquals("", ExerciseDraft.of(pullUp).step)
        assertEquals(null, ExerciseDraft.of(pullUp).toExercise(pullUp)!!.step)
        assertEquals("+5% reps after a successful week", pullUp.stepText())
        assertEquals("+5 s after a successful week", TestRides.hold.stepText())
    }

    @Test
    fun `a new exercise is in kilograms, and its step goes by the weight (STR-3, UI-15)`() {
        Shown.units = UnitChoice(metric = true)
        val lift = ExerciseDraft("Invented", sets = "2", count = "8", weight = "60").toExercise()!!
        assertEquals(WeightUnit.KG, lift.weightUnit)
        assertNull("the rules decide", lift.step)
        assertEquals("+2.5 kg after a successful week", lift.stepText())
        assertEquals("+1 kg after a successful week", lift.copy(weight = 24.0).stepText())
        assertEquals("an old one stays in pounds", WeightUnit.LB, ExerciseDraft.of(TestRides.lift).toExercise(TestRides.lift)!!.weightUnit)
        assertEquals("5", ExerciseDraft.of(TestRides.lift).step)
    }
}
