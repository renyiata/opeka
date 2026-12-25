package app.opeka.mobile.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** What the server needs before it makes a plan: `read_inputs` in server/src/opeka/plans.py (CAL-12, UI-14). */
object PlanNeeds {
    private val TIMES = listOf(Stat.WEEKDAY_MORNING, Stat.WEEKDAY_EVENING, Stat.WEEKEND_MORNING, Stat.WEEKEND_EVENING)

    /** All stats of a line are needed. */
    val VALUES = listOf(
        TIMES to "Your time to train, all four values",
        listOf(Stat.FTP) to "Your FTP",
        listOf(Stat.RUN_PACE) to "Your easy run pace",
        listOf(Stat.POOL_PACE) to "Your pool pace",
    )

    /** [trained]: the days of my swims, rides and runs. */
    fun missing(today: LocalDate, stats: Set<Stat>, races: List<Race>, trained: List<LocalDate>): List<String> {
        val hasGoal = Race.comingARaces(races, today).isNotEmpty() || Stat.TRAINING_FOR in stats
        // The plan starts on the next Monday, which is today on a Monday.
        val start = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))
        val hasTrained = trained.any { it >= start.minusWeeks(1) && it < start }
        return listOfNotNull("Your A race, or what you train for".takeIf { !hasGoal }) +
            VALUES.filter { (needed, _) -> !stats.containsAll(needed) }.map { it.second } +
            listOfNotNull("A swim, ride or run, logged in the week before the plan starts on a Monday".takeIf { !hasTrained })
    }
}
