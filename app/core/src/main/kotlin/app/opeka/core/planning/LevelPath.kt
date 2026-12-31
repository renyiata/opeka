package app.opeka.core.planning

import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.max
import kotlin.math.min
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One past week: how many workouts it had and how many were done. [away]: with illness, injury or travel. */
data class WeekKept(val monday: LocalDate, val planned: Int, val done: Int, val away: Boolean = false)

/**
 * Raises the level automatically after months of steady training (CAL-30, P63), and checks whether the training time is
 * enough for the level and the race (CAL-29, P62), like the server's levels.py. Times are minutes by (is it a weekend,
 * part of the day).
 */
object LevelPath {
    val ALL = listOf("beginner", "intermediate", "advanced")
    private val DISTANCES = mapOf("sprint" to "a Sprint", "olympic" to "an Olympic", "half" to "a 70.3", "full" to "a 140.6")

    fun next(level: String): String? = ALL.getOrNull(ALL.indexOf(level) + 1)

    /** The distance of a race, by its bike course (CAL-19). */
    fun distanceOf(rules: Rules, bikeM: Double?): String = Shape.distanceOf(rules, bikeM)

    /**
     * How many months count toward the next level so far, at most as many as it needs. A week belongs to the month of
     * its Thursday.
     */
    fun goodMonths(rules: Rules, level: String, weeks: List<WeekKept>, since: LocalDate, today: LocalDate): Int {
        val rule = rules.levelUp?.values ?: return 0
        val needed = rule.months[level] ?: return 0
        var count = 0
        for ((month, found) in weeks.groupBy { YearMonth.from(it.monday.plusDays(3)) }.toSortedMap()) {
            val opens = month.firstWeek()
            val closes = month.plusMonths(1).firstWeek()
            if (opens < since.monday || closes > today) continue
            val counted = found.filter { !it.away && it.planned > 0 }
            val missed = counted.count { it.done * 100 < it.planned * rule.trainedPercent }
            when {
                missed > 0 && missed == counted.size && missed * 7 == daysBetween(opens, closes) -> count = 0
                missed > rule.missedWeeks -> count = max(0, count - 1)
                counted.size - missed >= rule.missedWeeks -> count++
            }
        }
        return min(count, needed)
    }

    /** The Monday of the week with its first Thursday. */
    private fun YearMonth.firstWeek(): LocalDate = atDay(1).let { it.plusDays((3 - it.weekday).mod(7) - 3L) }

    /** The minutes of a week with one rest day (CAL-21), how many workouts fit, and the longest one. */
    fun weekly(available: Map<Pair<Boolean, String>, Double>): Triple<Double, Int, Double> {
        val shorter = Shape.isWeekendShorter(available)
        fun days(weekend: Boolean) = if (weekend) (if (shorter) 1 else 2) else if (shorter) 5 else 4
        return Triple(
            available.entries.sumOf { (key, minutes) -> days(key.first) * minutes },
            available.entries.sumOf { (key, minutes) -> if (minutes > 0) days(key.first) else 0 },
            available.values.maxOrNull() ?: 0.0,
        )
    }

    /** Whether the first week of this level fits the training time. */
    fun fits(rules: Rules, level: String, available: Map<Pair<Boolean, String>, Double>): Boolean {
        val first = Shape.firstWeek(rules, level)
        val (minutes, places, longest) = weekly(available)
        return first.minutes.values.sum() <= minutes && first.sessions.values.sumOf { max(1, it) } <= places && first.longest.values.max() <= longest
    }

    /** Whether the time is too short for the highest week or the longest ride of this distance (P62). */
    fun isTimeShort(rules: Rules, goal: Goal, available: Map<Pair<Boolean, String>, Double>): Boolean {
        val advice = rules.advice?.values ?: return false
        if (goal.kind == "none") return false
        val distance = rules.distances.values[goal.distance]
        val share = advice.leastTimePercent / 100
        val (minutes, _, longest) = weekly(available)
        return minutes < share * distance.hours * 60 || longest < share * distance.longest.bikeMinutes
    }

    /** The weeks a distance needs at least at this level (P62). */
    fun leastWeeks(rules: Rules, distance: String, level: String): Int {
        val usual = rules.distances.values[distance].leastWeeks
        return if (level == "beginner") rules.advice?.values?.beginnerLeastWeeks?.get(distance) ?: usual else usual
    }

    /**
     * What is likely when the race, the level and the time don't fit together, one sentence each (CAL-29). Empty if
     * they do. This is only advice. [weeks]: until the race, null without a date. [available]: null if it wasn't
     * entered yet.
     */
    fun advice(rules: Rules, goal: Goal, weeks: Int?, available: Map<Pair<Boolean, String>, Double>?): List<String> {
        val found = mutableListOf<String>()
        val name = DISTANCES[goal.distance].orEmpty()
        if (goal.kind != "none" && weeks != null) {
            val least = leastWeeks(rules, goal.distance, goal.level)
            if (weeks < least) {
                val level = if (goal.level == "beginner") " as a beginner" else ""
                found += "Preparing for $name$level usually takes at least $least weeks, and yours is in ${if (weeks == 1) "1 week" else "$weeks weeks"}. " +
                    "Your body may not be ready for the whole distance, so expect a slower race and a higher risk of injury."
            }
        }
        if (available != null) {
            val (minutes, places) = weekly(available)
            if (places < SPORTS.size) {
                found += "Your time has room for $places workouts a week. To train each sport and strength every week, you need at least ${SPORTS.size}."
            } else if (isTimeShort(rules, goal, available)) {
                val distance = rules.distances.values[goal.distance]
                found += "The longest weeks for $name take about ${hours(distance.hours * 60)}, with a ride of ${hours(distance.longest.bikeMinutes)}. " +
                    "You have up to ${hours(minutes)} a week, so expect a slower race and a hard second half."
            } else if (goal.level != "beginner" && !fits(rules, goal.level, available)) {
                val first = Shape.firstWeek(rules, goal.level)
                found += "The first week of the ${goal.level} level takes about ${hours(first.minutes.values.sum())}. Yours has less room, so some of it is left out."
            }
        }
        return found
    }

    /** How the training time limits the plan, as a note in the monthly review. It has no effect on the plan. */
    fun timeNote(rules: Rules, goal: Goal, available: Map<Pair<Boolean, String>, Double>): String? {
        if (rules.levelUp == null) return null
        if (weekly(available).second < 4) {
            return "Just so you know: your time to train holds fewer than four workouts a week, so the sports take turns."
        }
        val following = next(goal.level)
        if (following != null && !fits(rules, following, available)) {
            return "Just so you know: your current time to train fits the ${goal.level} level. The $following level needs more, so your plan stays at this one."
        }
        if (isTimeShort(rules, goal, available)) {
            return "Just so you know: a full plan for ${DISTANCES[goal.distance]} has longer weeks than your current time to train. Yours makes the most of the time you have."
        }
        return null
    }

    /** For example 3 h or 4 h 30 min. */
    private fun hours(minutes: Double): String {
        val whole = (minutes / 5).whole().toInt() * 5
        return listOfNotNull("${whole / 60} h".takeIf { whole >= 60 }, "${whole % 60} min".takeIf { whole % 60 > 0 }).joinToString(" ").ifEmpty { "0 min" }
    }
}

/** Saves the next level once it is reached. The plan follows on the next Monday (CAL-20). */
internal class LevelKeeper(private val book: Book) {
    private val records = book.records

    fun update(today: LocalDate) {
        val inputs = book.current?.inputs ?: return
        val rules = checkNotNull(book.currentLibrary).rules.rules
        val rule = rules.levelUp?.values ?: return
        val said = records.history(LEVEL, today)
        val level = said.lastOrNull()?.text ?: inputs.goal.level
        val following = LevelPath.next(level) ?: return
        val needed = rule.months[level] ?: return
        if (level != inputs.goal.level) return
        val first = records.logged(LocalDate.MIN.withYear(1), today).firstOrNull()?.day ?: return
        // Entering the same level again changes nothing.
        val entered = said.takeLastWhile { it.text == level }.firstOrNull()
        // An undo on the same day starts the count again too.
        val since = listOfNotNull(first, entered?.day, records.history(LEVEL_UP, today).lastOrNull()?.day).max()
        if (LevelPath.goodMonths(rules, level, kept(rules, since, today), since, today) < needed) return
        if (!LevelPath.fits(rules, following, inputs.available)) return
        for (name in listOf(LEVEL, LEVEL_UP)) {
            val fields = mapOf(
                "name" to JsonPrimitive(name), "local_date" to JsonPrimitive(today.toString()), "value" to JsonNull,
                "weight_unit" to JsonNull, "text" to JsonPrimitive(following), "deleted" to JsonPrimitive(false),
            )
            records.save(Records.STAT, book.newId(), JsonObject(fields))
        }
    }

    /** Every whole week from this day on: what was planned, where it was moved, and how much was done. */
    private fun kept(rules: Rules, since: LocalDate, today: LocalDate): List<WeekKept> {
        val due = book.due().groupingBy { (_, day) -> day.monday }.eachCount()
        val done = records.logged(since.monday, today.monday).groupingBy { it.day.monday }.eachCount()
        val away = records.health.map { span(rules, it, today) }
        return generateSequence(since.monday) { it.plusWeeks(1) }.takeWhile { it < today.monday }.map { monday ->
            WeekKept(monday, due[monday] ?: 0, done[monday] ?: 0, away.any { (first, last) -> first < monday.plusWeeks(1) && last >= monday })
        }.toList()
    }

    /** The first and last day that this prevented training. An injury lasts until its ratings say it healed. */
    private fun span(rules: Rules, mark: HealthEntry, today: LocalDate): Pair<LocalDate, LocalDate> {
        val start = LocalDate.parse(mark.startDate)
        if (mark.kind != "injury") return start to (mark.endDate?.let(LocalDate::parse) ?: today)
        val (day, severity) = Absence(book).ratings(mark).entries.lastOrNull()?.toPair() ?: (start to 0)
        return start to if (severity > rules.injury.values.healedAtMost) today else day
    }

    private companion object {
        const val LEVEL = "level"
        const val LEVEL_UP = "level_up"
    }
}
