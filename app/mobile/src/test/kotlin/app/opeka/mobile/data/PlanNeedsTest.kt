package app.opeka.mobile.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate

class PlanNeedsTest {
    private val monday = LocalDate.parse("2027-01-04")
    private val all = PlanNeeds.VALUES.flatMap { it.first }.toSet() + Stat.TRAINING_FOR

    private fun missing(today: LocalDate, stats: Set<Stat> = all, races: List<Race> = emptyList(), vararg trained: String, answered: String? = null, beginner: Boolean = false) =
        PlanNeeds.missing(today, stats, races, trained.map(LocalDate::parse), listOfNotNull(answered?.let(LocalDate::parse)), beginner).size

    // UI-14: the same as in the server's plans.py
    @Test
    fun `lists what the server needs for a plan`() {
        assertEquals("the goal, the times and how I trained", 3, missing(monday, emptySet()))
        assertEquals(0, missing(monday, trained = arrayOf("2027-01-03")))
        assertEquals("one of the four times is not enough", 1, missing(monday, all - Stat.WEEKEND_EVENING, trained = arrayOf("2027-01-03")))
    }

    // CAL-12: the week before the next Monday
    @Test
    fun `a workout counts only in the week before the start`() {
        assertEquals("too old", 1, missing(monday, trained = arrayOf("2026-12-27")))
        assertEquals("on a Monday the plan starts today", 1, missing(monday, trained = arrayOf("2027-01-04")))
        assertEquals("the start is a week later", 0, missing(monday.plusDays(1), trained = arrayOf("2027-01-04")))
    }

    // CAL-24
    @Test
    fun `an answer about last week, or being a beginner, replaces the workout`() {
        assertEquals(1, missing(monday))
        assertEquals(0, missing(monday, answered = "2027-01-04"))
        assertEquals(0, missing(monday, answered = "2026-12-28"))
        assertEquals("said too long ago", 1, missing(monday, answered = "2026-12-27"))
        assertEquals(0, missing(monday, beginner = true))
    }

    // CAL-20
    @Test
    fun `an A race to come is a goal, any other is not`() {
        val without = all - Stat.TRAINING_FOR
        assertEquals(0, missing(monday, without, listOf(Race("Test race", "2027-06-05", Race.A)), "2027-01-03"))
        assertEquals(1, missing(monday, without, listOf(Race("Test race", "2027-06-05", Race.B)), "2027-01-03"))
        assertEquals(1, missing(monday, without, listOf(Race("Over", "2026-06-05", Race.A)), "2027-01-03"))
    }

    @Test
    fun `every value the server asks for is on the list`() {
        val source = File("../../server/src/opeka/plans.py").readText()
        val needed = source.substringAfter("\nAVAILABLE = {").substringBefore("}")
        val names = Regex("\"([a-z0-9_]+)\":").findAll(needed).map { it.groupValues[1] }.toSet()
        assertEquals(names, PlanNeeds.VALUES.flatMap { it.first }.map { it.wire }.toSet())
    }
}
