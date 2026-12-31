package app.opeka.core.planning

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/*
 * The monthly review: where the season is going (REV-6, REV-10 to REV-14, P47), like the server's monthly.py. It needs
 * no answer and changes nothing. It is made after each planned recovery week, once the weekly review of that week
 * exists, and after the A race. The app adds the load of each sport itself, from the same logs and plan as its charts.
 */

@Serializable
data class FactOut(val name: String, val value: String)

@Serializable
data class SectionOut(val title: String, val facts: List<FactOut> = emptyList(), val notes: List<NoteOut> = emptyList())

/** One value now, and what it was earlier. */
@Serializable
data class MetricOut(
    val name: String,
    /** Null if only the change is known, because workouts are compared with similar ones. */
    val value: String? = null,
    /** `watts`, `ratio`, `pace`, `score`, `percent` or `time`. */
    val kind: String,
    /** For example "4 weeks ago" and "200 W, now 2.5% better", or that there is too little history. */
    val compared: List<FactOut> = emptyList(),
    /**
     * The trend: the last day of each normal week and the value, oldest first. A percentage is relative to the start of
     * the season.
     */
    val points: List<JsonArray> = emptyList(),
)

/** [planned] and [done] are numbers of sessions. A brick is one of each sport. */
@Serializable
data class SportTimeOut(val sport: String, val planned: Int, val done: Int, val plannedS: Long, val doneS: Long)

/**
 * One period of training (REV-11). Every week counts here, also the easy ones. [end] is the first day after it. [text]:
 * which sport falls short the most.
 */
@Serializable
data class WindowOut(val weeks: Int, val first: String, val end: String, val sports: List<SportTimeOut>, val text: String? = null)

/** The race estimate beside the goal (REV-12). */
@Serializable
data class OutlookOut(val text: List<String>, val metrics: List<MetricOut>, val goalS: Long? = null)

@Serializable
data class Month(
    /** Completed time in % of the planned time. Null if nothing was planned. */
    val donePercent: Long? = null,
    val sections: List<SectionOut> = emptyList(),
    /** The Monday it was made for. */
    val until: String? = null,
    val findings: List<FactOut> = emptyList(),
    val metrics: List<MetricOut> = emptyList(),
    val training: List<WindowOut> = emptyList(),
    val race: OutlookOut? = null,
    val patterns: List<SectionOut> = emptyList(),
    /** How the training time limits the plan (CAL-30). */
    val timeNote: String? = null,
)

/** [month]: the one it ended in, for example 2027-01. */
data class MonthOut(val month: String, val content: Month)

/** Weeks from one recovery week to the next (CAL-6). Workouts are compared in blocks of this length. */
private const val BLOCK = 4

/** How many weeks the trend covers (REV-10). */
private const val TREND = 52

/** Rides this long are checked for fueling (FUEL-1). */
private const val LONG_S = 90 * 60
private const val TOO_LITTLE = "Too little history"
private const val NO_REASON = "no reason given"
private const val SAME = "the same"
private const val SEASON_START = "Season start"
private val CHANGES = linkedMapOf(
    "more" to ("increase" to "increases"), "same" to ("hold" to "holds"), "less" to ("reduction" to "reductions"),
    "recovery" to ("extra recovery week" to "extra recovery weeks"), "restart" to ("restart" to "restarts"),
)

internal class MonthKeeper(private val book: Book) {
    fun update(today: LocalDate) {
        val current = book.current ?: return
        seasonBefore(current)?.let {
            try {
                update(it, today, isOver = true)
            } catch (_: Missing) {
                // Without its race, there is no such season any more.
            }
        }
        update(current, today)
    }

    /**
     * The last plan for the A race before this season. The next season starts on the Monday after the race, when the
     * review of the race week is still to be made.
     */
    private fun seasonBefore(current: PlanVersion) = book.state.plans.lastOrNull { it.end < current.started }?.takeIf { it.inputs.goal.kind == "race" }

    /** If the season [isOver], only the review of its race week can still be missing or change. */
    private fun update(current: PlanVersion, today: LocalDate, isOver: Boolean = false) {
        val library = book.library(current.library)
        val rules = library.rules.rules
        val (started, race) = current.started to current.end
        fun inputsOf(day: LocalDate) = book.inputs(minOf(day, race), rules, started, current.inputs.goal.carried, Follows.of(current))
        val ends = if (isOver) sequenceOf(race.with(TemporalAdjusters.next(DayOfWeek.MONDAY))) else generateSequence(started.plusWeeks(1)) { it.plusWeeks(1) }
        var weeks: Planner? = null
        val made = book.state.months.keys.map(LocalDate::parse).toMutableList()
        for (end in ends.takeWhile { it <= today }) {
            val monday = end.minusWeeks(1)
            val known = weeks ?: Planner(library, inputsOf(today)).also { weeks = it }
            if (!known.recovers(monday) && !(race >= monday && race < end)) continue
            val saved = book.state.months[end.toString()]
            // The A race moved, and the recovery weeks with it. The review of this block already exists.
            if (saved == null && made.any { abs(daysBetween(it, end)) < BLOCK * 7 / 2.0 }) continue
            if (saved != null && today >= end.plusDays(rules.monthlyReview.values.followsLateLogsDays.toLong())) continue
            val inputs = inputsOf(end)
            val progress = Progress(book, rules, inputs, end, Planner(library, inputs))
            val content = MonthMaker(book, progress, Judge(library, progress.planned), end, race).make()
            if (saved == null) made += end
            if (saved != content) book.state = book.state.copy(months = book.state.months + (end.toString() to content))
        }
    }
}

private class MonthMaker(private val book: Book, private val progress: Progress, judge: Judge, private val end: LocalDate, private val race: LocalDate) {
    private val records = book.records
    private val rules = progress.rules
    private val first = maxOf(end.minusWeeks(BLOCK.toLong()), progress.started)
    private val windows = windows()
    private val short get() = windows.first
    private val long get() = windows.second

    /** The reviews, newest first. */
    private val normal = progress.normalWeeks(TREND)
    private val sessions = records.logged(end.minusWeeks(TREND.toLong()), end).mapNotNull { judge.judge(it) }

    /** How much each metric improved in %, and since when: the longest comparison there is. */
    private val changes = LinkedHashMap<String, Pair<Double, String>>()

    /** The weeks chosen in Settings, or the values of P47. */
    private fun windows(): Pair<Int, Int> {
        val rule = rules.monthlyReview.values
        fun chosen(name: String, usual: Int) = records.history(name, end).lastOrNull()?.value?.takeIf { it != 0.0 }?.toInt() ?: usual
        val (short, long) = chosen("review_weeks_short", rule.shortWeeks) to chosen("review_weeks_long", rule.longWeeks)
        return if (short in 1..<long && long <= TREND) short to long else rule.shortWeeks to rule.longWeeks
    }

    fun make(): Month {
        val metrics = performance()
        return Month(
            donePercent = progress.donePercent(first, end)?.whole(),
            sections = listOf(SectionOut("Body and recovery", body()), SectionOut("Food on long workouts", fuel())).filter { it.facts.isNotEmpty() },
            until = end.toString(), findings = findings(), metrics = metrics, training = training(), race = outlook(),
            patterns = listOf(
                SectionOut("Changes to the plan, $long weeks", adjusted()),
                SectionOut("Why sessions went differently, $long weeks", reasons()),
                SectionOut("Pain, illness and breaks, $long weeks", notes = health()),
                SectionOut("Your notes, $short weeks", notes = notes()),
            ).filter { it.facts.isNotEmpty() || it.notes.isNotEmpty() },
            timeNote = LevelPath.timeNote(rules, progress.inputs.goal, progress.inputs.available),
        )
    }

    private fun since(weeks: Int) = maxOf(end.minusWeeks(weeks.toLong()), progress.started)

    // --- The opening (REV-6) ---

    private fun findings(): List<FactOut> {
        val found = mutableListOf<FactOut>()
        val flat = rules.stall.values.flatBelowPercent
        // FTP already covers the part of W/kg that isn't body weight.
        val changes = changes.filterKeys { it != "W/kg" }
        fun moved(name: String): String {
            val (change, since) = changes.getValue(name)
            val better = better(change)
            return "$name, $better ${if (better == SAME) "as" else "than"} $since"
        }
        changes.entries.maxByOrNull { it.value.first }?.takeIf { it.value.first >= flat }?.let { found += FactOut("Biggest gain", moved(it.key)) }
        changes.entries.minByOrNull { it.value.first }?.takeIf { it.value.first < flat }?.let { found += FactOut("Lagging", moved(it.key)) }
        val (cut, unusual) = why()
        val all = LinkedHashMap(cut).apply { unusual.forEach { (reason, count) -> merge(reason, count, Int::plus) } }
        // One occurrence is no pattern.
        all.mostCommon().firstOrNull { (reason, count) -> count > 1 && reason != NO_REASON }?.let { (reason, count) ->
            found += FactOut("Most frequent obstacle", "${reason.capital()}, in $count sessions of the last $long weeks")
        }
        return found
    }

    private fun Map<String, Int>.mostCommon() = toList().sortedByDescending { it.second }

    // --- Performance (REV-10) ---

    /** Normal weeks only: a recovery week makes everything look worse than it is. */
    private fun performance(): List<MetricOut> {
        if (normal.isEmpty()) return emptyList()
        val scores = progress.scores()
        val units = TextUnits.of(records)
        fun pace(name: String, change: (Double) -> Double): (LocalDate) -> Double? = stat(name).let { on -> { day -> on(day)?.let(change) } }
        return listOfNotNull(
            metric("FTP", "watts", stat(FTP)),
            metric("W/kg", "ratio", ::perKg),
            metric("Run threshold pace", "pace", pace(RUN_THRESHOLD, units.runPace), units.perLong),
            metric("Easy run pace", "pace", pace(EASY_PACE, units.runPace), units.perLong),
            similar("Heart rate at a similar run pace", progress::runHr),
            metric("Swim threshold pace", "pace", pace(SWIM_THRESHOLD, units.swimPace), units.perShort),
            similar("Swim speed at a similar effort", progress::swimSpeed),
            metric("Strength score", "score", { scores.scoreBefore(it.plusDays(1)) }),
        )
    }

    private fun stat(name: String): (LocalDate) -> Double? {
        val entered = records.history(name, end)
        return { day -> entered.lastOrNull { it.localDate <= day.toString() }?.value }
    }

    /** Watts per kg on a day, with the average weight (WT-7). */
    private fun perKg(day: LocalDate): Double? {
        val weight = progress.averageWeight(day.plusDays(1)) ?: return null
        return stat(FTP)(day)?.takeIf { it != 0.0 }?.let { it / weight }
    }

    /** What to compare with: a name, and the Monday of the newest normal week that is at least that old. */
    private fun references(): List<Pair<String, LocalDate>> = listOf(short, long).map { weeks ->
        // The weeks before the plan had no recovery weeks to leave out.
        val wanted = normal.first().minusWeeks(weeks.toLong())
        "$weeks weeks ago" to (normal.firstOrNull { it <= wanted } ?: wanted)
    }

    private fun show(kind: String, value: Double) = when (kind) {
        "watts" -> "${value.short()} W"
        "ratio" -> value.fixed(2)
        "pace" -> clockText(value)
        else -> value.fixed(0)
    }

    private fun point(day: LocalDate, value: Double) = JsonArray(listOf(JsonPrimitive(day.toString()), JsonPrimitive(value)))

    /** A metric that is known on every day. */
    private fun metric(name: String, kind: String, on: (LocalDate) -> Double?, unit: String = ""): MetricOut? {
        fun lastDay(monday: LocalDate) = monday.plusDays(6)
        val current = on(lastDay(normal.first())) ?: return null
        val atStart = on(progress.started.minusDays(1))?.takeIf { it != 0.0 } ?: on(lastDay(normal.last()))
        val compared = (references().map { (since, week) -> since to on(lastDay(week)) } + (SEASON_START to atStart)).map { (since, old) ->
            if (old == null) return@map FactOut(since, TOO_LITTLE)
            val change = 100 * ((if (kind == "pace") old / current else current / old) - 1)
            if (since != SEASON_START) changes[name] = change to since
            FactOut(since, "${show(kind, old)}$unit, now ${better(change)}")
        }
        val points = (TREND downTo 1).map { end.minusWeeks(it.toLong()) }.filter { progress.weeks.grows(it) }
            .mapNotNull { monday -> on(lastDay(monday))?.let { point(lastDay(monday), it.rounded(3)) } }
        return MetricOut(name, "${show(kind, current)}$unit", kind, compared, points)
    }

    /** A metric that compares workouts: those of the last block with those of an earlier one. */
    private fun similar(name: String, change: (List<Rated>, List<Rated>) -> Double?): MetricOut? {
        /** The normal weeks of one block, up to the week [newest]. */
        fun block(newest: LocalDate) = sessions.filter { one ->
            one.day.monday.let { it >= newest.minusWeeks(BLOCK - 1L) && it <= newest && progress.weeks.grows(it) }
        }

        val newest = normal.first()
        val now = block(newest)
        val start = progress.started.plusWeeks(BLOCK - 1L)
        val references = references() + (SEASON_START to start.takeIf { it <= newest.minusWeeks(BLOCK.toLong()) })
        val compared = references.map { (since, week) ->
            val found = week?.let { change(now, block(it)) } ?: return@map FactOut(since, TOO_LITTLE)
            if (since != SEASON_START) changes[name] = found to since
            FactOut(since, "Now ${better(found)}")
        }
        if (compared.all { it.value == TOO_LITTLE }) return if (now.isEmpty()) null else MetricOut(name, kind = "percent", compared = compared)
        val firstBlock = block(start)
        val points = generateSequence(newest) { it.minusWeeks(BLOCK.toLong()) }.takeWhile { it > start }
            .mapNotNull { week -> change(block(week), firstBlock)?.let { point(week.plusDays(6), it.rounded(1)) } }.toList().asReversed()
        return MetricOut(name, null, "percent", compared, if (points.isEmpty()) points else listOf(point(start.plusDays(6), 0.0)) + points)
    }

    // --- Training (REV-11) ---

    /** The longer period only appears once it covers more than the shorter one. */
    private fun training(): List<WindowOut> =
        listOfNotNull(window(short, since(short)), if (since(long) < since(short)) window(long, since(long)) else null)

    private fun window(weeks: Int, first: LocalDate): WindowOut {
        val due = progress.due(first, end).map { (row, _) ->
            if (row.sport == "brick") listOf("bike", "run").associateWith { row.minutesOf(it) } else mapOf(row.sport to row.minutes.toDouble())
        }
        val done = records.logged(first, end).groupBy({ it.plain }, { it.seconds })
        val sports = SPORTS.mapNotNull { sport ->
            val planned = due.mapNotNull { it[sport] }
            val mine = done[sport].orEmpty()
            if (planned.isEmpty() && mine.isEmpty()) return@mapNotNull null
            SportTimeOut(sport, planned.size, mine.size, (60 * planned.sum()).whole(), mine.sum().whole())
        }
        val behind = sports.maxByOrNull { it.planned - it.done }?.takeIf { it.done < it.planned }
        val text = behind?.let {
            "${it.sport.capital()} falls short the most: ${count(it.planned - it.done, "fewer session", "fewer sessions")} than planned."
        }
        return WindowOut(weeks, first.toString(), end.toString(), sports, text)
    }

    // --- Race outlook (REV-12) ---

    private fun outlook(): OutlookOut? {
        val last = minOf(end.minusDays(1), race)
        val estimator = Estimator(rules, records)
        val known = HashMap<LocalDate, Estimate>()
        fun on(day: LocalDate) = known.getOrPut(day) { estimator.estimate(day, emptyMap()) }
        val current = on(last)
        val total = current.total ?: return null
        val references = listOf(short, long).map { "$it weeks ago" to last.minusWeeks(it.toLong()) }

        fun compared(value: (LocalDate) -> Double?, show: (LocalDate) -> String): List<FactOut> {
            val mine = value(last)
            return (references + (SEASON_START to progress.started)).map { (since, day) ->
                val old = value(day)
                FactOut(since, if (old == null || mine == null) TOO_LITTLE else "${show(day)}, now ${faster(old - mine)}")
            }
        }

        val expected = { day: LocalDate -> on(day).total?.expectedS?.toDouble() }
        val span = { day: LocalDate -> on(day).total?.let { "${clockText(it.expectedS.toDouble())} to ${clockText(it.poorS.toDouble())}" }.orEmpty() }
        val points = normal.asReversed().map { minOf(it.plusDays(6), last) }.mapNotNull { day -> expected(day)?.let { point(day, it) } }
        val finish = MetricOut("Finish time", span(last), "time", compared(expected, span), points)
        val targets = ENDURANCE.mapNotNull { sport ->
            val target = stat("target_${sport}_s")
            target(last)?.let { now -> MetricOut("${sport.capital()} target", clockText(now), "time", compared(target) { clockText(target(it) ?: 0.0) }) }
        }
        val text = mutableListOf<String>()
        val goal = stat("goal_time_s")(last)
        if (goal != null) {
            text += "Your goal is ${clockText(goal)}. The estimate is ${apart(total.expectedS - goal)}."
            val parts = (ENDURANCE + "transitions").map { stat("target_${it}_s")(last) }
            if (null !in parts) {
                val sum = parts.filterNotNull().sum()
                text += "Your targets add up to ${clockText(sum)}, which is ${apart(sum - goal)}."
            }
        }
        references.asReversed().firstOrNull { on(it.second).total != null }?.let { (since, day) ->
            val moves = current.parts.mapValues { (sport, part) -> (on(day).parts.getValue(sport).expectedS - part.expectedS).toDouble() }
            val (sport, moved) = moves.maxBy { abs(it.value) }
            if ((moved / 60).whole() != 0L) text += "The $sport moved the estimate most: it is ${faster(moved)} than $since."
        }
        return OutlookOut(text, listOf(finish) + targets, goal?.whole())
    }

    // --- Patterns (REV-13) ---

    /** The changes that took effect, by sport and zone. The usual steps of the plan don't count as changes. */
    private fun adjusted(): List<FactOut> {
        val rows = book.state.reviews.values.filter { it.monday > since(long).toString() && it.monday <= end.toString() }.flatMap { it.items }
            .filter { it.isInEffect && it.stat == null && it.change in CHANGES }.sortedBy { (SPORTS + "all").indexOf(it.sport) }
        return rows.groupBy({ if (it.sport == "strength") "Strength" else it.title }, { it.change }).map { (name, found) ->
            FactOut(name, CHANGES.mapNotNull { (change, words) -> found.count { it == change }.takeIf { it > 0 }?.let { count(it, words.first, words.second) } }.joinToString())
        }
    }

    /** The reasons for workouts that were cut short, and for those that felt far from expected. */
    private fun why(): Pair<Map<String, Int>, Map<String, Int>> {
        val (cut, unusual) = LinkedHashMap<String, Int>() to LinkedHashMap<String, Int>()
        val judged = sessions.associateBy { it.row.id }
        fun text(reason: String?) = REASONS[reason] ?: reason ?: NO_REASON
        for (row in records.logged(since(long), end)) {
            if (row.status == "partial") {
                cut.merge(text(row.endReason), 1, Int::plus)
            } else if (progress.unusualRpe(judged[row.id], row) != null) {
                unusual.merge(text(row.rpeReason), 1, Int::plus)
            }
        }
        return cut to unusual
    }

    private fun reasons(): List<FactOut> = why().toList().zip(listOf("Cut short", "Far from expected")).filter { it.first.isNotEmpty() }
        .map { (found, name) -> FactOut(name, found.mostCommon().joinToString { (reason, count) -> "$reason $count" }) }

    private fun health(): List<NoteOut> {
        val first = since(long)
        val marks = records.health.filter { it.startDate < end.toString() }.mapNotNull { row ->
            val start = LocalDate.parse(row.startDate)
            val ratings = if (row.kind == "injury" || row.severity != null) Absence(book).ratings(row, end) else emptyMap()
            val last = lastDay(row, ratings)
            if (last != null && last < first) return@mapNotNull null
            var text = if (last != null && last < end) count(daysBetween(start, last) + 1, "day", "days") else "Not over yet"
            if (ratings.isNotEmpty()) text += ", at worst ${ratings.values.max()} of 10"
            val place = listOf(row.side, row.location).filter { !it.isNullOrEmpty() && it != "other" }.joinToString(" ")
            NoteOut(row.startDate, row.kind.capital() + if (place.isEmpty()) "" else ", $place", "$text.")
        }
        val breaks = progress.inputs.aways.filter { it.back > first && it.missed < end }.map {
            NoteOut(it.missed.toString(), "Break, ${it.sport}", "${count(it.days, "day", "days")} from the first missed session.")
        }
        return (marks + breaks).sortedWith(compareBy({ it.day }, { it.name }))
    }

    /** An injury ends when its ratings say that it healed (PAIN-4). Null if it isn't over. */
    private fun lastDay(row: HealthEntry, ratings: Map<LocalDate, Int>): LocalDate? =
        if (row.kind == "injury") Injury("", row.location, ratings.toList()).healed(rules.injury.values) else row.endDate?.let(LocalDate::parse)

    /** The user's notes, word for word. */
    private fun notes(): List<NoteOut> {
        val first = since(short)
        val workouts = records.logged(first, end).mapNotNull { row -> row.notes?.ifEmpty { null }?.let { NoteOut(row.localDate.orEmpty(), Progress.nameOf(row), it) } }
        val marks = records.health.filter { it.startDate >= first.toString() && it.startDate < end.toString() }
            .mapNotNull { row -> row.notes?.ifEmpty { null }?.let { NoteOut(row.startDate, row.kind.capital(), it) } }
        return (workouts + marks).sortedBy { it.day }
    }

    // --- Body ---

    /** Changes of the body in the last block, compared with the one before. */
    private fun body(): List<FactOut> {
        val found = mutableListOf<FactOut>()
        val (before, after) = progress.averageWeight(first) to progress.averageWeight(end)
        if (before != null && after != null) {
            val change = 100 * (after / before - 1)
            found += FactOut("Weight", "${if (change >= 0) "+" else "−"}${abs(change).fixed(1)}%")
        }
        for ((name, type) in listOf("Sleep score" to Records.SLEEP, "Training Readiness" to Records.READINESS)) {
            fun score(first: LocalDate, end: LocalDate) = records.scoresIn(type, first, end).values.toList().averageOrNull()
            val now = score(first, end) ?: continue
            found += FactOut(name, now.fixed(0) + score(first.minusWeeks(BLOCK.toLong()), first)?.let { ", was ${it.fixed(0)}" }.orEmpty())
        }
        return found
    }

    /** Average fueling, only from workouts where it was entered (FUEL-1). */
    private fun fuel(): List<FactOut> {
        val long = records.logged(first, end).filter { it.seconds > LONG_S }
        fun hourly(name: String, unit: String, size: Double, amount: (WorkoutEntry) -> Int?): FactOut? {
            val known = long.filter { amount(it) != null }
            val hours = known.sumOf { it.seconds } / 3600
            return if (hours == 0.0) null else FactOut(name, "${(known.sumOf { checkNotNull(amount(it)) } / hours / size).fixed(0)} $unit an hour")
        }

        val found = listOfNotNull(
            hourly("Carbs", "g", 1.0) { it.carbsG }, hourly("Fluids", "fl oz", 29.5735) { it.fluidsMl }, hourly("Sodium", "mg", 1.0) { it.sodiumMg },
        )
        if (found.isEmpty()) return found
        return listOf(FactOut("Workouts over 90 min", "${long.size}, ${timeText(long.sumOf { it.seconds })}")) + found
    }
}

private fun count(count: Int, one: String, more: String) = "$count ${if (count == 1) one else more}"

private fun better(percent: Double): String {
    val size = abs(percent).fixed(1).removeSuffix(".0")
    return if (size == "0") SAME else "$size% ${if (percent > 0) "better" else "worse"}"
}

private fun faster(seconds: Double): String {
    val minutes = (abs(seconds) / 60).rounded()
    return if (minutes == 0.0) SAME else "${timeText(60 * minutes)} ${if (seconds > 0) "faster" else "slower"}"
}

/** The difference to the goal time, in words. */
private fun apart(seconds: Double): String {
    val minutes = (abs(seconds) / 60).rounded()
    return if (minutes == 0.0) "right at it" else "${timeText(60 * minutes)} ${if (seconds > 0) "slower" else "faster"} than that"
}
