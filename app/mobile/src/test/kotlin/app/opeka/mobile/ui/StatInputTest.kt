package app.opeka.mobile.ui

import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.Race
import app.opeka.mobile.data.Stat
import app.opeka.mobile.data.Stat.Type
import app.opeka.mobile.data.UserStat
import app.opeka.mobile.data.WeightPhase
import java.time.LocalDate
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** UI-9, WT-3. Every value is invented. */
class StatInputTest {
    @After
    fun usualUnits() {
        Shown.units = UnitChoice()
    }

    private fun roundTrip(type: Type, vararg typed: String) = type.typed(checkNotNull(type.parse(typed.toList())))

    @Test
    fun `what is typed is what is shown`() {
        assertEquals(1.8288, Type.HEIGHT.parse(listOf("6", ""))!!, 1e-9)
        assertEquals(listOf("5", "11.5"), roundTrip(Type.HEIGHT, "5", "11.5"))
        assertEquals(listOf("2", "05"), roundTrip(Type.SWIM_PACE, "2", "05"))
        assertEquals(listOf("0", "35", "20"), roundTrip(Type.DURATION, "", "35", "20"))
        assertEquals(listOf("6.25"), roundTrip(Type.ROAD_DISTANCE, "6.25"))
        assertEquals(listOf("32.5"), roundTrip(Type.GIRTH, "32.5"))
        assertEquals(listOf("1650"), roundTrip(Type.SWIM_DISTANCE, "1650"))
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
        assertEquals(meters, Type.ROAD_DISTANCE.parse(Type.ROAD_DISTANCE.typed(meters), meters)!!, 0.0)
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

    @Test
    fun `metric units change what is shown and not what is stored (UI-15)`() {
        fun shown(stat: Stat, value: Double) = UserStat(stat.wire, "2027-01-05", value).shownText()
        Shown.units = UnitChoice(metric = true, pool = "50m")
        assertEquals("182.9 cm", shown(Stat.HEIGHT, 1.8288))
        assertEquals("82.6 cm", shown(Stat.WAIST, 0.8255))
        assertEquals("2:00 per 100 m", shown(Stat.POOL_PACE, 109.728))
        assertEquals("5:00 per km", shown(Stat.RUN_PACE, 482.8032))
        assertEquals("1500 m", shown(Stat.LONGEST_SWIM, 1500.0))
        assertEquals("10.5 km", shown(Stat.LONGEST_RUN, 10500.0))
        assertEquals(109.728, Type.SWIM_PACE.parse(listOf("2", "00"))!!, 1e-9)
        assertEquals(482.8032, Type.RUN_PACE.parse(listOf("5", ""))!!, 1e-9)
        assertEquals(1.8, Type.HEIGHT.parse(listOf("180"))!!, 1e-9)
        assertEquals(0.8, Type.GIRTH.parse(listOf("80"))!!, 1e-9)
        assertEquals(10500.0, Type.ROAD_DISTANCE.parse(listOf("10.5"))!!, 1e-9)
        assertEquals("an unchanged one stays exact", 125.0, Type.SWIM_PACE.parse(Type.SWIM_PACE.typed(125.0), 125.0)!!, 0.0)
        assertEquals("Weight (kg)", Type.WEIGHT.parts().single().label)
        assertEquals("a weight keeps its unit", "100.5 lb", UserStat("target_weight", "2027-01-05", 100.5, WeightUnit.LB).shownText())
    }

    @Test
    fun `the pool has its own unit (UI-15)`() {
        Shown.units = UnitChoice(metric = false, pool = "25m")
        assertEquals("1500 m", UserStat("longest_swim_m", "2027-01-05", 1500.0).shownText())
        assertEquals("10:00 per mi", UserStat("easy_run_pace_s_per_mi", "2027-01-05", 600.0).shownText())
        Shown.units = UnitChoice(metric = true, pool = "25yd")
        assertEquals("2:05 per 100 yd", UserStat("pool_pace_s_per_100yd", "2027-01-05", 125.0).shownText())
    }

    @Test
    fun `a new device takes the units of its region (UI-15)`() {
        assertEquals(UnitChoice(), UnitChoice.ofRegion(Locale.US))
        assertEquals(UnitChoice(metric = true, pool = "25m"), UnitChoice.ofRegion(Locale.GERMANY))
        assertEquals("no region", UnitChoice(), UnitChoice.ofRegion(Locale.ENGLISH))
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
