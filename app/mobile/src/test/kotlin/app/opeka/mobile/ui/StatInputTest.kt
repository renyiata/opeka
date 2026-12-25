package app.opeka.mobile.ui

import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.Stat.Type
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeightPhase
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** UI-9, WT-3. Every value is invented. */
class StatInputTest {
    private fun roundTrip(type: Type, vararg typed: String) = type.typed(checkNotNull(type.parse(typed.toList())))

    @Test
    fun `what is typed is what is shown`() {
        assertEquals(1.8288, Type.HEIGHT.parse(listOf("6", ""))!!, 1e-9)
        assertEquals(listOf("5", "11.5"), roundTrip(Type.HEIGHT, "5", "11.5"))
        assertEquals(listOf("2", "05"), roundTrip(Type.SWIM_PACE, "2", "05"))
        assertEquals(listOf("0", "35", "20"), roundTrip(Type.DURATION, "", "35", "20"))
        assertEquals(listOf("6.25"), roundTrip(Type.MILES, "6.25"))
        assertEquals(listOf("32.5"), roundTrip(Type.INCHES, "32.5"))
        assertEquals(listOf("1650"), roundTrip(Type.YARDS, "1650"))
        assertEquals(listOf("100.5"), roundTrip(Type.WEIGHT, "100.5"))
    }

    @Test
    fun `an impossible or blank value is refused`() {
        assertNull(Type.HEIGHT.parse(listOf("5", "12")))
        assertNull(Type.RUN_PACE.parse(listOf("9", "60")))
        assertNull(Type.DURATION.parse(listOf("1", "60", "")))
        assertNull(Type.DURATION.parse(listOf("", "", "")))
        assertNull(Type.WATTS.parse(listOf("0")))
        assertNull(Type.WEIGHT.parse(listOf(".")))
    }

    @Test
    fun `an unchanged value keeps its exact number`() {
        val meters = 1234.5678
        assertEquals(meters, Type.MILES.parse(Type.MILES.typed(meters), meters)!!, 0.0)
    }

    @Test
    fun `values are shown with their units`() {
        fun shown(stat: Stat, value: Double? = null, text: String? = null, unit: WeightUnit? = null) =
            UserStat(stat.wire, "2027-01-05", value, unit, text).shownText()
        assertEquals("6 ft 0 in", shown(Stat.HEIGHT, 1.8288))
        assertEquals("2:05 per 100 yd", shown(Stat.POOL_PACE, 125.0))
        assertEquals("10:00 per mi", shown(Stat.RUN_PACE, 600.0))
        assertEquals("0:35:20", shown(Stat.LAST_SWIM, 2120.0))
        assertEquals("100.5 lb", shown(Stat.TARGET_WEIGHT, 100.5, unit = WeightUnit.LB))
        assertEquals("Female", shown(Stat.GENDER, text = "female"))
        assertEquals("Blank", shown(Stat.MAX_HR))
        assertEquals("a newer app's value", "5", UserStat("from_a_newer_app", "2027-01-05", 5.0).shownText())
        assertEquals("Gain, 0.5 lb per week", WeightPhase("gain", "2027-01-05", "2027-02-05", 0.5, WeightUnit.LB).shownText())
    }

    // WT-6
    @Test
    fun `phases stay in order and apart`() {
        val hold = WeightPhase("hold", "2027-01-05", "2027-02-05")
        assertNull(hold.problem(emptyList(), emptyList()))
        assertNull(hold.problem(listOf(hold.copy(day = "2027-02-06", endDay = "2027-03-01")), emptyList()))
        assertEquals("These dates overlap another phase.", hold.problem(listOf(hold.copy(day = "2027-02-05", endDay = "2027-03-01")), emptyList()))
        assertEquals("The end date is before the start date.", hold.copy(endDay = "2027-01-04").problem(emptyList(), emptyList()))
    }

    // WT-6
    @Test
    fun `a cut stays clear of the last weeks before an A race`() {
        val race = LocalDate.parse("2027-11-07") // Week 30 starts on August 30.
        val cut = WeightPhase("cut", "2027-07-01", "2027-08-29")
        val tooClose = "No cut in the last 10 weeks before the A race."
        assertNull(cut.problem(emptyList(), listOf(race)))
        assertEquals(tooClose, cut.copy(endDay = "2027-08-30").problem(emptyList(), listOf(race)))
        assertEquals(tooClose, cut.copy(day = "2027-11-07", endDay = "2027-12-01").problem(emptyList(), listOf(race)))
        assertNull(cut.copy(day = "2027-11-08", endDay = "2027-12-01").problem(emptyList(), listOf(race)))
        assertNull("a gain is fine", cut.copy(kind = "gain", endDay = "2027-12-01").problem(emptyList(), listOf(race)))
        assertEquals("Enter your A race first, so that a cut stays clear of it.", cut.problem(emptyList(), emptyList()))
        assertEquals(emptyList<LocalDate>(), Race.aRaceDays(listOf(Race("Invented", "2027-05-01", "b"), Race("Gone", "2027-05-01", "a", deleted = true))))
    }

    // CAL-3
    @Test
    fun `no time to train is a value, and blank is not`() {
        assertEquals(0.0, Type.LIMIT.parse(listOf("0", ""))!!, 0.0)
        assertNull(Type.LIMIT.parse(listOf("", "")))
        assertNull(Type.LIMIT.parse(listOf("1", "60")))
        assertEquals(listOf("1", "30"), roundTrip(Type.LIMIT, "1", "30"))
        assertEquals("No time", UserStat(Stat.WEEKEND_EVENING.wire, "2027-01-05", 0.0).shownText())
        assertEquals("1 hr, 30 min", UserStat(Stat.WEEKDAY_EVENING.wire, "2027-01-05", 5400.0).shownText())
    }

}
