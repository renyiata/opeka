package app.opeka.mobile.data

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

// CAL-4: the app's warnings before the user breaks a rule. January 5, 2027 is a Tuesday.
class PlanWarningsTest {
    private val today = LocalDate.parse("2027-01-04")
    private val limits = listOf(Stat.WEEKDAY_MORNING to 3600.0, Stat.WEEKDAY_EVENING to 0.0, Stat.WEEKEND_MORNING to 7200.0, Stat.WEEKEND_EVENING to 0.0)
        .map { (stat, value) -> UserStat(stat.wire, "2027-01-01", value) }

    private fun days(vararg workouts: String) =
        dayWorkouts(emptyList(), emptyList(), emptyMap(), today, ZoneId.of("UTC"), TestPlans.of(*workouts))

    private fun warnings(before: List<DayWorkout>, after: List<DayWorkout>, races: List<Race> = emptyList(), stats: List<UserStat> = emptyList(), limits: List<WeekLimits> = emptyList()) =
        newWarnings(before, after, races, TimeToTrain(stats), limits)

    private fun hard(id: String, day: String) = TestPlans.ride(id, day).replace(""""minutes":40""", """"minutes":40,"hard":true""")
    private fun long(id: String, day: String) = TestPlans.run(id, day).replace(""""minutes":27""", """"minutes":27,"long_run":true""")

    // CAL-7
    @Test
    fun `a hard ride, a run or leg strength before a long run`() {
        val before = days(long("long", "2027-01-09"))
        val expected = listOf("Friday is the day before a hard or long run. It should have no run, hard ride or leg strength.")
        for (added in listOf(hard("x", "2027-01-08"), TestPlans.run("x", "2027-01-08"), TestPlans.lift("x", "2027-01-08"))) {
            assertEquals(expected, warnings(before, days(added, long("long", "2027-01-09"))))
        }
        assertEquals("an easy ride is fine", emptyList<String>(), warnings(before, days(TestPlans.ride("x", "2027-01-08"), long("long", "2027-01-09"))))
        assertEquals("moving the long run counts too", expected, warnings(days(TestPlans.run("x", "2027-01-08")), days(TestPlans.run("x", "2027-01-08"), long("long", "2027-01-09"))))
    }

    // CAL-7
    @Test
    fun `a hard ride the day after leg strength`() {
        val legs = TestPlans.lift("legs", "2027-01-06")
        assertEquals(listOf("Wednesday has leg strength, and the next day has a hard ride."), warnings(days(legs), days(legs, hard("x", "2027-01-07"))))
    }

    // CAL-6, CAL-13
    @Test
    fun `rest days and races`() {
        val a = Race("Big race", "2027-01-10", Race.A)
        val c = Race("Small race", "2027-01-09", Race.C)
        assertEquals(listOf("Monday is your rest day."), warnings(emptyList(), days(TestPlans.run("x", "2027-01-11"))))
        assertEquals(listOf("Saturday is the day before your A race, which should have no training."), warnings(emptyList(), days(TestPlans.run("x", "2027-01-09")), listOf(a)))
        assertEquals("the morning before a C race is fine", emptyList<String>(), warnings(emptyList(), days(TestPlans.run("x", "2027-01-08")), listOf(c)))
        val evening = days(TestPlans.run("x", "2027-01-08").replace("morning", "evening"))
        assertEquals(listOf("Friday is the evening before Small race, which should have no training."), warnings(emptyList(), evening, listOf(c)))
        assertEquals(listOf("Saturday is the day of Small race."), warnings(emptyList(), days(TestPlans.swim("x", "2027-01-09")), listOf(c)))
    }

    // CAL-21: January 9, 2027 is a Saturday
    @Test
    fun `the rest day can be on the weekend`() {
        val week = listOf(WeekLimits("2027-01-04", rest = listOf("2027-01-09")))
        assertEquals(listOf("Saturday is your rest day."), warnings(emptyList(), days(TestPlans.swim("x", "2027-01-09")), limits = week))
        assertEquals(emptyList<String>(), warnings(emptyList(), days(TestPlans.swim("x", "2027-01-04")), limits = week))
    }

    // CAL-3
    @Test
    fun `more than the time I have`() {
        val two = days(TestPlans.swim("s", "2027-01-06"), TestPlans.ride("r", "2027-01-06"))
        assertEquals(listOf("Wednesday morning would have 1 hr, 20 min of training, and you have 1 hr."), warnings(two.take(1), two, stats = limits))
        assertEquals("without limits there is nothing to compare with", emptyList<String>(), warnings(two.take(1), two))
        val evening = days(TestPlans.swim("s", "2027-01-06").replace("morning", "evening"))
        assertEquals(listOf("Wednesday evening would have 40 min of training, and you have no time."), warnings(emptyList(), evening, stats = limits))
    }

    @Test
    fun `what was already so is not said again`() {
        val both = arrayOf(TestPlans.run("x", "2027-01-08"), long("long", "2027-01-09"))
        assertEquals(emptyList<String>(), warnings(days(*both), days(*both, TestPlans.swim("s", "2027-01-08"))))
    }

    // CAL-11
    @Test
    fun `leg strength before a hard workout on the same day`() {
        val legs = TestPlans.lift("legs", "2027-01-06")
        val run = long("long", "2027-01-06")
        val expected = listOf("Wednesday would have leg strength before a hard or long workout.")
        assertEquals(expected, warnings(days(run), days(legs, run.replace("morning", "evening"))))
        assertEquals("after it is fine", emptyList<String>(), warnings(days(run), days(legs.replace("morning", "evening"), run)))
    }

    private fun test(id: String, day: String, name: String) = TestPlans.workout(id, day, "swim", """"name":"$name","minutes":40,"test":true""")

    // TEST-4, TEST-5
    @Test
    fun `tests in the wrong week`() {
        val first = test("a", "2027-01-05", "Swim test")
        val expected = listOf("The week of January 4 would have 2 tests: Swim test and Run test.")
        assertEquals(expected, warnings(days(first), days(first, test("b", "2027-01-07", "Run test"))))
        fun moved(why: String) = warnings(emptyList(), days(first), limits = listOf(WeekLimits("2027-01-04", noTest = why)))
        assertEquals(listOf("Swim test would be in a recovery week."), moved("recovery"))
        assertEquals(listOf("Swim test would be too close to a race."), moved("race"))
    }

    // P11
    @Test
    fun `more hard workouts than the plan allows`() {
        val limits = listOf(WeekLimits("2027-01-04", hard = 1))
        val two = days(hard("a", "2027-01-05"), hard("b", "2027-01-07"))
        assertEquals(listOf("The week of January 4 would have 2 hard workouts. The plan has at most 1."), warnings(two.take(1), two, limits = limits))
        assertEquals("within the week nothing changes", emptyList<String>(), warnings(two, days(hard("a", "2027-01-05"), hard("b", "2027-01-08")), limits = limits))
    }
}
