package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

@Serializable
data class PlannedRace(
    val name: String,
    val day: Day,
    val priority: String,
    /** Only set for an A race, for the seasons after this one (CAL-28). */
    val distance: String = "half",
)

/**
 * A change to one week from the weekly review, which the later weeks build on (ADJ-6).
 *
 * [zone] is `easy` for the time of the sport, a hard zone for its blocks, or `all`. A swim has only `easy`. [change] is
 * `more`: 1.5 times the planned step (P33). `same`: last week's level. `less`: 10% less time in it (P37). `recovery`:
 * the whole week becomes a recovery week (P7). `restart`: the time that was really trained becomes the new level (P42).
 * `value`: time moves between sports (P35).
 */
@Serializable
data class Adjustment(
    val monday: Day,
    val sport: String,
    val zone: String,
    val change: String,
    /** Minutes a week, by sport: the level to restart from, or the time that moves. */
    val detail: List<Pair<String, Double>> = emptyList(),
)

/** The FTP went up on this day. The hard rides restart near the last watts that were finished (FTP-4). */
@Serializable
data class FtpRise(
    val day: Day,
    /** The old FTP divided by the new one. */
    val ratio: Double,
    /** The hard blocks of finished rides, newest first: in % of the FTP then, and in % of the new one. */
    val finished: List<Pair<Double, Double>> = emptyList(),
)

/** The A race this season follows (CAL-17). */
@Serializable
data class After(
    val distance: String,
    val raced: Day,
    /** The Monday of the last full week before its taper. */
    val fullWeek: Day,
    /** The training of that week. The recovery is a share of it. */
    val week: TrainingWeek,
    /** The user didn't start in the race, so there is nothing to recover from. */
    val skipped: Boolean = false,
    /** Whether there was a threshold pace by then. */
    val runTested: Boolean = false,
)

@Serializable
data class PlanInputs(
    val today: Day,
    val races: List<PlannedRace>,
    /** Available training minutes by (is it a weekend, part of the day). */
    val available: Map<Pair<Boolean, String>, Double>,
    /** What was logged in the week before the plan started (CAL-12). */
    val before: TrainingWeek,
    /** Seconds per 100 yd. */
    val poolPaceS: Double,
    /**
     * The Monday on which this season's plan begins. A later plan counts from here again, but replaces only today and
     * later.
     */
    val started: Day? = null,
    val ftpTested: Day? = null,
    /** The minutes of `lower`, `upper_a` and `upper_b`, from the user's exercises (STR-17). */
    val strengthMinutes: Map<String, Double> = emptyMap(),
    /** The sets of each exercise in them, used to make a workout fit (P60). */
    val strengthSets: Map<String, List<Int>> = emptyMap(),
    val adjustments: List<Adjustment> = emptyList(),
    /** Every increase of the FTP, oldest first. */
    val rises: List<FtpRise> = emptyList(),
    /** Injuries and illnesses of this season. Null if there are none. */
    val health: Health? = null,
    /** Breaks of this season, by sport. */
    val aways: List<Away> = emptyList(),
    val goal: Goal = Goal(),
    val after: After? = null,
    /** The pool has 25 or 50 m (P58). */
    val metricPool: Boolean = false,
    /**
     * The day the user started with the app (CAL-25). From that day, there is something to do until the first Monday.
     */
    val opening: Day? = null,
    val settling: Settling? = null,
    /** How far the plan has to reach at least (CAL-28), as the first day after it. A single season doesn't use it. */
    val until: Day? = null,
    /** The goal the user chose besides the A race, for the time after it (CAL-20). */
    val wanted: String? = null,
    /** The last full week before the taper, once it is over. */
    val trained: After? = null,
)

data class MadePlan(
    val workouts: List<Planned>,
    /** What could not be done as the rules ask, in plain words. */
    val notes: List<String>,
)

class CannotPlan(message: String) : Exception(message)

/** The training of the last normal week. Increases are counted from here (ADJ-8). */
private data class Load(
    val counts: Map<String, Int>,
    val minutes: Map<String, Double>,
    val longRide: Double,
    val longRun: Double,
    var runs: Map<String, Double> = emptyMap(),
    var easyRide: Double = 0.0,
    /** The length of a second run in the week it is added. The existing one becomes the long run. */
    val newRun: Double? = null,
)

private const val ALL_DAY = 24 * 60.0

/** Weeks between two tests of one sport (TEST-4). */
private const val WEEKS_BETWEEN_TESTS = 8

private val PARTS = listOf("morning", "evening")

/** Half the sets, rounded up (STR-21). */
internal fun halved(sets: Int) = (sets + 1) / 2

/** The sports of these workouts. A brick is a ride and a run. */
private val List<Planned>.sports: Set<String> get() = map { it.sport }.toSet().let { if ("brick" in it) it + listOf("bike", "run") else it }

/** Whether both have the same sport, which is never planned twice a day. */
private fun Planned.shares(other: Planned) = listOf(this).sports.any { it in SPORTS && it in listOf(other).sports }

/** The order of the workouts in a day, by injury risk (CAL-11). */
internal val SPORT_ORDER = mapOf("race" to 0, "run" to 1, "brick" to 2, "bike" to 3, "swim" to 4, "strength" to 5)

/** The zone that an adjustment of this workout is counted under: a hard zone, or `easy`. */
internal fun LibraryWorkout.adjustedZone() = zone?.takeIf { it != "recovery" && it != "endurance" } ?: "easy"

/**
 * Builds the season from the user's values and the approved rules (CAL-1), for a device without a server (SYS-24). The
 * same input gives the same plan, and the same one as the server's planner.py: PlannerTest compares them. Change both
 * together. Every training value comes from the library. Numbers here only count weeks and days.
 */
class Planner(library: Library, private val inputs: PlanInputs) : Filler(library, inputs.poolPaceS, inputs.metricPool) {
    private val goal = inputs.goal
    private val started = inputs.started ?: inputs.today
    private val aRace = if (goal.kind == "race") comingARace(inputs.races, inputs.today) else null
    private val end = aRace?.day ?: Shape.lastDay(goal, started)

    /** The sharpening of the last week also serves the weeks of B and C races. */
    private val sharpening = listOf("bike_hard", "run_hard").associateWith { slot ->
        library.rules.rules.workouts.values[slot].let { it.getValue(it.keys.max()) }
    }

    /** Roughly the minutes of one part of the body. The first weeks of a level have no strength to go by (P60). */
    private val leastStrength = library.rules.rules.milestones.values.values.filter { it.sessions[3] > 0 }.minOfOrNull { it.minutes[3] / it.sessions[3] } ?: 0.0
    private val shape = Shape.of(library.rules.rules, goal, end, inputs.before)
    override val rules: Rules get() = shape.rules
    override val anyDay: LocalDate get() = shape.week1
    private val lastWeek = shape.lastWeek
    private val firstTaper = shape.firstTaper
    private val firstRunDrills = library.drills.run.stages.minOf { it.fromWeek }
    private val isUsual = goal.key.drop(1) == Goal().key.drop(1)

    private val level = rules.levels.values[goal.level]

    /** No hard work before this week. */
    private val hardFrom = level?.takeIf { it.easyWeeksAtStart > 0 && inputs.after == null }?.let { weekOf(started) + it.easyWeeksAtStart } ?: -LAST_WEEK
    private val movedUp = goal.movedUp && rules.levelUp != null
    private val newEvery = max(
        (if (goal.kind == "none") rules.levels.values.beginner else level)?.newSessionEveryWeeks ?: 1,
        rules.levelUp?.values?.newSessionEveryWeeks?.takeIf { movedUp } ?: 1,
    )

    /** How many workouts of each sport every week has (P60). */
    private val each = rules.oneOfEach?.values?.atLeast ?: 0

    /** The last week in which a workout was added to the starting ones. */
    private var newest = -100

    /** Without a race day, the longest sessions come first (CAL-20). */
    private var isLongEnough = goal.kind != "distance" || rules.yearAhead != null && inputs.after != null
    private val weekendIsShorter = Shape.isWeekendShorter(inputs.available)
    private val races: Map<Int, PlannedRace> = inputs.races.sortedByDescending { it.priority }
        .filter { it.priority != "a" && it.day in started..end }.associateBy { weekOf(it.day) }
    private val easier = Shape.easierWeeks(rules, goal, weekOf(started), inputs.after?.distance, recovers = inputs.after?.skipped != true)
    private val recovery = (easier.scheduled + easier.afterRace.keys).toMutableSet()
    private val adjustments = LinkedHashMap<Int, MutableList<Adjustment>>()
    private val notes = mutableListOf<String>()
    private var out = mutableListOf<Planned>()

    /** The level each hard workout returns with, and the one it had last. */
    private val returns = LinkedHashMap<String, Double>()
    private val done = HashMap<String, Double>()

    /** How many points FTP increases have changed in its target. */
    private val moved = HashMap<String, Double>()

    /** How many FTP increases and breaks it already follows. */
    private val risen = HashMap<String, Int>()
    private val spans = inputs.health?.spans(rules.injury.values).orEmpty().toMutableList()
    private val stages = mutableListOf<BreakStage>()

    /** The first day for the test after a long break. Hard work waits for it. */
    private val retests = LinkedHashMap<String, LocalDate>()
    private var uppers = 0
    private var singles = 0

    /** Workouts that had no room on their own day. */
    private var dropped = mutableListOf<Planned>()

    /** How many weeks there was no time for a sport (P60). */
    private var waited = SPORTS.associateWith { 0 }

    /** How many weeks nothing is added, because the first week already has a sport that is new to the user. */
    private var filled = 0
    private var runTested = inputs.after?.runTested == true
    private var tests: Map<Int, Set<String>> = emptyMap()

    init {
        for (one in inputs.adjustments) {
            adjustments.getOrPut(weekOf(one.monday)) { mutableListOf() } += one
            if (one.change == "recovery") recovery += weekOf(one.monday)
        }
        inputs.settling?.let { new -> spans += new.sports.map { Span("hard", it, new.since, new.until, "your first weeks") } }
        comeBack()
        placeTests()
    }

    fun plan(): MadePlan {
        var first = weekOf(started)
        // A new user doesn't wait for a race that is far away (CAL-25). Before week 1, the time stays as it is.
        if (!isBetween(first) && easier.afterRace.isEmpty() && inputs.opening == null && rules.yearAhead == null) {
            if (first < 0) notes += "The plan starts the week before week 1. Training before it is not planned."
            first = max(0, first)
        }
        var load = start(if (easier.afterRace.isEmpty()) first else easier.firstNormal)
        for (week in first..lastWeek) {
            val share = easier.afterRace[week]
            if (share != null && week != lastWeek) {
                layOut(week, recover(week, share))
                continue
            }
            moveTests(week)
            adjustments[week].orEmpty().filter { it.change == "restart" }.forEach { load = restart(load, it.detail.toMap()) }
            adjustBlocks(week)
            if (grows(week)) {
                load = grow(week, load)
                if (!isLongEnough) isLongEnough = reached(load)
                week(week, load, 1.0)
            } else {
                week(week, load, factor(week))
            }
        }
        for (race in races.values + listOfNotNull(aRace)) out += Planned(race.day, weekOf(race.day), "morning", "race", race.name, 0)
        for (one in out) {
            if (one.sport == "bike" && !one.test && (one.week in races || aRace != null && one.week == lastWeek)) {
                one.place = rules.outdoors.values.raceWeekRides
            }
        }
        inputs.opening?.let { open(it, first) }
        settle()
        val plan = out.filter { it.day >= inputs.today && !isRestAfterRace(it) }
            .sortedWith(compareBy({ it.day }, { it.part != "morning" }, { SPORT_ORDER.getValue(it.sport) }))
        return MadePlan(plan, notes)
    }

    // --- The first days ---

    /**
     * A workout on the very first day, and the days of the first week that are left until Monday, all of it easy
     * (CAL-25).
     */
    private fun open(opening: LocalDate, first: Int) {
        val usual = out.filter { it.week == first && it.sport != "race" }.sortedWith(compareBy({ it.day }, { SPORT_ORDER.getValue(it.sport) }))
        val early = usual.filter { it.day.minusWeeks(1) >= opening && it.day.minusWeeks(1) < started }.map { opened(it, it.day.minusWeeks(1)) }.toMutableList()
        val here = if (opening == started) usual else early
        if (here.none { it.day == opening }) {
            val sports = usual.filter { it.sport != "strength" }
            val missed = sports.filter { it.day.weekday < opening.weekday }
            // The first workout of the last day that is already over. Or the next one, which is then done.
            val chosen = missed.firstOrNull { it.day == missed.last().day } ?: sports.firstOrNull { it.day.weekday > opening.weekday }
            chosen?.let { firstOne(it, opening) }?.let { made ->
                if (missed.isEmpty()) {
                    val moved = here.first { it.day.weekday == chosen.day.weekday && it.sport == chosen.sport }
                    early.removeAll { it === moved }
                    out.removeAll { it === moved }
                }
                early += made
            }
        }
        out += early
    }

    /** The same workout on another day, or an easy one instead of a hard one or a test. */
    private fun opened(one: Planned, day: LocalDate): Planned {
        val new = if (one.hard || one.test || one.sport == "brick") {
            easy(if (one.sport == "brick") "bike" else one.sport, one.minutes.toDouble(), one.week)
        } else {
            one.copy(steps = one.steps.map(PlannedStep::deepCopy))
        }
        return new.copy(day = day, part = one.part, note = null, week = one.week - (if (day >= started) 0 else 1))
    }

    /** The evening is still to come, whatever the time of the first start. Null without any time on such a day. */
    private fun firstOne(one: Planned, day: LocalDate): Planned? {
        val left = listOf("evening", "morning").associateWith { inputs.available.getValue((day.weekday >= 5) to it) }
        var new = opened(one, day)
        var part = left.keys.firstOrNull { left.getValue(it) >= new.minutes }
        if (part == null) {
            part = left.keys.maxBy { left.getValue(it) }
            new = shorter(new, left.getValue(part) / new.minutes).copy(day = day, week = new.week)
            if (new.minutes > left.getValue(part)) {
                notes += "$day: no time for ${one.workout}, ${new.minutes} minutes."
                return null
            }
        }
        return new.copy(part = part)
    }

    /** A careful start that follows how the workouts feel (CAL-26, P59). */
    private fun settle() {
        val new = inputs.settling ?: return
        val rule = rules.settlingIn?.values ?: return
        val less = mapOf("harder" to rule.harder, "much_harder" to rule.muchHarder)
        for (sport in new.sports) {
            val mine = out.indices.filter { at -> out[at].let { it.sport == sport && !it.test && it.day >= new.since && it.day < new.until } }
                .sortedWith(compareBy({ out[it].day }, { out[it].part != "morning" }))
            val felt = new.felt.filter { it.sport == sport }
            val cut = HashMap<Int, String>()
            for (one in felt) {
                val following = mine.firstOrNull { out[it].day > one.day } ?: continue
                if (one.kind in less && cut[following] != "much_harder") cut[following] = one.kind
            }
            for (at in mine) {
                val usual = out[at]
                val known = felt.any { it.kind == "easier" && it.day < usual.day }
                var share = if (known) 1.0 else rule.startPercent / 100
                var note = if (known) null else "A little shorter in your first weeks."
                cut[at]?.let { kind ->
                    val percent = less.getValue(kind).shorterPercent
                    share *= 1 - percent / 100
                    note = "${percent.short()}% shorter, because the last one felt harder than expected."
                }
                if (share == 1.0) continue
                out[at] = shorter(usual, share).copy(day = usual.day, part = usual.part, week = usual.week, note = usual.note ?: note)
            }
        }
    }

    // --- After an A race ---

    /** Whether the time stays as it is: until there is a new A race, and until its week 1. */
    private fun isBetween(week: Int) = Shape.isBetween(rules, goal, week)

    /** An easy week after the race. A workout that would be too short is left out, so the others are long enough. */
    private fun recover(week: Int, share: Double): MutableMap<String, Planned> {
        val after = checkNotNull(inputs.after)
        val days = checkNotNull(rules.afterRace).values[after.distance]
        val slots = LinkedHashMap<String, Planned>()
        val order = mapOf(
            "swim" to listOf("swim_1", "swim_2"),
            "bike" to listOf("long_ride_or_brick", "bike_3_easy", "bike_hard"),
            "run" to listOf("long_run", "run_3_easy", "run_hard"),
        )
        val shortest = checkNotNull(swimItem("swim-repeats-100", 0.0, week, shortest = true)).minutes.toDouble()
        for ((sport, names) in order) {
            val quiet = if (sport == "run") max(days.noTrainingDays, days.noRunDays) else days.noTrainingDays
            val free = names.filter { slotDay(week, it) > after.raced.plusDays(quiet.toLong()) }
            val total = floor((after.week.minutes[sport] ?: 0.0) * share)
            val least = if (sport == "swim") shortest else easyMinimum(sport)
            var count = min(after.week.sessions[sport] ?: 0, free.size)
            if (count == 0 || total == 0.0) continue
            count = max(1, min(count, floor(total / least).toInt()))
            val longest = (after.week.longest[sport] ?: 0.0) * share
            val long = when {
                sport == "swim" -> total / count
                count > 1 -> max(total / count, min(longest, total - (count - 1) * least))
                else -> min(total, max(least, longest))
            }
            free.take(count).forEachIndexed { at, name ->
                val minutes = if (at == 0) long else (total - long) / (count - 1)
                slots[name] = easy(sport, min(floor(minutes), limit(name, week)), week, isLong = at == 0 && sport != "swim")
            }
        }
        if (week != weekOf(started)) strength(week, after.week.sessions["strength"] ?: 0, full = false, slots)
        return slots
    }

    /** Easy days in a race week that follows so soon after another race (P56). */
    private fun isRestAfterRace(one: Planned): Boolean {
        val after = inputs.after?.takeIf { !it.skipped } ?: return false
        val days = rules.afterRace?.values?.get(after.distance) ?: return false
        return one.sport != "race" && daysBetween(after.raced, one.day) <= if (one.sport in listOf("run", "brick")) days.noRunDays else days.noTrainingDays
    }

    // --- Injury, illness and breaks ---

    /** What each break changes on the way back (P42). */
    private fun comeBack() {
        val rule = rules.breaks.values
        for (away in inputs.aways.filter { it.sport != "strength" }) {
            val found = away.stages(rule)
            stages += found
            val reason = "your break"
            spans += found.filter { it.easy }.map { Span("hard", it.sport, it.start, it.until, reason) }
            if (!away.isReal(rule)) continue
            val over = found.last().until
            spans += Span("growth", away.sport, away.missed, over, reason)
            spans += Span("test", away.sport, away.missed, over, reason)
            if (away.isLong(rule) && away.sport in listOf("bike", "run")) retests[away.sport] = over
        }
    }

    /** Why hard work, increases or tests are on hold, or null. */
    private fun held(kind: String, sport: String, first: LocalDate, days: Long = 1): String? {
        spans.firstOrNull { it.covers(kind, sport, first, first.plusDays(days)) }?.let { return it.reason }
        val retest = retests[sport]
        return "the test after your break".takeIf { kind == "hard" && retest != null && first >= retest }
    }

    /** The reason to hold something, without the wait for the test itself. */
    private fun heldTest(kind: String, sport: String, day: LocalDate) = spans.firstOrNull { it.covers(kind, sport, day, day.plusDays(1)) }?.reason

    private fun slotDay(week: Int, slot: String): LocalDate {
        val at = layout(week).days.indexOfFirst { slot in it.slots }
        return day(week, if (at < 0) DAYS.last() else DAYS[at])
    }

    /**
     * With less time on the weekend, the whole week moves so that its rest day falls there (CAL-21). Not around a race,
     * whose days are fixed.
     */
    private fun layout(week: Int) = Shape.layoutOf(rules, weekendIsShorter && week !in races && week - 1 !in races)

    private fun mayBeHard(week: Int) = week >= hardFrom && isLongEnough

    /** The day of a hard workout. */
    private fun dayOf(name: String, week: Int): LocalDate {
        val isLongRide = name.startsWith("bike-long") || name == "bike-race-effort"
        return slotDay(week, if (isLongRide) "long_ride_or_brick" else "${name.substringBefore('-')}_hard")
    }

    /** The note that explains an easy workout, or null if it can be hard. */
    private fun whyEasy(name: String, week: Int): String? {
        val reason = held("hard", name.substringBefore('-'), dayOf(name, week)) ?: return null
        val zone = zone(name).let { if (it == "vo2max") "VO2 max" else it }
        return "Easy instead of $zone, because of $reason."
    }

    /** Moves tests out of weeks in which their sport is on hold, and plans one as soon as a long break is over. */
    private fun moveTests(week: Int) {
        val days = mapOf("swim" to "swim_1", "bike" to "bike_hard", "run" to "run_hard")
        for (sport in tests[week].orEmpty().sorted()) {
            val day = slotDay(week, days.getValue(sport))
            val reason = heldTest("test", sport, day) ?: heldTest("hard", sport, day) ?: continue
            tests = tests - week
            notes += "Week $week: no $sport test, because of $reason."
            postponeTest(sport, week)
        }
        for ((sport, first) in retests.toList()) {
            val day = slotDay(week, days.getValue(sport))
            if (day < first || heldTest("test", sport, day) != null || heldTest("hard", sport, day) != null) continue
            if (sport !in tests[week].orEmpty()) {
                if (!isFree(week, sport)) {
                    // Near a race there is never a free week, and hard work can't wait forever.
                    if ((week + 1 until lastWeek).none { isFree(it, sport) }) retests -= sport
                    continue
                }
                noTestSoonAfter(week, sport)
                tests = tests + (week to setOf(sport))
            }
            retests -= sport
        }
    }

    /** The next test is at least 8 weeks away, also after a postponed one (TEST-4). */
    private fun noTestSoonAfter(week: Int, sport: String) {
        tests = tests.filter { (one, what) -> sport !in what || one - week !in 1 until WEEKS_BETWEEN_TESTS }
    }

    /** Makes a workout on the way back shorter and slower. */
    private fun returning(one: Planned): Planned {
        if (one.test || one.sport == "brick" || one.sport == "race") return one
        val rule = rules.breaks.values
        if (one.sport == "strength") {
            val back = inputs.aways.filter {
                it.sport == "strength" && it.days >= rule.strength.fromDays &&
                    one.day >= it.back && one.day < it.back.plusWeeks(rule.strength.weeks.toLong())
            }
            if (back.any { it.isLong(rule) }) {
                one.halfSets = true
            } else if (back.isNotEmpty() && !one.halfSets) {
                one.fewerSets = rule.strength.medium.fewerSets
            }
            return one
        }
        val stage = stages.filter { it.sport == one.sport && one.day >= it.start && one.day < it.until }.minByOrNull { it.percent } ?: return one
        if (stage.percent == 100.0 && stage.slower == 0.0) return one
        val new = shorter(one, stage.percent / 100)
        new.day = one.day
        new.part = one.part
        new.hard = one.hard && new.workout == one.workout
        new.note = one.note ?: "${stage.percent.shown()}% of the usual time after your break."
        if (stage.slower > 0 && one.sport == "run") new.slowerPercent = stage.slower
        if (stage.slower > 0 && one.sport == "bike" && !new.hard) {
            fun slower(percent: Double?) = percent?.let { (it * (1 - stage.slower / 100)).rounded(1) }
            for (part in new.steps.flatMap { it.inner }) {
                part.pct = slower(part.pct)
                part.fromPct = slower(part.fromPct)
                part.toPct = slower(part.toPct)
            }
        }
        return new
    }

    private fun shorter(one: Planned, share: Double): Planned {
        val minutes = one.minutes * share
        if (one.sport == "swim") {
            if (one.place == "open_water") return openWater(minutes, one.week)
            return swimItem(one.workout, minutes, one.week) ?: checkNotNull(swimItem("swim-repeats-100", minutes, one.week, shortest = true))
        }
        val level = if (one.hard) done[one.workout] ?: 0.0 else 0.0
        val more = if (one.hard) moved[one.workout] ?: 0.0 else 0.0
        val filled = fill(one.workout, minutes, level, share = if (one.hard) share else 1.0, moved = more) ?: return easy(one.sport, minutes, one.week)
        return Planned(one.day, one.week, one.part, one.sport, one.workout, filled.minutes, place = one.place, steps = filled.steps)
    }

    /** The level to restart from: the real training, but never more than the plan had (P42). */
    private fun restart(load: Load, detail: Map<String, Double>): Load {
        val runs = load.minutes.getValue("run")
        val ratio = if (runs > 0) min(1.0, detail.getValue("run") / runs) else 1.0
        val minutes = ENDURANCE.associateWith {
            min(load.minutes.getValue(it), max(detail.getValue(it), load.counts.getValue(it) * easyMinimum(it)))
        }
        return load.copy(
            minutes = load.minutes + minutes,
            longRide = min(load.longRide, max(detail.getValue("long_ride"), easyMinimum("bike"))),
            longRun = min(load.longRun, max(detail.getValue("long_run"), easyMinimum("run"))),
            runs = load.runs.mapValues { (_, one) -> min(one, max(one * ratio, easyMinimum("run"))) },
        )
    }

    /** The time that moved between the sports so far, never further from the milestones than allowed (P35). */
    private fun movedTime(week: Int, target: Map<String, Double>): Map<String, Double> {
        val most = rules.timeShift.values.maxPercentFromMilestones
        return target + ENDURANCE.associateWith { sport ->
            val moved = adjustments.filterKeys { it <= week }.values.flatten().filter { it.zone == "time" }
                .flatMap { it.detail }.filter { it.first == sport }.sumOf { it.second }
            val usual = target.getValue(sport)
            val limit = usual * most / 100
            usual + max(-limit, min(limit, moved))
        }
    }

    // --- The calendar ---

    /** The number of the week, counted back from the A race. */
    fun weekOf(day: LocalDate): Int = daysBetween(shape.week1, day).floorDiv(7) + 1

    private fun day(week: Int, name: String): LocalDate = shape.week1.plusDays((week - 1) * 7L + DAYS.indexOf(name))

    private fun phase(week: Int): String = when (rules.calendar.values.phases.all.first { (_, weeks) -> week <= weeks[1] }.first) {
        "base" -> "base"
        "peak", "taper" -> "peak"
        else -> "build"
    }

    /** Whether a test fits in this week (TEST-5). There is never a second test in the same week. */
    private fun isFree(week: Int, sport: String): Boolean {
        val gaps = rules.calendar.values.noTestWeeksBefore
        val all = races.toList() + listOfNotNull(aRace?.let { lastWeek to it })
        if (all.any { (raceWeek, race) -> raceWeek - week in 0..gaps[race.priority] }) return false
        if (sport == "swim" && week in rules.outdoors.values.openWaterWeeks) return false
        // The run test is on Tuesday, so the Sunday before has to be easy on the legs.
        val before = week - 1
        val isTiring = (before in races || before in rules.bricks.values || before in rules.workouts.values.longRide) && before !in recovery
        if (sport == "run" && isTiring) return false
        val first = if (inputs.after == null) max(1, weekOf(started)) else weekOf(started)
        return week in first..lastWeek && week !in recovery && week !in tests
    }

    /** Places the tests (TEST-4). A test too close to a race moves to a nearby week, or is left out. */
    private fun placeTests() {
        val values = rules.calendar.values
        var lastFtp = inputs.ftpTested
        var due = ENDURANCE.flatMap { sport -> values.testWeeks[sport].map { it to sport } }.sortedWith(compareBy({ it.first }, { it.second }))
        if (inputs.after != null && rules.afterRace != null) {
            (0 until 4).map { easier.firstNormal + it }.firstOrNull { isFree(it, "bike") }?.let { free ->
                tests = tests + (free to setOf("bike"))
                lastFtp = slotDay(free, "bike_hard")
                due = due.filter { (week, _) -> week > free }
            }
        }
        for ((week, sport) in due) {
            if (week < max(1, weekOf(started))) continue
            if (sport == "bike" && lastFtp != null && daysBetween(lastFtp, slotDay(week, "bike_hard")) < values.bikeTestMinWeeksSinceLast * 7) continue
            val free = listOf(0, 1, -1, 2, -2, 3).map { week + it }.firstOrNull { isFree(it, sport) }
            if (free == null) {
                notes += "Week $week: no $sport test, because a race or another test is too close."
                continue
            }
            tests = tests + (free to setOf(sport))
            if (sport == "bike") lastFtp = slotDay(free, "bike_hard")
        }
    }

    /** Moves the test to the next week that suits it, unless that is after the next test of this sport anyway. */
    private fun postponeTest(sport: String, week: Int) {
        val end = tests.filter { (one, sports) -> one > week && sport in sports }.keys.minOrNull() ?: lastWeek
        (week + 1 until end).firstOrNull { isFree(it, sport) }?.let { tests = tests + (it to setOf(sport)) }
    }

    // --- The weekly adjustment ---

    /** If several apply, the most cautious one. */
    private fun change(week: Int, sport: String, zone: String = "easy"): String? {
        val found = adjustments[week].orEmpty().filter { it.sport in listOf(sport, "all") && it.zone in listOf(zone, "all") }.mapTo(mutableSetOf()) { it.change }
        if (held("growth", sport, day(week, "monday"), days = 7) != null) found += "same"
        return listOf("less", "same", "more").firstOrNull { it in found }
    }

    /** Minutes, instead of what the plan has. A larger step still keeps to ADJ-1 and ADJ-2. */
    private fun stepped(week: Int, sport: String, before: Double, planned: Double, allowed: Double): Double = when (change(week, sport)) {
        "same" -> min(planned, before)
        "less" -> min(planned, floor(before * kept))
        "more" if planned > before -> max(planned, min(allowed, floor(before + (planned - before) * rules.extraStep.values.timesPlannedStep)))
        else -> planned
    }

    private val kept get() = 1 - rules.weeklyTable.values.cutPercent / 100

    private fun zone(name: String) = library.items.getValue(name).adjustedZone()

    /** Each hard workout continues from the level it had last, so that level is what repeats. */
    private fun adjustBlocks(week: Int) {
        for ((name, level) in returns.toList()) {
            when (change(week, name.substringBefore('-'), zone(name))) {
                "same", "less" -> returns[name] = min(level, done.getValue(name))
                "more" -> returns[name] = level + rules.extraStep.values.timesPlannedStep - 1
            }
        }
        if (change(week, "swim") in listOf("same", "less")) sustained = max(0, sustained - 1)
    }

    // --- How much ---

    private fun isNormal(week: Int) = week !in recovery && week !in races && week < firstTaper

    /** How many sessions the plan has reached (P14). */
    private fun due(week: Int): Map<String, Int> {
        if (isBetween(week)) return SPORTS.associateWith { max(each, inputs.before.sessions[it] ?: 0) }
        val counts = SPORTS.zip(rules.milestones.values.getValue(1).sessions).toMap(LinkedHashMap())
        for ((_, session) in rules.addingSessions.values.week.filterKeys { it <= week }) {
            val sport = session.substringBefore('_')
            counts[sport] = max(counts.getValue(sport), session.last().digitToInt())
        }
        if (week > rules.tests.values.thirdStrengthSessionUntilWeek) counts["strength"] = min(counts.getValue("strength"), 2)
        return counts.mapValues { max(each, it.value) }
    }

    /** Even steps between the milestones, over the normal weeks only (P13). Minutes, the longest ride and the longest run. */
    private fun milestone(week: Int): Triple<Map<String, Double>, Double, Double> {
        if (isBetween(week)) {
            val stays = SPORTS.associateWith { max(inputs.before.minutes[it] ?: 0.0, max(each, inputs.before.sessions[it] ?: 0) * easyMinimum(it)) }
            return Triple(stays, inputs.before.longest["bike"] ?: 0.0, inputs.before.longest["run"] ?: 0.0)
        }
        val goals = rules.milestones.values
        val before = goals.keys.filter { it <= max(week, 1) }.max()
        val after = goals.keys.filter { it >= week }.minOrNull() ?: before
        val steps = (before..after).filter { isNormal(it) || it == before || it == after || it == week }
        val share = if (steps.size > 1) steps.indexOf(week).also { check(it >= 0) }.toDouble() / (steps.size - 1) else 0.0
        fun between(low: Double, high: Double) = floor(low + (high - low) * share)
        val a = goals.getValue(before)
        val b = goals.getValue(after)
        return Triple(SPORTS.indices.associate { SPORTS[it] to between(a.minutes[it], b.minutes[it]) }, between(a.longRide, b.longRide), between(a.longRun, b.longRun))
    }

    private fun start(week: Int): Load {
        val last = inputs.before
        val (target, longRide, longRun) = milestone(week)
        val due = due(week)
        val counts = SPORTS.associateWithTo(LinkedHashMap()) { min(last.sessions[it] ?: 0, due.getValue(it)) }
        // A very short session counts as the shortest one that is ever planned (P13).
        val minutes = SPORTS.associateWithTo(LinkedHashMap()) { min(max(last.minutes[it] ?: 0.0, counts.getValue(it) * easyMinimum(it)), target.getValue(it)) }
        for (sport in SPORTS) {
            if (counts.getValue(sport) > 0 || each == 0) continue
            counts[sport] = each
            if (sport in ENDURANCE) {
                minutes[sport] = min(max(target.getValue(sport), easyMinimum(sport)), newSession(sport, 0.0))
                filled++
            }
        }
        val runs = max(last.sessions["run"] ?: 0, each)
        val longest = max(last.longest["run"] ?: 0.0, easyMinimum("run"))
        val other = if (runs > 1) ((last.minutes["run"] ?: 0.0) - longest) / (runs - 1) else longest
        // The longest run stays the long run when another one is added. It must not start again from the new, short
        // one.
        return Load(
            counts,
            minutes,
            min(longRide, max(last.longest["bike"] ?: 0.0, easyMinimum("bike"))),
            min(longRun, longest),
            if (runs > 0) mapOf("run_hard" to max(other, easyMinimum("run"))) else emptyMap(),
        )
    }

    /**
     * The level of a week: from the last normal week toward the milestones, never faster than allowed (ADJ-1, ADJ-2,
     * CAL-12, CAL-15).
     */
    private fun grow(week: Int, last: Load): Load {
        val step = rules.limits.values.sportIncrease
        val longest = rules.longestSessions.values
        val (usual, longRide, longRun) = milestone(week)
        val target = movedTime(week, usual)
        val due = due(week)
        val counts = SPORTS.associateWithTo(LinkedHashMap()) { min(last.counts.getValue(it), due.getValue(it)) }
        // A new session would be the largest step of all.
        val held = ENDURANCE.filter { change(week, it) in listOf("same", "less") }
        val base = SPORTS.zip(rules.milestones.values.getValue(1).sessions).toMap()
        // The workouts that the level starts with don't wait (P50).
        val waits = week - newest < newEvery
        var missing = SPORTS.filter {
            counts.getValue(it) < due.getValue(it) && it !in held && !(waits && (movedUp || counts.getValue(it) >= base.getValue(it)))
        }
        if (filled > 0) {
            filled--
            missing = emptyList()
        }
        // The workout that should have been there first. One that is never added has all its sessions from the start.
        val order = rules.addingSessions.values.week.values.map { it.substringBefore('_') }
        val added = missing.minWithOrNull(compareBy({ counts.getValue(it) >= base.getValue(it) }, { order.indexOf(it) }))
        val minutes = mutableMapOf("strength" to 0.0)
        val newRun = if (added == "run" && counts["run"] == 1) newSession("run", last.minutes.getValue("run")) else null
        for (sport in ENDURANCE) {
            val before = last.minutes.getValue(sport)
            val count = counts.getValue(sport)
            var allowed = before + max(step.orMinutesIfLarger, before * step.percent / 100)
            if (count == 0) allowed = 0.0
            if (sport == added) allowed += newSession(sport, if (count > 0) before / count else 0.0)
            minutes[sport] = stepped(week, sport, before, min(target.getValue(sport), floor(allowed)), floor(allowed))
        }
        if (added != null) {
            if (movedUp || counts.getValue(added) >= base.getValue(added)) newest = week
            counts[added] = counts.getValue(added) + 1
        }
        val rideStep = max(step.orMinutesIfLarger, last.longRide * step.percent / 100)
        val mostRide = min(floor(last.longRide + rideStep), longest.bikeMinutes)
        val mostRun = min(floor(nextRun(last.longRun)), longest.runMinutes)
        return Load(
            counts,
            minutes,
            stepped(week, "bike", last.longRide, min(longRide, mostRide), mostRide),
            stepped(week, "run", last.longRun, min(longRun, mostRun), mostRun),
            last.runs,
            last.easyRide,
            newRun,
        )
    }

    private fun newSession(sport: String, average: Double): Double {
        val rule = rules.limits.values.newSession
        return max(max(rule.minMinutes, easyMinimum(sport)), average * rule.percentOfAverage / 100)
    }

    /** The longest next run (ADJ-2). With a week, also what the review changed there. */
    private fun nextRun(before: Double, week: Int? = null): Double {
        val change = week?.let { change(it, "run") }
        if (change == "same" || change == "less") return before * (if (change == "less") kept else 1.0)
        val rule = rules.limits.values.runSessionIncrease
        // Plans are in whole minutes, so half the usual step must not round down to none.
        return before + max(1.0, min(rule.orMinutesIfSmaller, before * rule.percent / 100))
    }

    private fun easyMinimum(sport: String): Double {
        val least = rules.sessionLengths.values.easyMinMinutes
        return when (sport) {
            "run" -> least.run
            "bike" -> least.bike
            else -> 0.0
        }
    }

    /** The share of the last normal week. In weeks 36 to 39, the share of week 35. */
    private fun factor(week: Int): Double {
        rules.taper.values.percent[week]?.let { return it / 100 }
        if (week in recovery || week in races) return 1 - rules.recoveryWeek.values[phase(week)] / 100
        if (isRestart(week)) return rules.raceWeeks.values.values.first() / 100
        return 1.0
    }

    /** False for recovery, race and taper weeks, and the easier week after a race. True before the season. */
    private fun grows(week: Int) = isNormal(week) && !isRestart(week)

    fun grows(monday: LocalDate) = grows(weekOf(monday))

    /** Whether the calendar has a recovery week here, without those from a weekly review. */
    fun recovers(monday: LocalDate) = weekOf(monday).let { it in easier.afterRace || it in easier.scheduled }

    /** The week after a B race (P9, CAL-8). */
    private fun isRestart(week: Int) = races[week - 1]?.priority == "b"

    // --- One week ---

    /** Whether the longest ride and run are as long as they get. */
    private fun reached(load: Load): Boolean {
        val last = rules.milestones.values.let { it.getValue(it.keys.max()) }
        return load.longRide >= floor(last.longRide) && load.longRun >= floor(last.longRun)
    }

    private fun week(week: Int, load: Load, factor: Double) {
        if (week == lastWeek && aRace != null) raceWeek(aRace, load) else layOut(week, slots(week, load, factor))
    }

    /** Every session of the week by its slot in the layout. The days are chosen later. */
    private fun slots(week: Int, load: Load, factor: Double): MutableMap<String, Planned> {
        val due = tests[week].orEmpty()
        val slots = LinkedHashMap<String, Planned>()
        val full = factor == 1.0
        val runs = load.counts.getValue("run")
        val rides = load.counts.getValue("bike")

        // Runs. ADJ-2 can keep them shorter than the week aims for, and an easier week is a share of what was planned.
        var planned = load.minutes.getValue("run")
        if (!full && load.runs.isNotEmpty()) planned = min(planned, load.runs.values.sum())
        var total = floor(planned * factor)
        var longRun = if (runs > 1) floor(load.longRun * factor) else 0.0
        var others = runs - (if (longRun > 0) 1 else 0)
        longRun = makeRoom("run_hard", week, total, longRun, others)
        if (others > 0) {
            val (found, long) = runSlot(week, due, total, longRun, others, load, full)
            longRun = long
            val hard = within("run_hard", found)
            slots["run_hard"] = hard
            if (others > 1) {
                var rest = total - longRun - hard.minutes
                if (full) rest = min(rest, floor(nextRun(load.runs["run_3_easy"] ?: newSession("run", total / 3), week)))
                slots["run_3_easy"] = easy("run", max(rest, easyMinimum("run")), week)
            }
        }
        // Below 0 when the test alone takes more than the week had: then the shortest easy run stays.
        if (longRun != 0.0 && week !in races) slots["long_run"] = easy("run", longRun, week, isLong = true)
        if (full) load.runs = slots.filterValues { it.sport == "run" }.mapValues { it.value.minutes.toDouble() }

        // Rides
        total = floor(load.minutes.getValue("bike") * factor)
        var longRide = if (rides > 1) floor(load.longRide * factor) else 0.0
        others = rides - (if (longRide > 0) 1 else 0)
        longRide = makeRoom("bike_hard", week, total, longRide, others)
        if (others > 0) {
            val hard = within("bike_hard", rideSlot(week, due, total - longRide, others))
            slots["bike_hard"] = hard
            if (others > 1) {
                var rest = total - longRide - hard.minutes
                // The short test leaves time over. It must not make the easy ride jump (ADJ-1).
                if (hard.test) rest = min(rest, load.easyRide + rules.limits.values.sportIncrease.orMinutesIfLarger)
                val easy = easy("bike", max(rest, easyMinimum("bike")), week)
                slots["bike_3_easy"] = easy
                if (full) load.easyRide = easy.minutes.toDouble()
            }
        }
        if (longRide > 0) slots["long_ride_or_brick"] = longRide(week, min(longRide, limit("long_ride_or_brick", week)), full, slots)

        // Swims
        val count = load.counts.getValue("swim")
        for (number in 1..count) {
            val minutes = floor(load.minutes.getValue("swim") * factor / count)
            val name = "swim_$number"
            slots[name] = swim(name, week, min(minutes, limit(name, week)), "swim" in due && number == 1, full)
        }
        if (full) sustained += 1

        // The second week after an A race has half the sets (P56).
        val half = easier.afterRace.isNotEmpty() && week == weekOf(started) + 1
        strength(week, load.counts.getValue("strength"), full && !half, slots)
        return slots
    }

    /** The taper keeps its intensity (P8, P24), so the long session gives way to the short sharpening one. */
    private fun makeRoom(slot: String, week: Int, total: Double, long: Double, others: Int): Double {
        val name = scheduled(slot, week)
        // Between two seasons, the hard run needs more time than the long run leaves (P56).
        val isHardRun = slot == "run_hard" && isBetween(week)
        if (long == 0.0 || name == null || !name.endsWith("-sharpen") && !isHardRun || isHardRun && !runTested) return long
        val needed = checkNotNull(fill(name, 0.0, 0.0, shortest = true))
        val easy = if (others > 1) easyMinimum(slot.substringBefore('_')) else 0.0
        val left = min(long, total - needed.minutes - easy)
        return if (isBetween(week) && left < easyMinimum("run")) long else max(0.0, left)
    }

    /** The run, and the long run that is left beside it. */
    private fun runSlot(week: Int, due: Set<String>, total: Double, longRun: Double, others: Int, load: Load, full: Boolean): Pair<Planned, Double> {
        val easy = if (others > 1) easyMinimum("run") else 0.0
        val room = total - longRun - easy
        val before = load.runs["run_hard"] ?: 0.0
        var cap = if (before > 0 && full) floor(nextRun(before, week)) else room
        if (load.newRun != null && full) cap = floor(load.newRun)
        // As long as before the race, but shorter than the long run was.
        if (isBetween(week) && runTested) cap = room
        if ("run" in due) {
            val rule = rules.testRun.values
            val need = rule.warmupMinutes + rule.testMinutes + rule.cooldownMinutes
            // Between two seasons it takes its time from the long run, like the hard run (P56).
            val exempt = if (isBetween(week)) need <= total - easy - easyMinimum("run") else week in rules.tests.values.runLimitExemptWeeks
            val hasRun = week - max(0, weekOf(started)) >= 4 // The run test needs 4 weeks of running (TEST-2).
            if (hasRun && (exempt || need <= cap)) {
                runTested = true
                noTestSoonAfter(week, "run")
                return test("run", need, week) to min(longRun, total - need - easy)
            }
            notes += "Week $week: no run test, because ${need.shown()} minutes would be too big a step."
            if (isBetween(week) && hasRun) {
                // A week with a test has nothing hard, so it must not wait forever.
                tests = tests + (week to tests.getValue(week) - "run")
            } else {
                postponeTest("run", week)
            }
        }
        var name = scheduled("run_hard", week)
        if (name != null && !runTested) {
            notes += "Week $week: the run stays easy until there is a run test."
            name = null
        }
        val note = name?.let { whyEasy(it, week) }
        if (note != null) name = null
        if (name != null) {
            hard(name, min(room, cap), week)?.let { return it to longRun }
            notes += "Week $week: the run stays easy, because $name doesn't fit yet."
        }
        // Shared evenly, but a newer run may not grow faster than ADJ-2 allows, so this one takes the rest.
        var share = (total - longRun) / others
        if (others > 1 && full) {
            val newer = load.runs["run_3_easy"] ?: newSession("run", total / 3)
            share = max(share, total - longRun - floor(nextRun(newer, week)))
        }
        return easy("run", min(share, cap), week, drills = full).also { it.note = note } to longRun
    }

    private fun rideSlot(week: Int, due: Set<String>, room: Double, others: Int): Planned {
        if ("bike" in due) return test("bike", rampMinutes(rules), week)
        val name = scheduled("bike_hard", week)
        val note = name?.let { whyEasy(it, week) }
        if (name != null && note == null) {
            hard(name, min(room - (if (others > 1) easyMinimum("bike") else 0.0), limit("bike_hard", week)), week)?.let { return it }
            notes += "Week $week: the ride stays easy, because $name doesn't fit yet."
        }
        var minutes = room / others
        if (!isUsual && grows(week)) minutes = min(max(minutes, easyMinimum("bike")), limit("bike_hard", week))
        return easy("bike", minutes, week).also { it.note = note }
    }

    /** A test counts as a hard session (P11, P26), and the day before the bike test is easy. */
    private fun hasRoom(slot: String, week: Int): Boolean {
        val due = tests[week].orEmpty()
        if (due.isEmpty()) return true
        if (slot == "run_hard" && "bike" in due) return false
        val limits = rules.hardSessions.values.maxPerWeek
        val most = when {
            week < 9 -> limits.weeks1To8
            week < 13 -> limits.weeks9To12
            week < 17 -> limits.weeks13To16
            else -> limits.buildAndPeak
        }
        val slots = listOf("run_hard", "bike_hard", "long_ride").filter { week in rules.workouts.values[it] && it.substringBefore('_') !in due }
        return slot !in slots.drop(max(0, most - due.size))
    }

    private fun scheduled(slot: String, week: Int): String? {
        val schedule = rules.workouts.values[slot]
        if (!mayBeHard(week)) return null
        // Any B or C race week gets the sharpening of the taper (P24).
        if (week in races) return sharpening.getValue(slot)
        if (isBetween(week)) return checkNotNull(rules.afterRace).values.between[slot].takeIf { week !in recovery && tests[week].isNullOrEmpty() }
        if (week in recovery && week < firstTaper || isRestart(week) || !hasRoom(slot, week)) return null
        val name = schedule[week]
        if (name != null && name.endsWith("-sharpen") && week < firstTaper) {
            // This workout is written for a race that isn't there. The one of the week before continues.
            return schedule.getValue(schedule.filter { (one, other) -> one < week && !other.endsWith("-sharpen") }.keys.max())
        }
        return name
    }

    private fun longRide(week: Int, minutes: Double, full: Boolean, slots: MutableMap<String, Planned>): Planned {
        val values = rules.workouts.values
        val tempo = if (full && week in values.longRide) scheduled("long_ride", week) else null
        val note = tempo?.let { whyEasy(it, week) }
        if (tempo != null) hard(tempo, minutes, week)?.let { return outdoors(it, week, full) }
        val raceEffort = full && week >= values.raceEffortFromWeek && !isRestart(week) && !isBetween(week)
        var ride = if (raceEffort && mayBeHard(week)) hard("bike-race-effort", minutes, week, fill = true) else null
        // Its blocks don't fill the longest rides.
        if (ride != null && ride.minutes < floor(minutes) && goal.distance == "full") ride = null
        ride = ride ?: easy("bike", minutes, week, isLong = true)
        ride.hard = false
        ride.note = note
        outdoors(ride, week, full)
        val brick = library.items[rules.bricks.values[week].orEmpty()] ?: return ride
        if (isBetween(week) || !full) return ride
        val short = rules.shortBricks?.values?.let { rule -> rule[goal.distance]?.let { rule to it } }
        val easyRun = slots["run_3_easy"]
        if (short == null && easyRun == null) return ride
        val sunday = slotDay(week, "long_ride_or_brick")
        val legs = listOf("bike", "run")
        if (legs.any { held("hard", it, sunday) != null } || stages.any { it.sport in legs && sunday >= it.start && sunday < it.until }) return ride
        if (short != null) return shortBrick(week, ride, brick, slots, short.first.runKeeps, short.second)
        val runs = brick.parts.drop(1)
        val fixed = runs.dropLast(1).sumOf { it.minutes[0] }
        val (low, high) = runs.last().minutes
        val last = floor(min(max(checkNotNull(easyRun).minutes - fixed, low), high))
        // Together they would be too long. The ride and the run stay separate, so neither is lost.
        if (ride.minutes + fixed + last > limit("long_ride_or_brick", week)) return ride
        slots -= "run_3_easy"
        val steps = ride.steps.map { it.copy(sport = "bike") } + runs.mapIndexed { at, part ->
            PlannedStep(sport = "run", minutes = if (at == runs.lastIndex) last else part.minutes[0], zone = part.zone, rpe = part.rpe)
        }
        return Planned(day(week, "sunday"), week, "morning", "brick", brick.id, floor(ride.minutes + fixed + last).toInt(), place = ride.place, steps = steps)
    }

    /**
     * With two runs a week, a part of the shorter one moves behind the ride (P57). [keeps]: the shortest length for
     * that run.
     */
    private fun shortBrick(week: Int, ride: Planned, brick: LibraryWorkout, slots: MutableMap<String, Planned>, keeps: Double, lengths: List<Double>): Planned {
        // Intervals and tests keep their length, so then it comes from the other run.
        val shorter = listOf("run_hard", "long_run").filter { name -> slots[name]?.let { !it.hard && !it.test } == true }
            .minByOrNull { slots.getValue(it).minutes } ?: return ride
        val old = slots.getValue(shorter)
        val after = min(lengths[1], floor(old.minutes - keeps))
        if (after < lengths[0] || ride.minutes + after > limit("long_ride_or_brick", week)) return ride
        slots[shorter] = easy("run", old.minutes - after, week, isLong = old.workout == "run-long", drills = old.workout == "run-easy-drills").also { it.note = old.note }
        val run = brick.parts.last()
        val steps = ride.steps.map { it.copy(sport = "bike") } + PlannedStep(sport = "run", minutes = after, zone = run.zone, rpe = run.rpe)
        return Planned(day(week, "sunday"), week, "morning", "brick", brick.id, floor(ride.minutes + after).toInt(), place = ride.place, steps = steps)
    }

    /** Whether the ride is outdoors (BIKE-1, BIKE-4). */
    private fun outdoors(ride: Planned, week: Int, full: Boolean): Planned {
        if (full && week in rules.outdoors.values.outdoorLongRideWeeks && isOutdoorSeason(slotDay(week, "long_ride_or_brick"))) ride.place = "outdoor"
        return ride
    }

    private fun isOutdoorSeason(day: LocalDate): Boolean {
        if (goal.winter == null && !goal.south) return day in LocalDate.of(day.year, 3, 21)..LocalDate.of(day.year, 10, 31)
        if (goal.winter == false) return true
        val (first, last) = if (goal.south) rules.winter.values.south else rules.winter.values.north
        val month = day.monthValue
        return !(if (first <= last) month in first..last else month >= first || month <= last)
    }

    private fun strength(week: Int, count: Int, full: Boolean, slots: MutableMap<String, Planned>) {
        val both = rules.taper.values.strengthWholeBody[week]
        if (both != null) {
            slots["lower_body"] = lift(both.joinToString("+"), week, half = true)
        } else if (count == 1 && full) {
            // A single strength workout a week covers the whole body, so nothing waits for two weeks (STR-21). It has
            // half the sets already, so an easier week has only one of its parts.
            val pairs = rules.strengthDays.values.singleRotation
            slots["lower_body"] = lift(pairs[singles % pairs.size].joinToString("+"), week, half = true)
            singles += 1
        } else if (count == 1) {
            val rotation = rules.addingSessions.values.singleStrengthRotation
            slots["lower_body"] = lift(rotation[singles % rotation.size], week, half = true)
            singles += 1
        } else if (count > 1) {
            val pair = listOf("upper_a", "upper_b")
            slots["lower_body"] = lift("lower", week, !full)
            slots["upper_body"] = lift(pair[uppers % 2], week, !full)
            uppers += 1
            // Mondays stay free in recovery weeks (CAL-6).
            if (count > 2 && full) slots["upper_body_2"] = lift(pair[uppers % 2], week, half = false)
        }
    }

    private fun lift(name: String, week: Int, half: Boolean): Planned {
        val at = min(week, firstTaper - 1)
        var guide = milestone(at).first.getValue("strength") / max(1, due(at).getValue("strength"))
        if (each > 0) guide = max(guide, leastStrength)
        val parts = name.split("+")
        if (each > 0 && half && parts.all { it in inputs.strengthSets }) {
            return Planned(anyDay, week, "evening", "strength", name, lifting(parts, 0), halfSets = true)
        }
        val minutes = name.split("+").sumOf { inputs.strengthMinutes[it] ?: guide } / (if (half) 2 else 1)
        return Planned(anyDay, week, "evening", "strength", name, ceil(minutes).toInt(), halfSets = half)
    }

    private fun raceWeek(race: PlannedRace, last: Load) {
        val week = lastWeek
        val planned = HashMap<String, Int>()
        for ((name, session) in rules.raceWeek.values.days) {
            val day = day(week, name)
            if (day >= race.day.minusDays(1)) continue // Nothing is planned on the day before a race (CAL-13).
            val sport = session.workout.substringBefore('-')
            var minutes = session.minutes
            if (!isUsual) {
                // Never more sessions, or longer ones, than the last full week had.
                val count = last.counts.getValue(sport)
                if ((planned[sport] ?: 0) >= count) continue
                minutes = min(minutes, max(easyMinimum(sport), floor(last.minutes.getValue(sport) / count)))
            }
            planned[sport] = (planned[sport] ?: 0) + 1
            val one = if (sport == "swim") {
                swimItem(session.workout, minutes, week, shortest = !isUsual)
            } else {
                val hard = if (mayBeHard(week) && held("hard", sport, day) == null) hard(session.workout, minutes, week) else null
                (hard ?: easy(sport, minutes, week)).also { it.hard = hard != null && session.workout.endsWith("-sharpen") }
            }
            if (one != null) {
                one.day = day
                val kept = returning(one)
                val here = if (each > 0) inTime(kept, week) else kept
                if (here == null) notes += "$day: no time for ${kept.workout}, ${kept.minutes} minutes." else out += here
            }
        }
    }

    /**
     * The time limits also hold in the week of the race (CAL-3): use the other half of the day, or a shorter workout.
     */
    private fun inTime(one: Planned, week: Int): Planned? {
        val rooms = PARTS.associateWith { room(one.day, it, emptyList()) }
        PARTS.firstOrNull { rooms.getValue(it) >= one.minutes }?.let { return one.copy(part = it) }
        val part = PARTS.maxBy { rooms.getValue(it) }
        return fitted(one, rooms.getValue(part), week)?.copy(day = one.day, part = part)
    }

    // --- Days ---

    /** The most time its place in the layout has (CAL-3). */
    private fun limit(slot: String, week: Int): Double {
        val at = layout(week).days.indexOfFirst { slot in it.slots }
        return if (at < 0) 0.0 else max(time(at >= 5, "morning"), time(at >= 5, "evening"))
    }

    private fun time(weekend: Boolean, part: String) = inputs.available.getValue(weekend to part)

    private fun within(slot: String, one: Planned): Planned {
        val limit = limit(slot, one.week)
        return if (one.minutes > limit) easy(one.sport, limit, one.week) else one
    }

    private fun layOut(week: Int, slots: MutableMap<String, Planned>) {
        val layout = layout(week)
        val race = races[week]
        val water = rules.outdoors.values
        // The rest day stays free, also if it is on the weekend (CAL-21).
        val isRest = DAYS.indexOf(water.openWater.day) in Shape.restDays(layout) && "swim_2" in slots
        val (waterDay, replaces) = if (isRest) "sunday" to "swim_2" else water.openWater.day to water.openWater.replaces
        if (week in water.openWaterWeeks && race == null && week !in recovery) {
            slots.remove(replaces)?.let { pool ->
                slots["open_water"] = openWater(pool.minutes.toDouble(), week)
                if ("upper_body_2" in layout.days[DAYS.indexOf(waterDay)].slots) slots.remove("upper_body_2")?.let { slots[replaces] = it }
            }
        }
        for ((at, name) in DAYS.withIndex()) {
            val day = day(week, name)
            var sessions = layout.days[at].slots.mapNotNull { slots[it] }
            if (name == waterDay) sessions = sessions + listOfNotNull(slots["open_water"])
            if (race != null && (day == race.day || day == race.day.plusDays(1))) continue
            if (race != null && day > race.day) sessions = sessions.map { if (it.hard) easy(it.sport, it.minutes.toDouble(), week) else it }
            sessions.forEach { it.day = day }
            fit(day, sessions.map(::returning), race != null && day == race.day.minusDays(1))
        }
        val left = dropped
        dropped = mutableListOf()
        if (each > 0 && week !in easier.afterRace) findRoom(week, left)
    }

    /** Places the workouts of a day: mornings first, and never more than there is time for (CAL-3, CAL-11, CAL-13). */
    private fun fit(day: LocalDate, sessions: List<Planned>, morningOnly: Boolean) {
        val weekend = day.weekday >= 5
        val left = mutableMapOf("morning" to time(weekend, "morning"), "evening" to if (morningOnly) 0.0 else time(weekend, "evening"))
        val used = mutableSetOf<String>()
        for (one in sessions.sortedBy { SPORT_ORDER.getValue(it.sport) }) {
            // Use the other half of the day before putting two in a row.
            val part = listOf("morning", "evening").sortedBy { it in used }.firstOrNull { left.getValue(it) >= one.minutes }
            if (part == null) {
                if (each > 0) dropped += one else if (!morningOnly) notes += "$day: no time for ${one.workout}, ${one.minutes} minutes."
                continue
            }
            one.part = part
            left[part] = left.getValue(part) - one.minutes
            used += part
            out += one
        }
    }

    // --- One of each (P60) ---

    /** A workout without room on its day goes to another one, and no sport has two before each has one (CAL-27). */
    private fun findRoom(week: Int, dropped: List<Planned>) {
        val here = out.filter { it.week == week }.toMutableList()
        val strength = (here + dropped).count { it.sport == "strength" }
        val had = here.sports
        for (one in dropped.sortedWith(compareBy({ it.sport in had }, { SPORT_ORDER.getValue(it.sport) }, { it.day }))) {
            if (move(week, one, here)) continue
            if (one.sport !in here.sports && one.sport != "brick" && makeWay(week, one, here)) continue
            notes += "${one.day}: no time for ${one.workout}, ${one.minutes} minutes."
        }
        val left = here.filter { it.sport == "strength" }
        if (strength > 1 && left.size == 1 && "+" !in left[0].workout && week !in recovery) widen(week, left[0])
        val found = here.sports
        waited = waited.mapValues { (sport, count) -> if (sport in found) 0 else count + 1 }
    }

    /**
     * Moves a workout to the day of the week that suits it best. A hard one needs a day that breaks no rule (CAL-7).
     */
    private fun move(week: Int, one: Planned, here: MutableList<Planned>): Boolean {
        val places = trainingDays(week).flatMap { day -> PARTS.map { day to it } }
            .filter { (day, part) -> room(day, part, here) >= one.minutes && here.none { it.day == day && it.shares(one) } }
            .map { it to clashes(one, it.first, here) }
            .filter { (_, clashes) -> !(one.hard || one.test) || clashes == 0 }
        val (day, part) = places.minWithOrNull(
            compareBy({ it.second }, { (place) -> here.count { it.day == place.first } }, { it.first.second == "evening" }, { it.first.first }),
        )?.first ?: return false
        one.day = day
        one.part = part
        out += one
        here += one
        return true
    }

    /**
     * Makes room for a sport the week would not have at all: shorter, instead of the second workout of another sport,
     * or in turn with one.
     */
    private fun makeWay(week: Int, one: Planned, here: MutableList<Planned>): Boolean {
        val days = trainingDays(week)
        val rooms = days.flatMap { day -> PARTS.map { Triple(room(day, it, here), day, it) } }
        for ((room, day, part) in rooms.sortedWith(compareBy({ -it.first }, { it.second }, { it.third }))) {
            if (take(fitted(one, room, week), day, part, here)) return true
        }
        val counts = SPORTS.associateWith { sport -> here.count { sport in listOf(it).sports } }
        for (inTurn in listOf(false, true)) {
            val instead = here.filter {
                it.sport in SPORTS && !it.test && it.day in days &&
                    if (inTurn) waited.getValue(one.sport) > waited.getValue(it.sport) else counts.getValue(it.sport) > 1
            }
            for (other in instead.sortedWith(compareBy({ it.hard }, { it.workout.endsWith("-long") }, { it.minutes }, { it.day }))) {
                val rest = here.filter { it !== other }
                val new = fitted(one, room(other.day, other.part, rest), week) ?: continue
                if (rest.any { it.day == other.day && it.shares(new) }) continue
                here.removeAll { it === other }
                out.removeAll { it === other }
                notes += "${other.day}: ${one.sport} instead of ${other.workout}, so the week has each sport."
                return take(new, other.day, other.part, here)
            }
        }
        return false
    }

    private fun take(one: Planned?, day: LocalDate, part: String, here: MutableList<Planned>): Boolean {
        if (one == null || here.any { it.day == day && it.shares(one) }) return false
        one.day = day
        one.part = part
        out += one
        here += one
        return true
    }

    /**
     * A workout of the same sport in this time, easy if it has to be shorter. Null if its shortest workout is longer.
     */
    private fun fitted(one: Planned, room: Double, week: Int): Planned? {
        if (one.minutes <= room && !one.hard && !one.test) return one.copy()
        if (one.sport != "strength") return easy(one.sport, min(one.minutes.toDouble(), room), week).takeIf { it.minutes <= room }
        return lifted(one.workout.split("+"), room, week)
    }

    /** A strength workout with fewer and fewer sets, then with only one part of the body, in turn. */
    private fun lifted(parts: List<String>, room: Double, week: Int): Planned? {
        val sets = inputs.strengthSets
        if (!parts.all { it in sets }) {
            // Without any exercises there is only a guide value.
            if (room < leastStrength / 2) return null
            return Planned(anyDay, week, "evening", "strength", parts.joinToString("+"), floor(room).toInt(), halfSets = true)
        }
        for (some in listOf(parts, listOf(parts[week.mod(parts.size)]))) {
            val most = some.flatMap { sets.getValue(it) }.maxOfOrNull { halved(it) } ?: 0
            for (fewer in 0 until max(1, most - checkNotNull(rules.oneOfEach).values.leastSets + 1)) {
                val minutes = lifting(some, fewer)
                if (minutes > room) continue
                return Planned(anyDay, week, "evening", "strength", some.joinToString("+"), minutes, halfSets = true, fewerSets = fewer)
            }
        }
        return null
    }

    /** The minutes of half the sets, minus this many (STR-17). */
    private fun lifting(parts: List<String>, fewer: Int): Int {
        val least = checkNotNull(rules.oneOfEach).values.leastSets
        val sets = parts.flatMap { inputs.strengthSets.getValue(it) }.map { max(least, halved(it) - fewer) }
        return if (sets.isEmpty()) 0 else ceil(sets.sum() * 0.5 + (sets.sum() - 1) * 2 + sets.size - 1).toInt()
    }

    /** If only one strength workout is left, it covers the whole body (STR-21). */
    private fun widen(week: Int, one: Planned) {
        val pairs = rules.strengthDays.values.singleRotation
        val new = lift(pairs[singles % pairs.size].joinToString("+"), week, half = true)
        val fits = fitted(new, room(one.day, one.part, out.filter { it.week == week && it !== one }), week) ?: return
        singles++
        val at = out.indexOfFirst { it === one }
        out[at] = one.copy(workout = fits.workout, minutes = fits.minutes, halfSets = true, fewerSets = fits.fewerSets)
    }

    private fun trainingDays(week: Int): List<LocalDate> {
        val rest = Shape.restDays(layout(week))
        val race = races[week]
        return DAYS.indices.filter { it !in rest }.map { day(week, DAYS[it]) }.filter { race == null || daysBetween(race.day, it) !in -1..1 }
    }

    private fun room(day: LocalDate, part: String, here: List<Planned>) =
        time(day.weekday >= 5, part) - here.filter { it.day == day && it.part == part }.sumOf { it.minutes }

    /** How many rules of CAL-7 this day would break. */
    private fun clashes(one: Planned, day: LocalDate, here: List<Planned>): Int {
        fun near(gap: Int) = here.filter { daysBetween(day, it.day) == gap }
        fun Planned.isBigRun() = sport == "run" && (hard || test || workout == "run-long")
        fun Planned.isHard() = hard || test
        val legs = one.sport == "strength" && "lower" in one.workout
        val (before, same, after) = listOf(near(-1), near(0), near(1))
        return listOf(
            (one.sport == "run" || legs || one.isHard()) && after.any { it.isBigRun() },
            (legs || one.isHard()) && after.any { it.isHard() && it.sport in listOf("bike", "run") },
            one.isHard() && (before + same).any { it.isHard() },
            one.isHard() && before.any { it.sport == "strength" && "lower" in it.workout },
            one.isBigRun() && before.any { it.sport in listOf("run", "brick") },
        ).count { it }
    }

    // --- Workouts ---

    private fun test(sport: String, minutes: Double, week: Int): Planned {
        val name = mapOf("bike" to "bike-test-ramp", "run" to "run-test-30", "swim" to "swim-test").getValue(sport)
        return Planned(anyDay, week, "morning", sport, name, ceil(minutes).toInt(), test = true)
    }

    /** The first easy workout that fits this length. */
    private fun easy(sport: String, minutes: Double, week: Int, isLong: Boolean = false, drills: Boolean = false): Planned {
        if (sport == "swim") return swim("swim_1", week, minutes, isTest = false, full = false)
        val names = (if (sport == "bike") listOf("bike-endurance", "bike-recovery") else listOf("run-easy")).toMutableList()
        if (isLong) names.add(0, "$sport-long")
        // Before the first stage of the library there are no drills to do.
        if (drills && week >= firstRunDrills) names.add(0, "run-easy-drills")
        // If the time is shorter than the shortest workout, that one is used.
        val (name, filled) = names.firstNotNullOfOrNull { name -> fill(name, minutes, 0.0)?.let { name to it } }
            ?: (names.last() to checkNotNull(fill(names.last(), minutes, 0.0, shortest = true)))
        return Planned(anyDay, week, "morning", sport, name, filled.minutes, steps = filled.steps)
    }

    /**
     * A hard workout at the level it has reached, or shorter if the time is short (P21). With `fill`, the blocks take
     * up the whole ride.
     */
    private fun hard(name: String, room: Double, week: Int, fill: Boolean = false): Planned? {
        val sport = name.substringBefore('-')
        if ((week != lastWeek || aRace == null) && held("hard", sport, dayOf(name, week)) != null) return null
        if (sport == "bike" && !fill) followFtp(name, week)
        val more = moved[name] ?: 0.0
        val start = returns[name] ?: 0.0
        val levels = if (fill) (0 until 60).map { it.toDouble() } else listOf(start) + (floor(start).toInt() downTo 0).map { it.toDouble() }
        val share = if (change(week, sport, zone(name)) == "less") kept else 1.0
        var best: Pair<Double, Filled>? = null
        for (level in levels) {
            val filled = fill(name, room, level, share = share, moved = more)
            if (filled == null) {
                if (fill) break
                continue
            }
            best = level to filled
            if (!fill || filled.minutes >= floor(room)) break
        }
        val (level, filled) = best ?: return null
        done[name] = level
        // The level only grows while the weeks do.
        returns[name] = if (isBetween(week)) level else level + 1
        return Planned(anyDay, week, "morning", sport, name, filled.minutes, hard = true, steps = filled.steps)
    }

    /** An FTP increase, or the end of a break from the bike. */
    private class FtpEvent(val day: LocalDate, val rise: FtpRise? = null, val away: Away? = null)

    /**
     * After an increase, the ride restarts near the last watts that were finished in its zone, but not below that zone
     * (FTP-4, FTP-5). If that is still too large a step, the blocks get shorter.
     */
    private fun followFtp(name: String, week: Int) {
        val rule = rules.ftpSteps.values
        val day = dayOf(name, week)
        val events = inputs.rises.map { FtpEvent(it.day, rise = it) } + inputs.aways.filter { it.sport == "bike" }.map { FtpEvent(it.back, away = it) }
        val due = events.sortedWith(compareBy({ it.day }, { it.away != null })).filter { it.day <= day }.drop(risen[name] ?: 0)
        risen[name] = (risen[name] ?: 0) + due.size
        // A workout that hasn't been done yet starts at its lowest level anyway.
        if (name !in returns) return
        val work = library.items.getValue(name).steps.flatMap { it.inner }.firstOrNull { it.type == "steady" && it.role == "work" } ?: return
        val low = checkNotNull(work.minutes)[0]
        val least = checkNotNull(work.pct)[0]
        for (event in due) {
            val level = returns.getValue(name)
            val filled = checkNotNull(fill(name, ALL_DAY, level, moved = moved[name] ?: 0.0))
            val block = filled.steps.flatMap { it.inner }.first { it.role == "work" }
            val planned = checkNotNull(block.pct)
            val edge = zoneEdge(planned)
            if (event.rise == null) {
                // Lower targets after a break, which then grow again in normal steps (P42). The saved FTP stays.
                val less = checkNotNull(event.away).slower(rules.breaks.values)
                if (less > 0) moved[name] = (moved[name] ?: 0.0) + max(edge, floor(planned * (1 - less / 100))) - planned
                continue
            }
            val last = event.rise.finished.firstOrNull { (old, _) -> zoneEdge(old) == edge }?.second ?: (planned * event.rise.ratio)
            val target = max(edge, min(planned, floor(last)))
            if (target > last * (1 + rule.aboveLastWattsPercent / 100)) {
                // In half minutes, so that the next step is a whole one again.
                val shorter = floor(checkNotNull(block.minutes) * (1 - rule.shorterPercent / 100) * 2) / 2
                returns[name] = min(level, (shorter - low) / rules.progression.values.blockMinutes)
                moved[name] = target - least
            } else {
                moved[name] = (moved[name] ?: 0.0) + target - planned
            }
        }
    }

    /** The lowest whole % of FTP in the zone of this target. */
    private fun zoneEdge(percent: Double): Double = rules.zonesBike.values.ends.filter { (_, top) -> top < percent }.maxOfOrNull { (_, top) -> top + 1 } ?: 0.0

    // --- Swims ---

    private fun swim(slot: String, week: Int, minutes: Double, isTest: Boolean, full: Boolean): Planned {
        if (isTest) return test("swim", minutes, week)
        val schedule = rules.workouts.values[slot]
        var note: String? = null
        val reached = if (isBetween(week)) 1 else week
        val name = schedule.getValue(schedule.keys.filter { it <= reached }.maxOrNull() ?: schedule.keys.min())
        // Outside normal weeks, the easy repeats replace it. They suit recovery and taper.
        val names = if (full) listOf(name, "swim-technique", "swim-repeats-100") else listOf("swim-repeats-100")
        val reason = held("hard", "swim", slotDay(week, slot))
        for (one in names) {
            val planned = swimItem(one, minutes, week) ?: continue
            if (planned.hard && reason != null) {
                note = "Easy instead of hard, because of $reason."
                continue
            }
            if (planned.hard && !mayBeHard(week)) continue
            planned.note = note
            return planned
        }
        return checkNotNull(swimItem(names.last(), minutes, week, shortest = true))
    }

    companion object {
        fun comingARace(races: List<PlannedRace>, today: LocalDate): PlannedRace =
            // A season ends with its A race. A later one belongs to the next season (CAL-16).
            races.filter { it.priority == "a" && it.day >= today }.minByOrNull { it.day } ?: throw CannotPlan("Enter your A race.")
    }
}
