package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

internal const val LAST_WEEK = 39

/** The last week before the taper. */
internal const val LAST_NORMAL = 35

/** How far a plan without a race day reaches at least. This only decides how much is shown. */
private const val WEEKS_AHEAD = 26L

/** The race distance or other goal, and the level (CAL-19, CAL-20). */
@Serializable
data class Goal(
    /**
     * `race`: an A race with its date. `distance`: a race without one. `none`: no race. `between`: the time after an A
     * race until the next one is entered.
     */
    val kind: String = "race",
    val distance: String = "half",
    val level: String = "intermediate",
    /**
     * Whether rides stay indoors in winter (BIKE-4). Null if the user didn't choose, which keeps the dates of BIKE-1.
     */
    val winter: Boolean? = null,
    val south: Boolean = false,
    /**
     * The plan follows another one, so it starts from the newest training, even if that is above the first week of the
     * level.
     */
    val carried: Boolean = false,
    /** The last week of the calendar. Without a race day it moves on automatically. */
    val lastWeek: Int = LAST_WEEK,
    /** The A race before this one was so close that the taper is short (P56). */
    val shortTaper: Boolean = false,
    /** The level just went up automatically, so workouts are added slowly (CAL-30). */
    val movedUp: Boolean = false,
) {
    /** What starts a new season when it changes. */
    val key get() = listOf(kind, if (kind == "none") "" else distance, level)
}

/** A week of training, by sport: what was logged before the plan started (CAL-12), or what a level begins with. */
@Serializable
data class TrainingWeek(
    val sessions: Map<String, Int>,
    val minutes: Map<String, Double>,
    /** The longest session of each sport, in minutes. */
    val longest: Map<String, Double>,
)

/**
 * The calendar of a season for the user's level, race and goal, like the server's shape.py. The planner knows one
 * calendar: weeks 1 to 39, counted back from the A race, for a 70.3 at the intermediate level. This changes the
 * approved rules so that the same planner makes the other plans.
 */
internal class Shape(
    val rules: Rules,
    val week1: LocalDate,
    val lastWeek: Int,
    /** One after the last week if there is no race to taper for. */
    val firstTaper: Int,
) {
    companion object {
        /**
         * The distance of a race, by the length of its ride, which differs most. A race without one is planned as
         * before.
         */
        fun distanceOf(rules: Rules, bikeM: Double?): String {
            if (bikeM == null || bikeM == 0.0) return "half"
            val km = bikeM / 1000
            return listOf("sprint", "olympic", "half", "full").minBy { name ->
                val usual = rules.distances.values[name].raceBikeKm
                max(km / usual, usual / km)
            }
        }

        /** The Monday after the last week that the plan should have (CAL-28). Null in older libraries. */
        fun until(rules: Rules, today: LocalDate): LocalDate? = rules.yearAhead?.let { today.monday.plusWeeks(it.values.weeks + 1L) }

        /** Whether the next race is too soon after an A race for a whole taper (P56). */
        fun isClose(rules: Rules, raced: LocalDate, following: LocalDate) =
            rules.afterRace?.let { daysBetween(raced, following) <= it.values.closeRace.weeks * 7 } == true

        /** Adds whole rounds of the repeated weeks until the plan reaches far enough. */
        fun lastWeekFrom(rules: Rules, started: LocalDate, today: LocalDate): Int {
            val (first, last) = rules.withoutDate.values.repeatWeeks
            var weeks = last + (last - first + 1)
            val end = until(rules, today) ?: today.plusWeeks(WEEKS_AHEAD)
            while (started.plusWeeks(weeks.toLong()) < end) weeks += last - first + 1
            return weeks
        }

        /** The last day of a plan without a race day. */
        fun lastDay(goal: Goal, started: LocalDate): LocalDate = started.monday.plusWeeks(goal.lastWeek.toLong()).minusDays(1)

        /**
         * The training a plan of this level begins with (CAL-24). The planner never starts above the first week of the
         * plan itself.
         */
        fun firstWeek(rules: Rules, level: String): TrainingWeek {
            val usual = rules.milestones.values.let { it.getValue(it.keys.min()) }
            val start = rules.levels.values[level]
            val sessions = start?.sessions ?: usual.sessions
            val minutes = start?.minutes ?: usual.minutes
            fun longest(at: Int, long: Double) = if (sessions[at] == 1) minutes[at] else minutes[at] * long / usual.minutes[at]
            return TrainingWeek(SPORTS.zip(sessions).toMap(), SPORTS.zip(minutes).toMap(), mapOf("bike" to longest(1, usual.longRide), "run" to longest(2, usual.longRun)))
        }

        /** [end] is the day of the A race, or the last day of a plan without one. */
        fun of(library: Rules, goal: Goal, end: LocalDate, before: TrainingWeek?): Shape {
            var rules = library
            val level = library.levels.values[goal.level]
            val distance = library.distances.values[goal.distance]
            if (goal.kind != "race") rules = rules.repeated(goal)
            var firstTaper = if (goal.kind == "race") LAST_NORMAL + 1 else goal.lastWeek + 1
            val afterRace = rules.afterRace
            if (goal.shortTaper && afterRace != null) {
                firstTaper = LAST_WEEK + 1 - afterRace.values.closeRace.taperWeeks
                rules = rules.shortTaper(firstTaper)
            }
            rules.shortBricks?.takeIf { it.values[goal.distance] != null && goal.kind in listOf("race", "distance") }?.let { short ->
                // Bricks for Sprint and Olympic, always easy (P57). Before library version 1.20.0 there were none,
                // because these plans have no third run to replace.
                rules = rules.copy(bricks = rules.bricks.with(rules.bricks.values.mapValues { short.values.workout }))
            }
            if (goal.key.drop(1) != listOf("half", "intermediate") || goal.kind == "distance" || goal.carried) {
                rules = rules.sized(goal, distance, level, before.takeIf { goal.carried })
            }
            val pace = if (goal.kind == "none") library.levels.values.beginner else level
            if (pace != null) rules = rules.paced(pace)
            if (goal.level == "beginner") {
                rules = rules.copy(
                    weekLayout = rules.weekLayout.with(library.restDays.values.beginner),
                    // The test of this plan is longer than any run so far, so it waits until that is no big step.
                    tests = rules.tests.with(rules.tests.values.copy(runLimitExemptWeeks = emptyList())),
                )
            }
            return Shape(rules, end.monday.minusWeeks(goal.lastWeek - 1L), goal.lastWeek, firstTaper)
        }

        /** Whether the time stays as it is until there is a new A race, and until its week 1 (P56). */
        fun isBetween(rules: Rules, goal: Goal, week: Int) = rules.afterRace != null && (goal.kind == "between" || goal.carried && week < 1)

        /** [first]: the week in which the plan starts. [raced]: the distance of the A race before it, if it follows one. */
        fun easierWeeks(rules: Rules, goal: Goal, first: Int, raced: String?, recovers: Boolean = true): Easier {
            var scheduled = rules.calendar.values.recoveryWeeks.toSet()
            val rule = rules.afterRace?.values ?: return Easier(emptyMap(), scheduled, first)
            val after = if (raced != null && recovers) rule[raced].percent.withIndex().associate { (at, percent) -> first + at to percent / 100 } else emptyMap()
            val normal = first + after.size
            if (isBetween(rules, goal, first)) {
                val every = rule.between.recoveryEveryWeeks
                val last = if (goal.kind == "between") goal.lastWeek else 0
                // Before week 1, the recovery weeks continue the rhythm of the calendar.
                val rest = if (goal.kind == "race") 0 else (normal - 1).mod(every)
                scheduled = scheduled.filter { !isBetween(rules, goal, it) }.toSet() + (first..last).filter { it.mod(every) == rest }
            }
            // Not so soon after the recovery from the race, and never in the week with the FTP test.
            if (raced != null) scheduled = scheduled - (first until normal + 2).toSet()
            return Easier(after, scheduled, normal)
        }

        /** The longest ride and run of these milestones, in minutes. */
        fun reach(rules: Rules): Pair<Int, Int> = rules.milestones.values.let { it.getValue(it.keys.max()) }.let { it.longRide.toInt() to it.longRun.toInt() }

        /** Whether the weekend has less time than the other days. The keys are (is it a weekend, part of the day). */
        fun isWeekendShorter(available: Map<Pair<Boolean, String>, Double>): Boolean {
            fun longest(weekend: Boolean) = available.filterKeys { it.first == weekend }.values.maxOrNull() ?: 0.0
            return longest(true) < longest(false)
        }

        /** The week layout with its rest day (CAL-21). [moves]: the weekend has less time, and no race is near. */
        fun layoutOf(rules: Rules, moves: Boolean): WeekLayout {
            val usual = rules.weekLayout.values
            if (!moves) return usual
            val first = DAYS.indexOf(rules.restDays.values.weekendIsShorter.mondayMovesTo)
            return usual.with(DAYS.indices.map { usual.days[(it - first).mod(DAYS.size)] })
        }

        /**
         * The rest days, from 0 for Monday. In plans from before library version 1.21.0, a third strength workout may
         * be on one of them.
         */
        fun restDays(layout: WeekLayout): List<Int> = DAYS.indices.filter { layout.days[it].slots.all { slot -> slot == "upper_body_2" } }
    }
}

/** The easy weeks of a plan. */
internal class Easier(
    /** By week, the share of the last full week (P56). */
    val afterRace: Map<Int, Double>,
    /** The recovery weeks of the calendar. */
    val scheduled: Set<Int>,
    val firstNormal: Int,
)

/** Keeps the last weeks of the usual taper. The others are normal again. */
private fun Rules.shortTaper(first: Int): Rules {
    val year = calendar.values
    val phases = year.phases.copy(peak = listOf(year.phases.peak[0], first - 1), taper = listOf(first, year.phases.taper[1]))
    val old = taper.values
    return copy(
        calendar = calendar.with(year.copy(phases = phases)),
        taper = taper.with(
            old.copy(
                percent = old.percent.filterKeys { it >= first },
                strengthSessions = old.strengthSessions.filterKeys { it >= first },
                strengthWholeBody = old.strengthWholeBody.filterKeys { it >= first },
            ),
        ),
    )
}

internal fun <T> Rule<T>.with(values: T) = copy(values = values)

/** The milestones from the first week of the level to the highest week of the distance. */
private fun Rules.sized(goal: Goal, distance: DistanceRule, level: LevelStart?, before: TrainingWeek?): Rules {
    val goals = milestones.values
    val usualFirst = goals.getValue(goals.keys.min())
    val usualPeak = goals.getValue(goals.keys.max())
    var sessions = level?.sessions ?: usualFirst.sessions
    var first = level?.minutes ?: usualFirst.minutes
    // The longest ride and run have the same share of the week as in the 70.3 plan, or are the only ones.
    fun longest(at: Int, usual: Double) = if (sessions[at] == 1) first[at] else first[at] * usual / usualFirst.minutes[at]
    var longRide = longest(1, usualFirst.longRide)
    var longRun = longest(2, usualFirst.longRun)
    val peak: List<Double>
    val peakRide: Double
    val peakRun: Double
    if (goal.distance == "half") {
        peak = usualPeak.minutes
        peakRide = usualPeak.longRide
        peakRun = usualPeak.longRun
    } else {
        val usual = usualPeak.minutes.take(3).sum()
        peak = usualPeak.minutes.take(3).map { it * distance.hours * 60 / usual } + usualPeak.minutes[3]
        peakRide = distance.longest.bikeMinutes
        peakRun = distance.longest.runMinutes
    }
    val most = distance.sessions + distance.strengthAtMost
    if (before != null) {
        sessions = SPORTS.indices.map { max(sessions[it], min(before.sessions[SPORTS[it]] ?: 0, most[it])) }
        first = SPORTS.indices.map { max(first[it], before.minutes[SPORTS[it]] ?: 0.0) }
        longRide = max(longRide, before.longest["bike"] ?: 0.0)
        longRun = max(longRun, before.longest["run"] ?: 0.0)
    }
    first = first.zip(peak, ::min)
    longRide = min(longRide, peakRide)
    longRun = min(longRun, peakRun)

    /** From [low] to [high], as far as the 70.3 plan has come in this week. */
    fun between(low: Double, high: Double, usual: Double, usualLow: Double, usualHigh: Double): Double {
        val share = if (usualHigh > usualLow) (usual - usualLow) / (usualHigh - usualLow) else 1.0
        return low + (high - low) * share
    }

    var new = goals.mapValues { (_, one) ->
        Milestone(
            sessions,
            one.minutes.indices.map { between(first[it], peak[it], one.minutes[it], usualFirst.minutes[it], usualPeak.minutes[it]) },
            between(longRide, peakRide, one.longRide, usualFirst.longRide, usualPeak.longRide),
            between(longRun, peakRun, one.longRun, usualFirst.longRun, usualPeak.longRun),
        )
    }
    // The length grows first, over the weeks this distance needs at least. The limits can make it slower.
    if (goal.kind == "distance") new = mapOf(1 to new.getValue(goals.keys.min()), distance.leastWeeks to new.getValue(goals.keys.max()))

    val top = SPORTS.zip(most).toMap()
    val adding = (level?.adding ?: addingSessions.values.week).filterValues { it.last().digitToInt() <= top.getValue(it.substringBefore('_')) }
    val schedule = workouts.values
    return copy(
        milestones = milestones.with(new),
        addingSessions = addingSessions.with(addingSessions.values.copy(week = adding)),
        workouts = if (goal.distance != "full") {
            workouts
        } else {
            workouts.with(schedule.copy(swim1 = schedule.swim1.mapValues { (_, name) -> name.replace("swim-long", "swim-long-full") }))
        },
        longestSessions = longestSessions.with(distance.longest),
    )
}

/** The increases of LIMITS, or a share of them (P50). */
private fun Rules.paced(level: LevelStart): Rules {
    if (level.increasePercent == 100.0) return this
    val part = level.increasePercent / 100
    val old = limits.values
    return copy(
        limits = limits.with(
            old.copy(
                sportIncrease = SportIncrease(old.sportIncrease.percent * part, old.sportIncrease.orMinutesIfLarger * part),
                runSessionIncrease = RunIncrease(old.runSessionIncrease.percent * part, old.runSessionIncrease.orMinutesIfSmaller * part),
            ),
        ),
    )
}

/** Weeks 1 to 35, then the last ones again and again, without a taper (P54). */
private fun Rules.repeated(goal: Goal): Rules {
    val (first, last) = withoutDate.values.repeatWeeks
    val end = goal.lastWeek
    fun usual(week: Int) = if (week <= last) week else first + (week - last - 1) % (last - first + 1)
    fun <T : Any> schedule(values: Map<Int, T>) = (1..end).mapNotNull { week -> values[usual(week)]?.let { week to it } }.toMap()
    fun those(values: List<Int>) = (1..end).filter { usual(it) in values }

    val year = calendar.values
    val slots = workouts.values
    return copy(
        calendar = calendar.with(
            year.copy(
                phases = year.phases.copy(peak = listOf(year.phases.peak[0], end), taper = listOf(end + 1, end + 1)),
                recoveryWeeks = those(year.recoveryWeeks),
                testWeeks = TestWeeks(those(year.testWeeks.bike), those(year.testWeeks.swim), those(year.testWeeks.run)),
            ),
        ),
        workouts = workouts.with(slots.copy(bikeHard = schedule(slots.bikeHard), runHard = schedule(slots.runHard), longRide = schedule(slots.longRide))),
        bricks = bricks.with(if (goal.kind == "distance") schedule(bricks.values) else emptyMap()),
        outdoors = outdoors.with(outdoors.values.copy(outdoorLongRideWeeks = those(outdoors.values.outdoorLongRideWeeks), openWaterWeeks = emptyList())),
        taper = taper.with(taper.values.copy(percent = emptyMap(), strengthSessions = emptyMap(), strengthWholeBody = emptyMap())),
        tests = tests.with(tests.values.copy(runLimitExemptWeeks = those(tests.values.runLimitExemptWeeks), thirdStrengthSessionUntilWeek = end)),
    )
}
