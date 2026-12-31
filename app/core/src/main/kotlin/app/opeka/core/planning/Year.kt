package app.opeka.core.planning

import java.time.LocalDate
import kotlinx.serialization.Serializable

/** A season after the current one, as a version of its own would store it (CAL-28). */
@Serializable
data class LaterSeason(val started: Day, val end: Day, val inputs: PlanInputs)

/**
 * Continues the plan after the A race, so that it always covers a year (CAL-28, P61), like the server's year.py. What
 * comes after the race is planned from what the plan has before it. On the Monday after the race a new season replaces
 * it, planned from the training that was really done.
 */
class YearPlan(val plan: MadePlan, val end: LocalDate, val later: List<LaterSeason>) {
    companion object {
        fun of(library: Library, inputs: PlanInputs): YearPlan {
            var made = Planner(library, inputs).plan()
            val workouts = made.workouts.toMutableList()
            val notes = made.notes.toMutableList()
            val parts = mutableListOf<LaterSeason>()
            var now = inputs
            while (true) {
                parts += LaterSeason(now.started ?: now.today, endOf(now), now.withoutDay())
                val until = now.until
                if (now.goal.kind != "race" || until == null || parts.last().end >= until.minusDays(1)) {
                    // Without a race day, the rounds of P54 are planned as a whole, so that one more week changes
                    // nothing before it. A race further away keeps its whole season.
                    val last = if (until == null || now.goal.kind == "race") parts.last().end else until.minusDays(1)
                    return YearPlan(MadePlan(workouts.filter { it.day <= last }, notes), parts.first().end, parts.drop(1))
                }
                now = following(library.rules.rules, now, made.workouts, parts.last().end, until)
                made = Planner(library, now).plan()
                workouts += made.workouts
                notes += made.notes
            }
        }

        private fun endOf(inputs: PlanInputs): LocalDate =
            if (inputs.goal.kind == "race") Planner.comingARace(inputs.races, inputs.today).day else Shape.lastDay(inputs.goal, inputs.started ?: inputs.today)

        /** The season after this one, assuming that everything planned before it is done. */
        private fun following(rules: Rules, before: PlanInputs, workouts: List<Planned>, raced: LocalDate, until: LocalDate): PlanInputs {
            val goal = before.goal
            val rule = checkNotNull(rules.afterRace).values
            val made = Shape.of(rules, goal, raced, before.before)
            val fullWeek = made.week1.plusWeeks(made.firstTaper - 2L)
            val after = before.trained ?: After(goal.distance, raced, fullWeek, planned(workouts, fullWeek) ?: before.before)
            val started = raced.plusDays(7L - raced.weekday)
            val later = before.races.filter { it.day > raced }
            val common = goal.copy(carried = true, shortTaper = false, movedUp = false)
            val next = later.filter { it.priority == "a" }.minByOrNull { it.day }
            val new = when {
                next != null -> common.copy(distance = next.distance, shortTaper = Shape.isClose(rules, raced, next.day), lastWeek = LAST_WEEK)
                else -> {
                    val weeks = Shape.lastWeekFrom(rules, started, until.minusWeeks(checkNotNull(rules.yearAhead).values.weeks + 1L))
                    if (before.wanted == "none") {
                        common.copy(kind = "none", distance = rules.withoutDate.values.noRace.distance, lastWeek = weeks)
                    } else {
                        common.copy(kind = "distance", distance = before.wanted ?: goal.distance, lastWeek = weeks)
                    }
                }
            }
            return before.copy(
                today = started, started = started, races = later, before = after.week.share(rule.startPercent / 100), ftpTested = null,
                adjustments = emptyList(), rises = emptyList(), health = null, aways = emptyList(), goal = new, after = after.copy(runTested = true),
                opening = null, settling = null, trained = null,
            )
        }

        /** What the plan has in this week. Null if it is over, or has nothing. */
        private fun planned(workouts: List<Planned>, monday: LocalDate): TrainingWeek? {
            val here = workouts.filter { it.day >= monday && it.day < monday.plusWeeks(1) && it.sport != "race" }
            val minutes = SPORTS.associateWith { sport ->
                here.filter { it.sport == sport || it.sport == "brick" && sport in listOf("bike", "run") }
                    .map { if (sport == "strength") it.minutes.toDouble() else it.minutesOf(sport) }
            }
            if (ENDURANCE.all { minutes.getValue(it).isEmpty() }) return null
            return TrainingWeek(minutes.mapValues { it.value.size }, minutes.mapValues { it.value.sum() }, minutes.mapValues { it.value.maxOrNull() ?: 0.0 })
        }
    }
}

/** A share of the time of swim, bike and run. Strength is not reduced. */
internal fun TrainingWeek.share(share: Double) =
    copy(minutes = minutes.mapValues { (sport, one) -> if (sport == "strength") one else one * share }, longest = longest.mapValues { it.value * share })
