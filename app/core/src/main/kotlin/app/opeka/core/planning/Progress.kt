package app.opeka.core.planning

import java.time.LocalDate
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.Serializable

/*
 * The parts of the weekly review beside the weekly adjustment: notable workouts, stalls, the weight phase and the race
 * targets (REV-8, PROG-4 to PROG-6, WT-5, WT-8, GOAL-1, GOAL-6), like the server's progress.py. The values are P43 to
 * P46. No workout changes here.
 */

/** One line of a list, for example a notable workout. */
@Serializable
data class NoteOut(val day: String, val name: String, val text: String)

@Serializable
data class WeightTrendOut(val trend: String, val aim: String, val text: String)

internal class NewPhase(val kind: String, val end: LocalDate, val before: String, val after: String, val reason: String)

internal class NewTarget(val sport: String, val old: Double, val new: Double, val reason: String)

internal const val PHASE = "weight_phase"

/** The same value as in Effort.kt (RPE-5). */
private const val UNUSUAL = 4
private const val FAR_TOO_HARD = 8

private val NAMES = mapOf("swim" to "Swim", "run" to "Run", "indoor_bike" to "Indoor ride", "outdoor_bike" to "Outdoor ride", "strength" to "Strength")
internal val REASONS = mapOf("too_hard" to "too hard", "pain" to "injury")

/** The value that the race estimate of each sport uses: the first one that is known (P28). */
private val SERIES = mapOf("swim" to listOf(SWIM_THRESHOLD, POOL_PACE), "bike" to listOf(FTP), "run" to listOf(RUN_THRESHOLD, EASY_PACE))
private val CALLED = mapOf(
    FTP to "FTP", RUN_THRESHOLD to "threshold pace", EASY_PACE to "easy run pace", SWIM_THRESHOLD to "threshold pace", POOL_PACE to "pool pace",
)

internal fun String.capital() = replaceFirstChar { it.uppercaseChar() }

/**
 * The improvement in %, each later value against the similar earlier ones. A higher [value] is better. Null if there
 * are too few.
 */
private fun <T> improvement(later: List<T>, earlier: List<T>, least: Int, alike: (T, T) -> Boolean, value: (T) -> Double): Double? {
    val used = mutableSetOf<Int>()
    val changes = later.mapNotNull { one ->
        val same = earlier.indices.filter { alike(one, earlier[it]) }
        used += same
        same.map { value(earlier[it]) }.averageOrNull()?.let { 100 * (value(one) / it - 1) }
    }
    return if (changes.size >= least && used.size >= least) changes.averageOrNull() else null
}

/** What a review needs to know about the logs, for the review of one Monday. */
internal class Progress(val book: Book, val rules: Rules, val inputs: PlanInputs, private val monday: LocalDate, val weeks: Planner) {
    private val records = book.records
    val started: LocalDate = inputs.started ?: monday
    val planned: Map<String, Planned> = byId(book.planned)

    /** Planned workouts on the day they were moved to, without the removed ones. */
    private val allDue = book.due()

    private fun logged(first: LocalDate, end: LocalDate) = records.logged(first, end)

    fun due(first: LocalDate, end: LocalDate) = allDue.filter { (_, day) -> day >= first && day < end }

    /** The completed time in % of the planned time. Null if nothing was planned. */
    fun donePercent(first: LocalDate, end: LocalDate): Double? {
        val planned = due(first, end).sumOf { it.first.minutes }
        return if (planned == 0) null else 100 * (logged(first, end).sumOf { it.seconds } / 60) / planned
    }

    /** Easy workouts with a heart rate: runs with their pace, or indoor rides with their average power (P38). */
    fun efforts(sessions: List<Rated>, kind: String): List<HeartEffort> = sessions.mapNotNull { one ->
        val hr = one.row.avgHr ?: 0
        if (one.zone != "easy" || one.brick || hr == 0 || one.row.sport != kind || one.row.seconds <= 0) return@mapNotNull null
        val amount = (if (kind == "run") one.row.pace else records.power(one.row.id)?.average) ?: 0.0
        if (amount == 0.0) null else HeartEffort(one.day, amount, hr, one.row.seconds)
    }

    // --- Notable workouts (REV-8, P43) ---

    fun notable(history: List<Rated>): List<NoteOut> {
        val rule = rules.notable.values
        val week = monday.minusWeeks(1)
        val judged = history.associateBy { it.row.id }
        val found = logged(week, monday).mapNotNull { row ->
            val one = judged[row.id]
            val texts = listOfNotNull(
                unusualRpe(one, row), cutShort(row), one?.let { highHeartRate(it, history, rule.easyHrPercentAboveSimilar) }, testResult(row),
            )
            if (texts.isEmpty()) null else NoteOut(row.localDate.orEmpty(), nameOf(row), texts.joinToString(" "))
        }
        return (found + races(week) + missed(week, "long" in rule.missed, "test" in rule.missed)).sortedBy { it.day }
    }

    /** Workouts that felt far from expected, with the reason (RPE-5, RPE-6). */
    fun unusualRpe(one: Rated?, row: WorkoutEntry): String? {
        val expected = one?.expected ?: return null
        val rated = one.rated ?: return null
        // A swim has no zone, only its planned RPE.
        val isTooHard = one.zone == "easy" && one.sport != "swim" && rated >= FAR_TOO_HARD
        if (abs(rated - expected) <= UNUSUAL && !isTooHard) return null
        val text = "RPE $rated, where ${expected.rounded(1).short()} was expected."
        return text + (row.rpeReason?.let { " Your reason: ${REASONS[it] ?: it}." } ?: if (row.rpeConfirmed == true) " You confirmed it." else "")
    }

    private fun cutShort(row: WorkoutEntry): String? {
        val reason = row.endReason?.takeIf { row.status == "partial" } ?: return null
        return "Cut short after ${timeText(row.seconds)}. Your reason: ${REASONS[reason] ?: reason}."
    }

    private fun highHeartRate(one: Rated, history: List<Rated>, percent: Double): String? {
        val kind = one.row.sport.takeIf { it == "run" || it == "indoor_bike" } ?: return null
        val rule = rules.similarHr.values
        val mine = efforts(listOf(one), kind).firstOrNull() ?: return null
        val week = monday.minusWeeks(1)
        val before = history.filter { it.day >= week.minusDays(rule.earlierDays.toLong()) && it.day < week }
        val same = efforts(before, kind).filter { rule.isSimilar(kind == "run", mine, it) }.map { it.hr }
        if (same.size < rule.leastEarlier) return null
        val higher = 100 * (mine.hr / (same.sum().toDouble() / same.size) - 1)
        return if (higher >= percent) "Heart rate ${higher.whole()}% higher than in similar workouts." else null
    }

    private fun testResult(row: WorkoutEntry): String? {
        if (!row.content.has("test") && !row.steps.has("test")) return null
        val suggested = book.suggested
        val units = TextUnits.of(records)
        val found = LinkedHashMap<String, String>()
        records.stats.filter { it.localDate == row.localDate && it.id !in suggested }.sortedBy { it.id }.forEach { one ->
            val value = one.value ?: return@forEach
            val (sport, text) = when (one.name) {
                FTP -> "bike" to "FTP ${value.short()} W"
                RUN_THRESHOLD -> "run" to "threshold pace ${clockText(units.runPace(value))}${units.perLong}"
                SWIM_THRESHOLD -> "swim" to "threshold pace ${clockText(units.swimPace(value))}${units.perShort}"
                else -> return@forEach
            }
            if (sport == row.plain) found[one.name] = text
        }
        return if (found.isEmpty()) "Test done." else "Test result: ${found.values.joinToString()}."
    }

    private fun races(week: LocalDate): List<NoteOut> = records.races.filter { it.day >= week && it.day < monday }.map { race ->
        val times = listOf(race.swimS, race.t1S, race.bikeS, race.t2S, race.runS)
        val known = times.filterNotNull()
        NoteOut(race.localDate, race.name, if (known.size == times.size) "Race time: ${clockText(known.sum().toDouble())}." else "Race.")
    }

    private fun missed(week: LocalDate, long: Boolean, test: Boolean): List<NoteOut> {
        val ids = logged(week.minusWeeks(1), monday.plusWeeks(1)).mapNotNull { it.planId }.toMutableSet()
        // A custom workout can take the place of a planned one (CUST-1).
        ids += records.customs.filter { it.id in ids }.mapNotNull { it.replacesId }
        val done = IdentityHashMap<Planned, Unit>()
        ids.forEach { id -> planned[id]?.let { done[it] = Unit } }
        return due(maxOf(week, started), monday).mapNotNull { (row, day) ->
            if (row in done.keys || !(test && row.test || long && isLong(row.workout))) null else NoteOut(day.toString(), missedName(row), "Not done.")
        }
    }

    // --- Stalls (PROG-4 to PROG-6, P44) ---

    /** The last weeks that built up, newest first. */
    fun normalWeeks(count: Int): List<LocalDate> = monday.minusWeeks(1).weeksBack(started).filter { weeks.grows(it) }.take(count).toList()

    /** The first day that the comparison needs. Null if there is none this week. */
    fun stallSince(): LocalDate? {
        if (!weeks.grows(monday.minusWeeks(1))) return null
        val count = 2 * rules.stall.values.weeks
        return normalWeeks(count).takeIf { it.size == count }?.last()
    }

    /**
     * The metrics that are flat, if that is enough for a stall. [flagged] says whether the review of a Monday had one.
     */
    fun stall(history: List<Rated>, flagged: (LocalDate) -> Boolean): List<String> {
        if (stallSince() == null) return emptyList()
        val rule = rules.stall.values
        val found = normalWeeks(2 * rule.weeks)
        val (later, earlier) = found.take(rule.weeks) to found.drop(rule.weeks)
        val recent = normalWeeks(rule.againAfterWeeks).drop(1)
        if (recent.any { flagged(it.plusWeeks(1)) } || isExplained(later)) return emptyList()
        return trends(rule, history, later, earlier).filter { it.second < rule.flatBelowPercent }.map { it.first }
            .takeIf { it.size >= rule.flatMetrics }.orEmpty()
    }

    /** Whether an injury, illness or travel explains the stall (PROG-5). */
    private fun isExplained(weeks: List<LocalDate>): Boolean {
        val (first, end) = weeks.last() to weeks.first().plusWeeks(1)
        val planned = weeks.sumOf { week -> due(week, week.plusWeeks(1)).sumOf { it.first.minutes } }
        val done = weeks.flatMap { logged(it, it.plusWeeks(1)) }.sumOf { it.seconds } / 60
        if (planned == 0 || 100 * done / planned < rules.stall.values.leastDonePercent) return true
        if (inputs.aways.any { it.missed < end && it.back > first && it.days > Absence.FEW_DAYS }) return true
        return isUnwell(first, end) || records.isAway(first, end)
    }

    /** An illness, or an injury above the rating that counts as healed (P41). */
    private fun isUnwell(first: LocalDate, end: LocalDate) =
        inputs.health?.spans(rules.injury.values).orEmpty().any { it.kind != "test" && it.start < end && first < it.until }

    /** How much each metric improved, in %. Those with too little data are left out. */
    private fun trends(rule: StallRule, history: List<Rated>, later: List<LocalDate>, earlier: List<LocalDate>): List<Pair<String, Double>> {
        val new = history.filter { it.day.monday in later }
        val old = history.filter { it.day.monday in earlier }
        val scores = scores().toMap()
        val (now, before) = listOf(later, earlier).map { weeks -> weeks.firstNotNullOfOrNull { scores[it] } }
        return listOf(
            "Heart rate in easy runs" to runHr(new, old),
            "Power per heartbeat on easy rides" to
                improvement(efforts(new, "indoor_bike"), efforts(old, "indoor_bike"), rule.leastWorkouts, { _, _ -> true }) { it.amount / it.hr },
            "Swim pace" to swimSpeed(new, old),
            "Strength score" to if (now == null || before == null) null else 100 * (now / before - 1),
        ).mapNotNull { (name, change) -> change?.let { name to it } }
    }

    /** How much lower the heart rate is at a similar pace. */
    fun runHr(new: List<Rated>, old: List<Rated>): Double? {
        val rule = rules.similarHr.values
        return improvement(efforts(new, "run"), efforts(old, "run"), rules.stall.values.leastWorkouts, { one, other -> rule.isSimilar(true, one, other) }) { 1.0 / it.hr }
    }

    /** How much faster the swims are at a similar RPE. */
    fun swimSpeed(new: List<Rated>, old: List<Rated>): Double? {
        val rule = rules.stall.values
        return improvement(swims(new), swims(old), rule.leastWorkouts, { one, other -> abs(one.first - other.first) <= rule.swimRpeApart }) { it.second }
    }

    /** The RPE and speed of each pool swim. A test is no usual swim. */
    private fun swims(sessions: List<Rated>): List<Pair<Int, Double>> = sessions.mapNotNull { one ->
        if (one.sport != "swim" || one.expected == null || one.row.water == "open_water") return@mapNotNull null
        one.rated?.let { rated -> one.row.pace?.let { rated to 1 / it } }
    }

    fun scores(): List<Pair<LocalDate, Double>> = strengthScores(book.strengthWeeks(monday, weeks::grows))

    // --- Weight (WT-5, WT-8, P45) ---

    /** The phases as they were before this review, oldest first. */
    private fun phases(): List<PhaseEntry> {
        val own = book.review(monday)?.items?.firstOrNull { it.stat == PHASE && it.statId != null }
        val ended = own?.ended
        val found = records.phases.filter { it.id != own?.statId }.map { if (it.id == ended?.id) it.copy(endDate = ended.end) else it }
        val removed = ended?.takeIf { it.removed }?.let { records.find<PhaseEntry>(it.id) }
        return (found + listOfNotNull(removed)).sortedBy { it.startDate }
    }

    /** The average of the 7 days before [end] (WT-2). */
    fun averageWeight(end: LocalDate): Double? =
        records.weightsIn(end.minusWeeks(1), end).values.toList().takeIf { it.size >= rules.signals.values.leastReadings }?.averageOrNull()

    private fun currentPhase() = phases().firstOrNull { monday.toString() in it.startDate..it.endDate }

    /** Only set when the trend is off the aim of the phase. */
    fun weightTrend(): WeightTrendOut? {
        val phase = currentPhase() ?: return null
        val rule = rules.weightPhases.values
        val now = averageWeight(monday) ?: return null
        val before = averageWeight(monday.minusDays(rule.trendDays.toLong())) ?: return null
        if (phase.startDate > monday.minusWeeks(1).toString()) return null
        val trend = 100 * (now / before - 1) * 7 / rule.trendDays
        val most = when (phase.kind) {
            "gain" -> rule.gainAtMost
            "cut" -> rule.cutAtMost
            else -> 0.0
        }
        val wanted = phase.weeklyChange?.takeIf { it != 0.0 }?.let { min(most, 100 * kilograms(it, phase.weightUnit) / now) }
        var low = wanted ?: 0.0
        var high = wanted ?: most
        val isCut = phase.kind == "cut"
        val sign = if (isCut) "−" else "+"
        val aim = when {
            high == 0.0 -> "no change"
            wanted != null -> "$sign${high.short(2)}% a week"
            else -> "up to $sign${high.short()}% a week"
        }
        if (isCut) {
            val turned = -high to -low
            low = turned.first
            high = turned.second
        }
        if (trend >= low - rule.offTarget && trend <= high + rule.offTarget) return null
        val isTooHigh = trend > high
        val text = when (phase.kind) {
            "gain" -> if (isTooHigh) "You are gaining faster than planned." else "You are gaining less than planned."
            "hold" -> "Your weight is ${if (isTooHigh) "rising" else "falling"}, although you planned to hold it."
            else -> if (isTooHigh) "You are losing less than planned." else "You are losing faster than planned."
        }
        return WeightTrendOut(
            trend = "${if (trend > 0) "+" else "−"}${abs(trend).fixed(1)}% a week", aim = aim,
            text = "$text Eat a little ${if (isTooHigh) "less" else "more"}.",
        )
    }

    private class Wanted(
        val kind: String,
        val end: LocalDate,
        val reason: String,
        /** It can't wait until the current phase has lasted 4 weeks. */
        val isUrgent: Boolean,
    )

    /** The weight phase to offer (WT-8). [before]: the warning signs of the review a week earlier. */
    fun newPhase(warnings: List<String>, before: List<String>): NewPhase? {
        val rule = rules.weightPhases.values
        val data = rule.switchAfterWeeks.toLong()
        val now = averageWeight(monday) ?: return null
        if (averageWeight(monday.minusWeeks(data - 1)) == null) return null
        val phase = currentPhase()
        val race = inputs.races.filter { it.priority == "a" && it.day >= monday }.minOfOrNull { it.day } ?: return null
        val holdFrom = monday.plusWeeks((rule.holdFromWeek - weeks.weekOf(monday)).toLong())
        val found = wanted(phase, now, race, holdFrom, listOf(warnings, before)) ?: return null
        if (phase?.kind == found.kind) return null
        if (phase != null && !found.isUrgent && phase.startDate > monday.minusWeeks(data).toString()) return null
        val coming = phases().firstOrNull { it.startDate > monday.toString() }
        val end = listOfNotNull(found.end, coming?.let { LocalDate.parse(it.startDate).minusDays(1) }).min()
        if (end < monday.plusDays(6) || isRefused(found.kind, data)) return null
        val limit = when (found.kind) {
            "gain" -> ", at most ${rule.gainAtMost.short()}% a week"
            "cut" -> ", at most ${rule.cutAtMost.short()}% a week"
            else -> ""
        }
        val until = if (found.kind == "cut") "for ${(daysBetween(monday, end) + 1) / 7} weeks" else "until ${end.shown()}"
        return NewPhase(found.kind, end, phase?.kind?.capital() ?: "No phase", "${found.kind.capital()} $until$limit", found.reason)
    }

    private fun wanted(phase: PhaseEntry?, now: Double, race: LocalDate, holdFrom: LocalDate, warnings: List<List<String>>): Wanted? {
        val rule = rules.weightPhases.values
        val sunday = monday.plusDays(6)
        val month = minOf(monday.plusWeeks(rule.switchAfterWeeks.toLong()).minusDays(1), race)
        if (monday >= holdFrom) return Wanted("hold", race, "Your A race is close, so your weight should stay as it is.", true)
        if (inputs.races.any { it.day in monday..sunday }) return Wanted("hold", sunday, "You have a race this week.", true)
        if (isUnwell(monday, monday.plusWeeks(1))) return Wanted("hold", month, "You have an injury or illness.", true)
        val scores = scores()
        val latest = scores.scoreBefore(monday)
        if (phase?.kind == "cut") {
            val first = scores.scoreBefore(LocalDate.parse(phase.startDate))
            val fell = if (first == null || latest == null) 0.0 else 100 * (1 - latest / first)
            if (fell != 0.0 && fell >= rule.stopCutIf.strengthScorePercentDown) {
                return Wanted("hold", month, "Your strength score fell by ${fell.fixed(1)}% during the cut.", true)
            }
            val weeks = warnings.take(rule.stopCutIf.recoveryWarningWeeks)
            if (weeks.size == rule.stopCutIf.recoveryWarningWeeks && weeks.all { "recovery" in it }) {
                return Wanted("hold", month, "Your recovery was much lower than usual ${weeks.size} weeks in a row.", true)
            }
            return null
        }
        cut(holdFrom, scores, latest)?.let { return it }
        val last = holdFrom.minusDays(1)
        val target = records.history("target_weight", monday).lastOrNull()?.let { one -> one.value?.let { kilograms(it, one.weightUnit) } }
        if (target != null && now >= target) return Wanted("hold", last, "You are at your target weight.", false)
        return Wanted("gain", last, "A slow gain supports your training until the last weeks before the A race.", false)
    }

    private fun cut(holdFrom: LocalDate, scores: List<Pair<LocalDate, Double>>, latest: Double?): Wanted? {
        val rule = rules.weightPhases.values
        val first = monday.minusWeeks(rule.cutIf.inWeeks.toLong())
        val waist = waistGrowth(first) ?: return null
        val earlier = scores.scoreBefore(first)
        if (earlier == null || latest == null || waist < rule.cutIf.waistPercentUp) return null
        val stronger = 100 * (latest / earlier - 1)
        if (rule.cutIf.moreThanStrengthScore && waist <= stronger) return null
        val (shortest, longest) = rule.cutWeeks
        val length = min((shortest + longest) / 2, daysBetween(monday, holdFrom).floorDiv(7))
        if (length < shortest) return null
        val strength = if (stronger < 0) "did not" else "${stronger.fixed(1)}%"
        val reason = "Your waist grew ${waist.fixed(1)}% in ${rule.cutIf.inWeeks} weeks, and your strength score $strength."
        return Wanted("cut", monday.plusWeeks(length.toLong()).minusDays(1), reason, false)
    }

    /**
     * The change in %, from the readings of the first two weeks to those of the last two. Null if there are too few.
     */
    private fun waistGrowth(first: LocalDate): Double? {
        val count = rules.weightPhases.values.cutIf.readingsAtEachEnd
        val days = records.history("waist_m", monday).filter { (it.value ?: 0.0) != 0.0 }.map { it.day to checkNotNull(it.value) }
        val start = days.filter { it.first in first..first.plusWeeks(2) }.map { it.second }.take(count)
        val end = days.filter { it.first in monday.minusWeeks(2)..monday }.map { it.second }.takeLast(count)
        if (start.size < count || end.size < count) return null
        return 100 * ((end.sum() / count) / (start.sum() / count) - 1)
    }

    /** The user rejected the same phase in the last weeks. */
    private fun isRefused(kind: String, weeks: Long) = book.state.reviews.values
        .filter { it.monday > monday.minusWeeks(weeks).toString() && it.monday < monday.toString() }
        .any { review -> review.items.any { it.stat == PHASE && it.zone == kind && it.status == "rejected" } }

    // --- Race targets (GOAL-1, GOAL-2, GOAL-6, P46) ---

    /**
     * A target moves only after the value behind it changed in the last week, so no single session moves one. [values]:
     * a user stat without what this review changed itself.
     */
    fun targets(values: (String) -> List<StatEntry>): List<NewTarget> {
        val rule = rules.raceTargets.values
        val left = max(0, rules.calendar.values.phases.taper.first() - weeks.weekOf(monday))
        val suggested = book.suggested
        val units = TextUnits.of(records)
        return SERIES.mapNotNull { (sport, names) ->
            val entered = values("target_${sport}_s").lastOrNull()?.value ?: return@mapNotNull null
            val name = names.firstOrNull { values(it).isNotEmpty() } ?: return@mapNotNull null
            val rows = values(name).filter { it.day < monday && (it.value ?: 0.0) != 0.0 }
            val last = rows.lastOrNull() ?: return@mapNotNull null
            // An approved change shows how much better the new value is than the one it replaced, even if that one is
            // from before the season.
            val first = rows.dropLast(1).firstOrNull { it.day >= started }
                ?: rows.getOrNull(rows.size - 2)?.takeIf { last.id in suggested } ?: return@mapNotNull null
            if (last.day < monday.minusWeeks(1)) return@mapNotNull null
            val (old, new) = checkNotNull(first.value) to checkNotNull(last.value)
            val gained = max(0.0, if (name == FTP) new / old - 1 else old / new - 1)
            val more = gained / max(1.0, daysBetween(first.day, last.day) / 7.0) * left * rule.shareOfProgressPercent
            val estimator = Estimator(rules, records)
            val now = estimator.estimate(monday, emptyMap()).parts[sport] ?: return@mapNotNull null
            val then = estimator.estimate(monday, emptyMap(), mapOf(sport to -more)).parts[sport] ?: return@mapNotNull null
            val seconds = max(then.expectedS.toDouble(), now.expectedS * (1 - rule.mostPercentFaster / 100))
            val target = 60 * (seconds / 60).rounded()
            if (target == entered) return@mapNotNull null
            fun show(value: Double) = if (name == FTP) "${value.short()} W" else clockText((if (sport == "run") units.runPace else units.swimPace)(value))
            val reach = if (gained > 0 && left > 0) "This is what you can reach by race day at half that rate." else "This is what you can do now."
            NewTarget(
                sport, entered, target, "Your ${CALLED[name]} went from ${show(old)} to ${show(new)} since ${first.day.shown()}. $reach No workout changes.",
            )
        }
    }

    companion object {
        fun nameOf(row: WorkoutEntry): String =
            row.content.text("name")?.ifEmpty { null } ?: row.steps.text("name")?.ifEmpty { null } ?: NAMES[row.sport] ?: "Workout"

        /** The long ride, which can be a brick, and the long run (P12). */
        private fun isLong(workout: String) =
            workout.startsWith("bike-long") || workout.startsWith("brick-") || workout == "bike-race-effort" || workout == "run-long"

        private fun missedName(row: Planned) = when (row.sport) {
            "bike" -> if (row.test) "FTP Test" else "Long ride"
            "run" -> if (row.test) "Run Test" else "Long run"
            "swim" -> if (row.test) "Swim Test" else "Long ride"
            "brick" -> "Brick"
            else -> "Test"
        }
    }
}

/** Whether there was travel on one of these days. Without the day [end]. */
internal fun Records.isAway(first: LocalDate, end: LocalDate) =
    health.any { it.kind == "travel" && it.startDate < end.toString() && it.endDate != null && it.endDate >= first.toString() }
