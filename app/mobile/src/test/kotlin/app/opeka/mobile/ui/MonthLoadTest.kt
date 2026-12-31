package app.opeka.mobile.ui

import app.opeka.core.load.Stress
import app.opeka.mobile.data.LogEntry
import app.opeka.mobile.data.LoggedSport
import app.opeka.mobile.data.LoggedWorkout
import app.opeka.mobile.data.TestPlans
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class MonthLoadTest {
    private val first = LocalDate.parse("2027-01-04")
    private val end = LocalDate.parse("2027-02-01")

    private fun logOf(vararg workouts: LoggedWorkout) = LogUi.of(
        workouts.mapIndexed { index, it -> LogEntry("log-$index", it) }, emptyList(), emptyMap(), LocalDate.parse("2027-02-02"), ZoneId.of("UTC"),
        TestPlans.of(
            TestPlans.swim("swim", "2027-01-04"), TestPlans.run("run", "2027-01-05"), TestPlans.ride("ride", "2027-01-31"),
            // The days before and after the period.
            TestPlans.run("before", "2027-01-03"), TestPlans.run("after", "2027-02-01"),
        ),
    )

    // REV-11: "Planned and completed ... load match the logs and the plan, for each sport"
    @Test
    fun `the load of a monthly review matches the plan and the logs of each sport`() {
        val log = logOf(
            LoggedWorkout(LoggedSport.SWIM, "2027-01-04", 2400, rpe = 4),
            LoggedWorkout(LoggedSport.RUN, "2027-01-05", 1800, rpe = 3),
            LoggedWorkout(LoggedSport.RUN, "2027-01-12", 1200, rpe = 5),
            LoggedWorkout(LoggedSport.INDOOR_BIKE, "2027-01-31", 3600, rpe = 6),
            LoggedWorkout(LoggedSport.RUN, "2027-02-01", 3600, rpe = 5),
        )
        val planned = log.plannedLoad(first, end)
        assertEquals(setOf(SportKind.SWIM, SportKind.RUN, SportKind.BIKE), planned.keys)
        assertEquals(Stress.fromRpe(2400, 3.0), planned.getValue(SportKind.SWIM), 1e-9)
        assertEquals(Stress.fromRpe(27 * 60, 2.5), planned.getValue(SportKind.RUN), 1e-9)
        val ride = checkNotNull(log.plan).workouts.single { it.id == "ride" }
        assertEquals(checkNotNull(Stress.planned(checkNotNull(ride.rideOrNull()).expand())), planned.getValue(SportKind.BIKE), 1e-9)

        val done = log.doneIn(first, end).groupBy { it.sport.kind }.mapValues { (_, same) -> same.sumOf { checkNotNull(it.stress) } }
        assertEquals(Stress.fromRpe(2400, 4.0), done.getValue(SportKind.SWIM), 1e-9)
        assertEquals(Stress.fromRpe(1800, 3.0) + Stress.fromRpe(1200, 5.0), done.getValue(SportKind.RUN), 1e-9)
        assertEquals(Stress.fromRpe(3600, 6.0), done.getValue(SportKind.BIKE), 1e-9)
    }
}
