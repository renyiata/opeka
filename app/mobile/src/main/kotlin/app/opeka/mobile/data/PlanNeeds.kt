package app.opeka.mobile.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** What the server needs before it makes a plan: `read_inputs` in server/src/opeka/plans.py (CAL-12, UI-14). */
object PlanNeeds {
    private val TIMES = listOf(Stat.WEEKDAY_MORNING, Stat.WEEKDAY_EVENING, Stat.WEEKEND_MORNING, Stat.WEEKEND_EVENING)

    /** Every value of a line is needed. */
    val VALUES = listOf(TIMES to "Your time to train, all four values")

    /**
     * [trained]: the days of the logged swims, rides and runs. [answered]: when the user said how they trained last
     * week. A beginner starts with the smallest week without being asked (CAL-24).
     */
    fun missing(today: LocalDate, stats: Set<Stat>, races: List<Race>, trained: List<LocalDate>, answered: List<LocalDate>, isBeginner: Boolean): List<String> {
        val hasGoal = Race.comingARaces(races, today).isNotEmpty() || Stat.TRAINING_FOR in stats
        // The plan starts on the next Monday, which is today on a Monday.
        val start = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY))
        val hasStart = isBeginner || answered.any { it >= start.minusWeeks(1) && it <= start } || trained.any { it >= start.minusWeeks(1) && it < start }
        return listOfNotNull("Your A race, or what you train for".takeIf { !hasGoal }) +
            VALUES.filter { (needed, _) -> !stats.containsAll(needed) }.map { it.second } +
            listOfNotNull("Whether you trained last week, under Training".takeIf { !hasStart })
    }
}
