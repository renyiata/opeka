package app.opeka.mobile.data

import app.opeka.core.strength.ExerciseKind
import app.opeka.mobile.ui.customOf
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Weekly workouts and moved workouts (CAL-31, CAL-4). */
class WeeklySeriesTest {
    private val today = LocalDate.parse("2027-01-05")
    private val run = CustomWorkout(LoggedSport.RUN, "Hills", "2027-01-06", 3600, targetRpe = 4.0)
    private val stored = linkedMapOf<String, LogRecord>()
    private var plan: SeasonPlan? = null

    private fun entries() = stored.filterValues { !it.deleted }.map { LogEntry(it.key, it.value) }

    private fun workouts() = dayWorkouts(entries(), emptyList(), emptyMap(), today, ZoneId.of("UTC"), plan)

    private fun planner() = SeriesPlanner(entries(), workouts(), plan, today)

    private fun save(work: List<RecordWork>) = work.forEach { (id, record) -> if (id in stored || !record.deleted) stored[id] = record }

    /** Until nothing is left to do, which must be after one turn. */
    private fun fill() {
        fun due() = planner().due(stored.filterValues { it.deleted }.keys)
        save(due())
        assertEquals("a second turn changes nothing", emptyList<RecordWork>(), due())
    }

    private fun weeks(vararg shares: Pair<String, Double?>) = shares.map { (monday, share) -> WeekLimits(monday, share = share) }

    private val fourWeeks = weeks("2027-01-04" to null, "2027-01-11" to 60.0, "2027-01-18" to null, "2027-01-25" to 0.0)

    private fun season(vararg workouts: String) = TestPlans.of(*workouts).copy(weeks = fourWeeks)

    private fun on(sport: LoggedSport) = workouts().filter { it.sport == sport }.map { "${it.day} ${it.name} ${it.seconds / 60}" }

    private fun add(custom: CustomWorkout, conflicts: WeeklySeries.Conflicts? = null) {
        stored["series"] = WeeklySeries(WeeklySeries.Kind.ADD, custom.sport.plain(), custom.day, SeriesPlanner.write(custom), conflicts)
    }

    @Test
    fun `a workout of every week is shorter in easier weeks, and never in the week of a race`() {
        plan = season()
        add(run)
        fill()
        assertEquals(listOf("2027-01-06 CUSTOM - Hills 60", "2027-01-13 CUSTOM - Hills 35", "2027-01-20 CUSTOM - Hills 60"), on(LoggedSport.RUN))
    }

    @Test
    fun `it goes on once the plan has a week more, but not on days I deleted it`() {
        plan = season()
        add(run)
        fill()
        val second = workouts().single { it.day == LocalDate.parse("2027-01-13") }
        stored[second.id] = run.copy(day = "2027-01-13", deleted = true)
        plan = season().copy(weeks = fourWeeks + weeks("2027-02-01" to null))
        fill()
        assertEquals(listOf("2027-01-06", "2027-01-20", "2027-02-03"), workouts().map { it.day.toString() })
    }

    @Test
    fun `a new race makes the same workouts fit its weeks, except one I changed`() {
        plan = season()
        add(run)
        fill()
        val third = workouts().single { it.day == LocalDate.parse("2027-01-20") }
        stored[third.id] = checkNotNull(third.custom).copy(durationS = 1500)
        plan = season().copy(weeks = weeks("2027-01-04" to 60.0, "2027-01-11" to 0.0, "2027-01-18" to 60.0, "2027-01-25" to 0.0))
        fill()
        assertEquals(listOf("2027-01-06 CUSTOM - Hills 35", "2027-01-20 CUSTOM - Hills 25"), on(LoggedSport.RUN))
    }

    private val mixed = season(TestPlans.swim("s1", "2027-01-06"), TestPlans.run("r1", "2027-01-06"), TestPlans.swim("s2", "2027-01-13"))

    @Test
    fun `a day that has a workout is added to, replaced or left out`() {
        plan = mixed
        assertEquals(listOf("s1", "r1", "s2"), planner().conflictsOf(run).map { it.id })
        for ((choice, expected) in mapOf(
            WeeklySeries.Conflicts.ADD to listOf("s1", "r1", "CUSTOM - Hills", "s2", "CUSTOM - Hills", "CUSTOM - Hills"),
            // The same sport first, and otherwise the first of the day.
            WeeklySeries.Conflicts.REPLACE to listOf("s1", "CUSTOM - Hills", "CUSTOM - Hills", "CUSTOM - Hills"),
            WeeklySeries.Conflicts.SKIP to listOf("s1", "r1", "s2", "CUSTOM - Hills"),
        )) {
            stored.clear()
            add(run, choice)
            fill()
            assertEquals(choice.name, expected, workouts().map { if (it.custom != null) it.name else it.id })
        }
    }

    // Races always stay
    @Test
    fun `a race day gets nothing`() {
        plan = season()
        stored["race"] = Race("Test race", "2027-01-20", Race.B)
        add(run, WeeklySeries.Conflicts.REPLACE)
        fill()
        assertEquals(listOf("2027-01-06", "2027-01-13"), workouts().map { it.day.toString() })
    }

    private val bikes = season(
        TestPlans.ride("b1", "2027-01-06"), TestPlans.ride("b2", "2027-01-13"), TestPlans.ride("b3", "2027-01-20"), TestPlans.ride("b4", "2027-01-27"),
        TestPlans.ride("other", "2027-01-08"),
    )

    @Test
    fun `changing all of a kind moves and changes them, but not the week of a race`() {
        plan = bikes
        val one = workouts().first()
        val made = CustomWorkout(LoggedSport.OUTDOOR_BIKE, "Hills", "2027-01-07", 6000, targetRpe = 5.0)
        assertEquals(listOf("b1", "b2", "b3", "b4"), planner().sameKind(one).map { it.id })
        save(planner().changeAll(one, made, "series"))
        fill()
        assertEquals(listOf("2027-01-07 CUSTOM - Hills 100", "2027-01-14 CUSTOM - Hills 60", "2027-01-21 CUSTOM - Hills 100"), on(LoggedSport.OUTDOOR_BIKE))
        assertEquals(listOf("other", "b4"), workouts().filter { it.sport == LoggedSport.INDOOR_BIKE }.map { it.id })
        // Weeks that come later get it too.
        plan = checkNotNull(plan).let { it.copy(workouts = it.workouts + TestPlans.of(TestPlans.ride("b5", "2027-02-03")).workouts, weeks = it.weeks + weeks("2027-02-01" to null)) }
        fill()
        assertEquals("2027-02-04 CUSTOM - Hills 100", on(LoggedSport.OUTDOOR_BIKE).last())
        // And changing them again changes the same ones.
        save(planner().changeAll(workouts().first(), made.copy(durationS = 3000), "second"))
        fill()
        assertEquals(listOf(50L, 30L, 50L, 50L), workouts().filter { it.sport == LoggedSport.OUTDOOR_BIKE }.map { it.seconds / 60 })
    }

    @Test
    fun `removing all of a kind also removes those of later weeks`() {
        plan = bikes
        save(planner().changeAll(workouts().first(), null, "series"))
        fill()
        assertEquals(listOf("other"), workouts().map { it.id })
        plan = checkNotNull(plan).let { it.copy(workouts = it.workouts + TestPlans.of(TestPlans.ride("b5", "2027-02-03"), TestPlans.run("r5", "2027-02-03")).workouts) }
        fill()
        assertEquals(listOf("other", "r5"), workouts().map { it.id })
        // Put back, it stays.
        stored["b2"] = (stored.getValue("b2") as PlanChange).copy(removed = false)
        fill()
        assertEquals(listOf("other", "b2", "r5"), workouts().map { it.id })
    }

    @Test
    fun `removing all of a kind ends what I added every week`() {
        plan = season(TestPlans.run("r2", "2027-01-20"))
        add(run, WeeklySeries.Conflicts.REPLACE)
        fill()
        save(planner().changeAll(workouts().first(), null, "second"))
        fill()
        assertEquals(emptyList<DayWorkout>(), workouts())
    }

    private fun oneMoreWeek(vararg more: String) {
        plan = checkNotNull(plan).let { it.copy(workouts = it.workouts + TestPlans.of(*more).workouts, weeks = it.weeks + weeks("2027-02-01" to null)) }
    }

    @Test
    fun `moving all of a kind keeps what they are, also in later weeks`() {
        plan = bikes
        val names = workouts().associate { it.id to it.name }
        save(planner().moveAll(workouts().first(), LocalDate.parse("2027-01-07"), "evening", "series"))
        fill()
        // The week of the race stays.
        assertEquals(listOf("b1 01-07", "other 01-08", "b2 01-14", "b3 01-21", "b4 01-27"), workouts().map { "${it.id} ${it.day.toString().drop(5)}" })
        assertEquals(names, workouts().associate { it.id to it.name })
        assertEquals("evening", workouts().first().planned?.part)
        oneMoreWeek(TestPlans.ride("b5", "2027-02-03"))
        fill()
        assertEquals("2027-02-04", workouts().last().day.toString())
        // Moved again, they are still the same ones, and one that the user moved elsewhere stays there.
        save(planner().moveAll(workouts().first(), LocalDate.parse("2027-01-05"), "morning", "second"))
        stored["b3"] = PlanChange("Test workout", newDay = "2027-01-23")
        plan = checkNotNull(plan).let { it.copy(workouts = it.workouts + TestPlans.of(TestPlans.ride("b6", "2027-02-10")).workouts) }
        fill()
        assertEquals(listOf("b1 01-05", "other 01-08", "b2 01-12", "b3 01-23", "b4 01-27", "b5 02-02", "b6 02-09"), workouts().map { "${it.id} ${it.day.toString().drop(5)}" })
        // And they can be deleted from their new day.
        save(planner().changeAll(workouts().first(), null, "third"))
        fill()
        // The one of the race week, too: the plan has it on the weekday that is now empty.
        assertEquals(listOf("other", "b3"), workouts().map { it.id })
    }

    @Test
    fun `what I added every week moves too, and later weeks follow`() {
        plan = season()
        add(run)
        fill()
        save(planner().moveAll(workouts().first(), LocalDate.parse("2027-01-08"), null, "second"))
        fill()
        oneMoreWeek()
        fill()
        assertEquals(listOf("2027-01-08", "2027-01-15", "2027-01-22", "2027-02-05"), workouts().map { it.day.toString() })
        assertEquals(listOf(60L, 35L, 60L, 60L), workouts().map { it.seconds / 60 })
    }

    @Test
    fun `editing all of them to another weekday holds for later weeks`() {
        plan = season()
        add(run)
        fill()
        save(planner().changeAll(workouts().first(), run.copy(day = "2027-01-08", durationS = 3000), "second"))
        fill()
        oneMoreWeek()
        fill()
        assertEquals(listOf("2027-01-08", "2027-01-15", "2027-01-22", "2027-02-05"), workouts().map { it.day.toString() })
    }

    @Test
    fun `one workout becomes one of every week`() {
        plan = season(TestPlans.run("r1", "2027-01-06"), TestPlans.swim("s3", "2027-01-20"))
        val made = run.copy(durationS = 2400)
        assertEquals(listOf("s3"), planner().conflictsOf(made, workouts().first()).map { it.id })
        save(planner().repeat(workouts().first(), made, WeeklySeries.Conflicts.SKIP, "series"))
        fill()
        assertEquals(listOf("2027-01-06 CUSTOM - Hills 40", "2027-01-13 CUSTOM - Hills 25"), on(LoggedSport.RUN))
        // Also one that the user added.
        stored.clear()
        plan = season()
        stored["mine"] = run
        save(planner().repeat(workouts().first(), made, null, "series"))
        fill()
        assertEquals(listOf("2027-01-06", "2027-01-13", "2027-01-20"), workouts().map { it.day.toString() })
        assertTrue(stored.getValue("mine").deleted)
    }

    // A brick is no workout of one sport, and a test never changes without a word
    @Test
    fun `bricks stay, and later tests too`() {
        plan = season(*TestPlans.brick("2027-01-06", "outdoor_bike").toTypedArray(), TestPlans.ride("b2", "2027-01-13"))
        val one = workouts().single { it.id == "b2" }
        save(planner().changeAll(one, null, "series"))
        val test = TestPlans.workout("t", "2027-01-20", "indoor_bike", """"name":"Ramp test","minutes":35,"test":true,"ride":${TestPlans.RIDE}""")
        plan = checkNotNull(plan).let { it.copy(workouts = it.workouts + TestPlans.of(test).workouts) }
        fill()
        assertEquals(listOf("bike", "run", "t"), workouts().map { it.id })
    }

    // The efforts of a ride stay, and strength has half the sets (STR-8)
    @Test
    fun `an easier week shortens a ride, a distance and sets`() {
        val ride = checkNotNull(TestPlans.of(TestPlans.ride("r", "")).workouts.single().rideOrNull())
        val short = customOf(ride, today).shortened(50.0) { meters, _ -> meters }
        assertEquals(listOf(300, 600, 300), checkNotNull(short.rideOrNull()).expand().map { it.seconds })
        assertEquals(1200L, short.durationS)
        val swim = CustomWorkout(LoggedSport.SWIM, "Swim", today.toString(), 2000, targetRpe = 3.0, distanceM = 1000.0).shortened(60.0) { _, _ -> 500.0 }
        assertEquals(500.0 to 1000L, swim.distanceM to swim.durationS)
        val lift = Exercise("Pull-up", ExerciseKind.BODYWEIGHT, sets = 3, reps = 8).toDo("e")
        val sets = checkNotNull(customOf("Strength", listOf(lift), today)).shortened(60.0) { meters, _ -> meters }.strengthOrNull()
        assertEquals(listOf(2) to 2, checkNotNull(sets).sets to checkNotNull(sets.exercises).single().sets.size)
        assertNull(customOf(ride, today).shortened(50.0) { meters, _ -> meters }.templateJson)
    }

    // CAL-4: the user's own order of a day comes before that of the plan
    @Test
    fun `workouts of a day stand in my order`() {
        plan = mixed
        stored["added"] = run.copy(name = "Extra")
        assertEquals(listOf("s1", "r1", "added"), workouts().take(3).map { it.id })
        listOf(customChangeId("added"), "r1", "s1").forEachIndexed { place, id -> stored[id] = PlanChange("Test workout", place = place) }
        assertEquals(listOf("added", "r1", "s1"), workouts().take(3).map { it.id })
        // The changed one takes the place, also once it is done.
        stored["mine"] = run.copy(day = today.plusDays(1).toString(), replacesId = "r1")
        assertEquals(listOf("added", "mine", "s1"), workouts().take(3).map { it.id })
        assertTrue(workouts().first().day.dayOfWeek == DayOfWeek.WEDNESDAY)
    }
}
