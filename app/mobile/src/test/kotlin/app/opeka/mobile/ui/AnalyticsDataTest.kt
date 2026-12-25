package app.opeka.mobile.ui

import app.opeka.core.load.Difficulty
import app.opeka.core.strength.WeightUnit
import app.opeka.mobile.data.BodyWeight
import app.opeka.mobile.data.LogEntry
import app.opeka.mobile.data.LogRecord
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.RideMetricRow
import app.opeka.mobile.data.RideSummary
import app.opeka.mobile.data.SleepScore
import app.opeka.mobile.data.TrainingReadiness
import app.opeka.mobile.data.UserStat
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

// UI-10, with invented numbers
class AnalyticsDataTest {
    private val today = LocalDate.parse("2027-01-28")

    private fun data(
        records: List<LogRecord>, rides: List<RideSummary> = emptyList(), metrics: List<RideMetricRow> = emptyList(), period: Period = Period.MONTH,
    ) = AnalyticsData(
        LogUi.of(records.mapIndexed { index, it -> LogEntry("%03d".format(index), it) }, rides, metrics.associateBy { it.rideId }, today, ZoneId.of("UTC")),
        period,
    )

    private fun run(day: Int, minutes: Double, hr: Int?) =
        LoggedWorkout(LoggedSport.RUN, "2027-01-%02d".format(day), (minutes * 60).toLong(), distanceM = 1609.344, avgHr = hr)

    private fun LineChart.values(series: Int = 0) = this.series[series].points.mapNotNull { it.second }

    // PROG-1
    @Test
    fun `heart rates are grouped by minute of pace`() {
        val chart = data(listOf(run(1, 9.0, 150), run(2, 9.99, 151), run(3, 10.0, 145), run(4, 9.5, null))).hrByPace()
        assertEquals(listOf("9:00-9:59", "10:00-10:59"), chart.series.map { it.name })
        assertEquals(listOf(150.0, 151.0), chart.values(0))
        assertEquals(listOf(145.0), chart.values(1))
    }

    @Test
    fun `at most six paces are drawn, those with the most runs`() {
        val chart = data((6..13).map { run(it, it + 0.5, 150) } + run(20, 13.5, 140) + run(21, 12.5, 140)).hrByPace()
        assertEquals(listOf("6", "7", "8", "9", "12", "13").map { "$it:00-$it:59" }, chart.series.map { it.name })
        assertEquals(6, chart.series.map { it.color }.toSet().size)
    }

    // LOAD-3, UI-6
    @Test
    fun `bars and difficulty use what was done`() {
        val swim = LoggedWorkout(LoggedSport.SWIM, "2027-01-28", 1800, rpe = 4)
        val data = data(listOf(swim, swim.copy(sport = LoggedSport.RUN, rpe = 8), swim.copy(rpe = null)))
        val bars = data.bars(SportKind.entries)
        assertEquals(5, bars.size)
        assertEquals(LocalDate.parse("2027-01-25"), bars.last().first)
        assertEquals(mapOf(SportKind.SWIM to 3600L, SportKind.RUN to 1800L), bars.last().seconds)
        assertEquals("the one without a rating has no stress", 25.0, bars.last().stress.getValue(SportKind.SWIM), 1e-9)
        assertEquals(mapOf(Difficulty.EASY to 0.5, Difficulty.MEDIUM to 0.0, Difficulty.HARD to 0.5), data.difficulty(SportKind.entries))
        assertEquals(12, data(emptyList(), period = Period.YEAR).bars(SportKind.entries).size)
        assertEquals(13, data(emptyList(), period = Period.QUARTER).bars(SportKind.entries).size)
    }

    // LOAD-6, LOAD-7
    @Test
    fun `distance and the longest session count each week and leave out what is unknown`() {
        val short = LoggedWorkout(LoggedSport.RUN, "2027-01-26", 1800, distanceM = 4000.0)
        val data = data(listOf(short, short.copy(day = "2027-01-27", durationS = 2700, distanceM = 6000.0), short.copy(sport = LoggedSport.SWIM, distanceM = null)))
        assertEquals(mapOf(SportKind.RUN to 10_000.0), data.bars(SportKind.entries).last().meters)
        val chart = data.longest(SportKind.entries)
        assertEquals(setOf("Swim", "Run"), chart.series.map { it.name }.toSet())
        val runs = chart.series.single { it.name == "Run" }.points
        assertEquals(LocalDate.parse("2027-01-25") to 45.0, runs.last())
        assertTrue(runs.dropLast(1).all { it.second == null })
    }

    // WT-2, WT-7, SLEEP-2
    @Test
    fun `weight counts once a day, the last entry, and needs four days for an average`() {
        val weights = listOf(25, 26, 27, 28).map { BodyWeight("2027-01-$it", 100.0, WeightUnit.KG) }
        val ride = TestRides.summary.copy(localDate = LocalDate.parse("2027-01-20"), ftpUsed = 200)
        val data = data(weights.dropLast(1) + weights.last().copy(weight = 50.0) + weights.last() + SleepScore("2027-01-28", 70), listOf(ride))
        assertEquals(4, data.weight().values(0).size)
        assertEquals(220.462, data.weight().values(1).single(), 1e-3)
        assertEquals(listOf(2.0), data.wattsPerKilogram().values())
        assertEquals(listOf(70.0), data.sleep().values(0))
        assertEquals(emptyList<Double>(), data.sleep().values(1))
    }

    // UI-9, PROG-1
    @Test
    fun `the FTP comes from User stats, and before its first entry from the rides`() {
        fun ride(day: String, ftp: Int) = TestRides.summary.copy(id = day, localDate = LocalDate.parse(day), ftpUsed = ftp)
        val rides = listOf(ride("2027-01-10", 100), ride("2027-01-26", 100))
        val data = data(listOf(UserStat("ftp", "2027-01-20", 110.0), UserStat("ftp", "2027-01-25", 120.0)), rides)
        assertEquals(listOf(100.0, 110.0, 120.0, 120.0), data.ftp().values())
    }

    // LOAD-4, LOAD-5
    @Test
    fun `ride values come from the stored calculation`() {
        val ride = TestRides.summary.copy(localDate = today, avgHr = 100)
        val metric = RideMetricRow(ride.id, RideMetricRow.FORMULA, stress = 42.0, normalizedW = 150.0, best1W = 200.0, best5W = 180.0, best20W = null)
        val data = data(emptyList(), listOf(ride), listOf(metric))
        assertEquals(listOf(1.5), data.powerPerHeartbeat().values())
        assertEquals(listOf(listOf(200.0), listOf(180.0), emptyList()), (0..2).map { data.bestPower().values(it) })
        assertEquals(42.0, data.bars(SportKind.entries).last().stress.getValue(SportKind.BIKE), 1e-9)
        assertEquals(listOf(140.0, 140.0), data.ftp().values())
        assertEquals(1.0, data.fitness().values(0).single(), 1e-9)
    }

    // STR-13
    @Test
    fun `an exercise shows its heaviest completed set and all sets of a day`() {
        val lift = TestRides.lift.toDo("lift")
        val done = lift.copy(sets = listOf(lift.sets[0].copy(done = true), lift.sets[1].copy(weight = 200.0)))
        val data = data(listOf(LoggedWorkout(LoggedSport.STRENGTH, "2027-01-28", 1800, setsJson = Json.encodeToString(listOf(done)))))
        assertEquals(listOf("lift" to "Invented lift"), data.exercises)
        val chart = data.exercise("lift")
        assertEquals(listOf(100.0), chart.values())
        assertEquals("8 × 100 lb", chart.detail(today))
        assertNull(chart.detail(today.minusDays(1)))
    }

    // SLEEP-3
    @Test
    fun `readiness has its own chart`() {
        val data = data(listOf(TrainingReadiness("2027-01-28", 60), SleepScore("2027-01-28", 70)))
        assertEquals(listOf(60.0), data.readiness().values(0))
        assertEquals(0.0..100.0, data.readiness().range())
    }

    // SLEEP-2
    @Test
    fun `the sleep chart always shows the whole scale`() {
        listOf(0, 50, 100).forEach { assertEquals(0.0..100.0, data(listOf(SleepScore("2027-01-28", it))).sleep().range()) }
        assertEquals("other charts follow their values", 98.0..102.0, data(listOf(BodyWeight("2027-01-28", 100.0, WeightUnit.LB))).weight().range())
        assertNull(data(emptyList()).sleep().range())
    }
}
