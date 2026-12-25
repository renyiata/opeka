package app.opeka.mobile.data

import app.opeka.core.load.Difficulty
import app.opeka.core.load.RpeCheck
import app.opeka.core.load.StrengthSets
import app.opeka.core.strength.ExerciseKind
import app.opeka.core.strength.StrengthSet
import app.opeka.core.strength.WeightUnit
import app.opeka.core.strength.WorkoutExercise
import app.opeka.core.workout.SampleWorkouts
import app.opeka.core.workout.WorkoutJson
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import app.opeka.mobile.ui.TestRides
import app.opeka.mobile.ui.customOf
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Every value is invented. */
class DayWorkoutsTest {
    private val today = LocalDate.parse("2027-01-05")
    private val zone = ZoneId.of("America/Chicago")
    private val run = CustomWorkout(LoggedSport.RUN, "Easy", "2027-01-05", 3600, targetRpe = 4.0)
    private val threshold = SampleWorkouts.load().single { it.id == "sample-threshold-3x10" }

    private fun plan(custom: CustomWorkout) = RecordType.write(custom).toString()

    private fun days(vararg records: LogRecord, rides: List<RideSummary> = emptyList(), stress: Map<String, Double> = emptyMap()) =
        dayWorkouts(records.mapIndexed { index, record -> LogEntry("log-$index", record) }, rides, stress, today, zone)

    private fun ride(rpe: Int? = null, completed: Boolean = true, ms: Long = 3_900_000) =
        RideSummary("ride", threshold.name, Instant.parse("2027-01-05T03:00:00Z"), completed, ms, 140, rpe = rpe, workout = threshold)

    // CUST-4, CUST-6
    @Test
    fun `a custom workout exists only today unless something was logged for it`() {
        val yesterday = run.copy(day = "2027-01-04")
        assertEquals(emptyList<DayWorkout>(), days(yesterday))
        assertEquals(listOf("CUSTOM - Easy"), days(run).map { it.name })
        val log = LoggedWorkout(LoggedSport.RUN, "2027-01-04", 3000, planId = "log-0", planJson = plan(yesterday))
        val done = days(yesterday, log).single()
        assertEquals("CUSTOM - Easy", done.name)
        assertEquals(3000, done.seconds)
        assertEquals(true, done.isDone)
    }

    // CUST-2, TEST-1: a ramp test I added is a test like a planned one
    @Test
    fun `a template keeps its details in the workout and its log`() {
        val json = TestPlans.workout("bike-test-ramp", "", "indoor_bike", """"name":"Ramp test","minutes":35,"test":true,"test_values":{"ftp_percent":75.0},"ride":${TestPlans.RIDE}""")
        val custom = customOf(TestPlans.of(json).workouts.single(), today)!!
        val open = days(custom).single()
        assertEquals(listOf(Difficulty.HARD, null, null), listOf(open.difficulty, open.expectedRpe, open.stress))
        assertEquals(75.0, contentOf(open.planJson!!)!!.testValues["ftp_percent"]!!, 0.0)
        val ridden = days(custom, rides = listOf(ride().copy(planId = "log-0", planJson = open.planJson))).single()
        assertEquals("Ramp test", ridden.content!!.name)

        val swim = customOf(TestPlans.of(TestPlans.swim("swim-open-water", "")).workouts.single(), today)!!
        val log = LoggedWorkout(LoggedSport.SWIM, "2027-01-05", 2400, planId = "log-0", planJson = plan(swim))
        assertEquals(listOf(true, 2400), days(swim, log).single().let { listOf(it.isOpenWater, it.blocks.single().seconds) })
    }

    // LOG-9: without the log, the workout can be done again
    @Test
    fun `a workout is open again once its log is gone`() {
        val log = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 3000, planId = "log-0", planJson = plan(run))
        assertEquals(listOf(true), days(run, log).map { it.isDone })
        assertEquals(listOf(false), days(run).map { it.isDone })
    }

    // Requirements section 8: the actual minutes, and the designed RPE if I skipped mine
    @Test
    fun `stress comes from what I did`() {
        assertEquals(50.0, days(run).single().stress!!, 1e-9)
        val log = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 1800, planId = "log-0", planJson = plan(run))
        assertEquals(25.0, days(run, log).single().stress!!, 1e-9)
        assertEquals(35.0, days(run, log.copy(rpe = 6)).single().stress!!, 1e-9)
        assertNull("nothing to go by", days(log.copy(planId = null, planJson = null)).single().stress)
    }

    @Test
    fun `a ride uses its power, or its RPE if there is none`() {
        assertEquals(61.0, days(rides = listOf(ride()), stress = mapOf("ride" to 61.0)).single().stress!!, 1e-9)
        assertEquals(65 / 60.0 * 90, days(rides = listOf(ride())).single().stress!!, 1e-9)
        assertEquals(65 / 60.0 * 60, days(rides = listOf(ride(rpe = 5))).single().stress!!, 1e-9)
    }

    // LOG-3: 21:00 in Chicago is already the next day in UTC
    @Test
    fun `an older ride belongs to the day it was here`() {
        assertEquals("2027-01-04", days(rides = listOf(ride())).single().day.toString())
    }

    // STR-17
    @Test
    fun `strength is drawn from its sets`() {
        val sets = StrengthSets(listOf(2, 1))
        val lift = CustomWorkout(LoggedSport.STRENGTH, "Lift", "2027-01-05", sets.seconds, 7.5, Json.encodeToString(sets))
        val day = days(lift).single()
        assertEquals(sets.blocks(), day.blocks)
        assertEquals(Difficulty.MEDIUM, day.difficulty)
        assertEquals("only the three sets of 30 seconds", 80 * 90 / 3600.0, day.stress!!, 1e-9)
    }

    // CUST-7
    @Test
    fun `an indoor ride is estimated from its steps`() {
        val custom = CustomWorkout(LoggedSport.INDOOR_BIKE, "Ride", "2027-01-05", 3900, workoutJson = WorkoutJson.write(threshold))
        val day = days(custom).single()
        assertEquals(7.5, day.expectedRpe!!, 1e-9)
        assertEquals(threshold, day.workout)
    }

    // LOG-7, LOG-8
    @Test
    fun `an unusual RPE is noticed in every sport`() {
        val easy = days(run).single()
        assertEquals(RpeCheck.FAR_HARDER, easy.checkRpe(8))
        assertEquals(RpeCheck.USUAL, easy.checkRpe(7))
        assertEquals(RpeCheck.FAR_EASIER, days(rides = listOf(ride())).single().checkRpe(2))
        assertNull(days(LoggedWorkout(LoggedSport.RUN, "2027-01-05", 60)).single().checkRpe(10))
    }

    // Section 8: stopped before the main set
    @Test
    fun `a ride cut short is judged by the part I rode`() {
        assertEquals(7.5, ride(completed = false, ms = 300_000).expected!!.rpe, 1e-9)
    }

    // FUEL-1
    @Test
    fun `fuel is only for long bikes and runs`() {
        assertEquals(false, needsFuel(LoggedSport.RUN, 5400))
        assertEquals(true, needsFuel(LoggedSport.RUN, 5401))
        assertEquals(false, needsFuel(LoggedSport.SWIM, 9000))
    }

    private fun planned(plan: SeasonPlan, vararg records: LogRecord, rides: List<RideSummary> = emptyList()) =
        dayWorkouts(records.mapIndexed { index, record -> LogEntry("log-$index", record) }, rides, emptyMap(), today, zone, plan)

    private fun logFor(day: DayWorkout, rpe: Int? = null) =
        LoggedWorkout(day.sport, day.day.toString(), 1500, rpe = rpe, planId = day.planId, planJson = day.planJson)

    // LOG-3, UI-5
    @Test
    fun `planned workouts stay until they are done, also when their day is over`() {
        val plan = TestPlans.of(TestPlans.run("a", "2027-01-04"), TestPlans.run("b", "2027-01-05"), TestPlans.run("c", "2027-01-06"))
        val open = planned(plan)
        assertEquals(listOf("a", "b", "c"), open.map { it.id })
        assertEquals(27 * 60L, open[0].seconds)
        val after = planned(plan, logFor(open[0]))
        assertEquals(listOf("log-0" to true, "b" to false, "c" to false), after.map { it.id to it.isDone })
    }

    // SYS-5: a new plan for a day whose workout is done changes neither the log nor brings the workout back
    @Test
    fun `a new plan never brings back a workout that is done`() {
        val log = logFor(planned(TestPlans.of(TestPlans.run("a", "2027-01-05"))).single())
        val changed = TestPlans.run("a", "2027-01-05").replace("Easy run with drills", "Other")
        val day = planned(TestPlans.of(changed), log).single()
        assertEquals("Easy run with drills", day.name)
        assertEquals(2.5, day.expectedRpe!!, 1e-9)
        assertEquals("the same without any plan", day, planned(SeasonPlan(), log).single())
    }

    // CUST-1, CUST-6
    @Test
    fun `my version replaces a planned workout for that day only`() {
        val plan = TestPlans.of(TestPlans.run("a", "2027-01-05"))
        val mine = run.copy(replacesId = "a")
        assertEquals(listOf("CUSTOM - Easy"), planned(plan, mine).map { it.name })
        val log = LoggedWorkout(LoggedSport.RUN, "2027-01-05", 3000, planId = "log-0", planJson = plan(mine))
        assertEquals(listOf(true), planned(plan, mine, log).map { it.isDone })
        assertEquals("deleted again", listOf("a"), planned(plan).map { it.id })
        val yesterday = TestPlans.of(TestPlans.run("a", "2027-01-04"))
        assertEquals("not done by midnight", listOf("a"), planned(yesterday, mine.copy(day = "2027-01-04")).map { it.id })
    }

    // STR-8, STR-17
    @Test
    fun `planned strength has my exercises, with half the sets rounded up in an easy week`() {
        val lift = Exercise("Squat", ExerciseKind.WEIGHT, sets = 3, reps = 8, weight = 100.0, weightUnit = WeightUnit.LB, lower = 1)
        val other = lift.copy(name = "Press", lower = null, upperA = 0)
        val first = lift.copy(name = "Hinge", lower = 0)
        val day = planned(TestPlans.of(TestPlans.lift("a", "2027-01-05")), lift, other, first).single()
        assertEquals(listOf("Hinge" to 2, "Squat" to 2), day.exercises.map { it.name to it.targetSets })
        assertEquals(StrengthSets(listOf(2, 2)).seconds, day.seconds)
        assertEquals(7.0, day.expectedRpe!!, 1e-9)
    }

    // CAL-9, FUEL-1
    @Test
    fun `the parts of a brick stay together while one is done`() {
        val plan = TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray(), TestPlans.lift("c", "2027-01-05"))
        val (ride, run) = planned(plan)
        assertEquals(listOf(true, true), listOf(ride.needsFuel, run.needsFuel))
        val after = planned(plan, logFor(ride)).sessions()
        assertEquals(listOf(listOf(true, false), listOf(false)), after.map { session -> session.map { it.isDone } })
    }

    // Requirements section 8
    @Test
    fun `a planned indoor ride is stressed by its watts and an outdoor one by its RPE`() {
        val inside = planned(TestPlans.of(TestPlans.ride("a", "2027-01-05"))).single()
        assertEquals(checkNotNull(app.opeka.core.load.Stress.planned(inside.workout!!.expand())), inside.stress!!, 1e-9)
        val outside = planned(TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray())).first()
        assertEquals(80 / 60.0 * 45, outside.stress!!, 1e-9)
    }

    // STR-20
    @Test
    fun `lower body counts double, planned and logged, and upper body never does`() {
        val squat = TestRides.lift.copy(upperA = null, lower = 0)
        val press = TestRides.lift
        fun planned(vararg strength: String) = TestPlans.of(
            TestPlans.workout("p", "2027-01-05", "strength", """"name":"Lift","minutes":30,"strength":[${strength.joinToString { "\"$it\"" }}]"""),
        )
        fun day(plan: SeasonPlan, vararg more: LogRecord) = dayWorkouts(
            (listOf(squat, press) + more).mapIndexed { index, record -> LogEntry("log-$index", record) }, emptyList(), emptyMap(), today, zone, plan,
        ).single()
        val twoSets = 80 * 60 / 3600.0
        assertEquals(2 * twoSets, day(planned("lower")).stress!!, 1e-9)
        assertEquals(twoSets, day(planned("upper_a")).stress!!, 1e-9)
        assertEquals("only the lower half", 3 * twoSets, day(planned("lower", "upper_a")).stress!!, 1e-9)
        assertEquals("the time stays", day(planned("upper_a")).seconds, day(planned("lower")).seconds)

        val open = day(planned("lower"))
        val done = open.exercises.map { one -> one.copy(sets = one.sets.map { it.copy(done = true) }) }
        fun log(exercises: List<WorkoutExercise>?) = LoggedWorkout(
            LoggedSport.STRENGTH, "2027-01-05", 3000, rpe = 7, setsJson = exercises?.let { Json.encodeToString(it) }, planId = "p", planJson = open.planJson,
        )
        assertEquals(2 * twoSets, day(planned("lower"), log(done)).stress!!, 1e-9)
        assertEquals("logged before the app noted it", 2 * twoSets, day(planned("lower"), log(done.map { it.copy(lower = false) })).stress!!, 1e-9)
        assertEquals("without sets", 2 * 80 * 600 / 3600.0, day(planned("lower"), log(null)).stress!!, 1e-9)
    }

    // LOAD-1, STR-17: only the sets I did, with my own RPE
    @Test
    fun `logged strength counts its working time`() {
        val exercise = TestRides.lift.toDo("a").let { it.copy(sets = List(4) { index -> StrengthSet(8, weight = 100.0, done = index < 3) }) }
        val log = LoggedWorkout(LoggedSport.STRENGTH, "2027-01-05", 3000, rpe = 5, setsJson = Json.encodeToString(listOf(exercise)))
        assertEquals(60 * 90 / 3600.0, days(log).single().stress!!, 1e-9)
        assertEquals("without its sets, a fifth of the time", 60 * 600 / 3600.0, days(log.copy(setsJson = null)).single().stress!!, 1e-9)
    }

    // UI-13
    @Test
    fun `a test is hard, and a brick has one difficulty`() {
        val test = TestPlans.of(TestPlans.workout("t", "2027-01-05", "swim", """"name":"Test","minutes":30,"test":true"""))
        assertEquals(Difficulty.HARD, planned(test).single().difficulty)
        val (ride, run) = planned(TestPlans.of(*TestPlans.brick("2027-01-05", "outdoor_bike").toTypedArray()))
        val parts = listOf(ride.copy(seconds = 3000, expectedRpe = 4.0), run.copy(seconds = 1000, expectedRpe = 9.0))
        assertEquals(Difficulty.MEDIUM, parts.difficulty)
        assertEquals(Difficulty.EASY, parts.map { it.copy(expectedRpe = 3.0) }.difficulty)
    }

    private fun changed(vararg changes: Pair<String, PlanChange>): List<LogEntry> = changes.map { (id, it) -> LogEntry(id, it) }

    // CAL-4
    @Test
    fun `a moved workout is on its new day, also after a new plan`() {
        val plan = TestPlans.of(TestPlans.run("a", "2027-01-05"), TestPlans.swim("b", "2027-01-07"))
        val moves = changed("a" to PlanChange("Run", newDay = "2027-01-07", part = EVENING))
        val days = dayWorkouts(moves, emptyList(), emptyMap(), today, zone, plan)
        assertEquals("the evening comes last", listOf("b" to "2027-01-07", "a" to "2027-01-07"), days.map { it.id to "${it.day}" })
        assertEquals(EVENING, days.last().planned!!.part)
        val log = logFor(days.last())
        val after = dayWorkouts(moves + LogEntry("log", log), emptyList(), emptyMap(), today, zone, plan)
        assertEquals(listOf("b", "log"), after.map { it.id })
    }

    // CAL-4, CAL-9: both parts of a brick go together
    @Test
    fun `a removed workout is gone until I put it back`() {
        val plan = TestPlans.of(*TestPlans.brick("2027-01-06", "outdoor_bike").toTypedArray(), TestPlans.run("a", "2027-01-04"))
        val gone = PlanChange("Brick", removed = true)
        val entries = changed("brick" to gone, "a" to gone)
        assertEquals(emptyList<DayWorkout>(), dayWorkouts(entries, emptyList(), emptyMap(), today, zone, plan))
        assertEquals("a past day stays as it was", listOf("bike", "run"), removedWorkouts(entries, today, plan).map { it.id })
        val back = changed("brick" to gone.copy(removed = false))
        assertEquals(3, dayWorkouts(back, emptyList(), emptyMap(), today, zone, plan).size)
    }

    // CUST-5, CUST-6
    @Test
    fun `a custom workout can be for a later day and is gone once that is over`() {
        val later = run.copy(day = "2027-01-08")
        assertEquals(listOf("CUSTOM - Easy"), planned(SeasonPlan(), later).map { it.name })
        assertEquals(emptyList<String>(), planned(SeasonPlan(), later.copy(day = "2027-01-04")).map { it.name })
    }

    // BIKE-2
    @Test
    fun `the bike is cleaned only before it goes back on the trainer`() {
        val outside = TestPlans.workout("out", "2027-01-05", "outdoor_bike", """"name":"Outside","minutes":60""")
        val again = TestPlans.workout("again", "2027-01-06", "outdoor_bike", """"name":"Outside","minutes":60""")
        val days = planned(TestPlans.of(outside, TestPlans.run("run", "2027-01-05"), again, TestPlans.ride("in", "2027-01-08")))
        assertEquals(listOf("again"), days.filter { days.needsCleanBike(it) }.map { it.id })
        assertEquals("nothing comes after it", emptyList<DayWorkout>(), planned(TestPlans.of(outside)).let { all -> all.filter { all.needsCleanBike(it) } })
    }
}
