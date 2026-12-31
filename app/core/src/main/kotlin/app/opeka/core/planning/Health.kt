package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.ceil
import kotlinx.serialization.Serializable

/**
 * Injury, illness and breaks: what they change in the plan (PAIN-1 to PAIN-4, STR-9, P41 and P42). Like the server's
 * health.py, it only calculates.
 */
@Serializable
data class Injury(
    /** The name in a sentence, as in "because of your left knee". */
    val name: String,
    val location: String?,
    /**
     * The ratings, oldest first, one a day, from the day it was logged for. A day without a rating keeps the last one.
     */
    val ratings: List<Pair<Day, Int>>,
    /** The sports that were cut short because of it, and when. */
    val stopped: List<Pair<String, Day>> = emptyList(),
    val cleared: Day? = null,
) {
    /** The day since which it has been low enough without a higher rating. Null if it isn't. */
    fun lowSince(rule: InjuryRule): LocalDate? =
        ratings.fold(null as LocalDate?) { found, (day, rating) -> if (rating > rule.healedAtMost) null else found ?: day }

    /**
     * The day it had been low for long enough (PAIN-4). This needs a rating on that day or later: an injury never heals
     * because nobody answered.
     */
    fun healed(rule: InjuryRule): LocalDate? {
        var found: LocalDate? = null
        for ((day, rating) in ratings) {
            found = if (rating > rule.healedAtMost) null else found ?: day
            if (found != null && daysBetween(found, day) >= rule.healedDays) return day
        }
        return null
    }
}

@Serializable
data class Illness(
    val start: Day,
    val well: Day? = null,
    /** A fever or chest symptoms. Then the user has to be cleared too. */
    val fever: Boolean = false,
    val cleared: Day? = null,
)

/** A workout was stopped for an injury or illness that isn't logged yet. */
@Serializable
data class Stop(val sport: String, val day: Day, val reason: String)

@Serializable
data class Health(
    val injuries: List<Injury>,
    val illnesses: List<Illness>,
    val stops: List<Stop>,
    /** Nobody knows when an open one ends. The plan stays easy until this day, which moves on every week. */
    val ahead: Day,
) {
    fun spans(rule: InjuryRule): List<Span> {
        val found = stops.mapTo(mutableListOf()) { Span("hard", it.sport, it.day, ahead, it.reason) }
        for (ill in illnesses) {
            found += Span("hard", Span.ALL, ill.start, (if (ill.fever) ill.cleared else ill.well) ?: ahead, "your illness")
        }
        for (one in injuries) {
            val over = one.healed(rule)
            val high = one.ratings.firstOrNull { (_, rating) -> rating > rule.healedAtMost }?.first
            val first = LinkedHashMap<String, LocalDate>()
            one.stopped.forEach { (sport, day) -> first[sport] = minOf(day, first[sport] ?: day) }
            if (high != null) {
                if (one.location in rule.otherSportLocations) first["run"] = minOf(high, first["run"] ?: high)
                found += Span("growth", "run", high, over ?: ahead, one.name)
                found += Span("test", "run", high, (one.lowSince(rule) ?: ahead).plusWeeks(rule.runTestWeeks.toLong()), one.name)
            }
            val cleared = one.cleared.takeIf { over != null }
            first.forEach { (sport, day) -> found += Span("hard", sport, day, cleared ?: ahead, one.name) }
        }
        return found
    }
}

/** A break in one sport: from the first missed workout to the day of the next training, or to today. */
@Serializable
data class Away(val sport: String, val missed: Day, val back: Day) {
    val days get() = daysBetween(missed, back)

    fun isLong(rule: BreakRule) = days > rule.longAfterDays

    /** Whether the break was long enough to change the volume. */
    fun isReal(rule: BreakRule) = days > rule.fullVolumeDays

    fun slower(rule: BreakRule): Double = rule.slowerPercentFromDays.filterKeys { it <= days }.values.maxOrNull() ?: 0.0

    /** The stages in "Returning from a break". */
    fun stages(rule: BreakRule): List<BreakStage> {
        if (!isReal(rule)) return listOf(BreakStage(sport, back, back.plusDays(days.toLong()), 100.0, easy = true, slower = 0.0))
        val part = if (isLong(rule)) rule.long else rule.medium
        var length = ceil((days * part.stageShare).rounded(2)).toInt()
        if (isLong(rule)) length = minOf(length, checkNotNull(rule.long.stageMaxWeeks) * 7)
        var start = back
        return part.volumePercent.map { percent ->
            val until = start.plusDays(length.toLong())
            // After a long break, hard work waits for the test.
            BreakStage(sport, start, until, percent, isLong(rule) || percent < rule.hardFromVolumePercent, slower(rule)).also { start = until }
        }
    }
}

/**
 * [kind] `hard` stops hard workouts, `growth` stops increases, and `test` stops tests. [until] is the first day after
 * it.
 */
data class Span(val kind: String, val sport: String, val start: LocalDate, val until: LocalDate, val reason: String) {
    fun covers(kind: String, sport: String, first: LocalDate, end: LocalDate) =
        this.kind == kind && (this.sport == sport || this.sport == ALL) && start < end && first < until

    companion object {
        const val ALL = "all"
    }
}

/** One stage of the way back after a break. */
data class BreakStage(val sport: String, val start: LocalDate, val until: LocalDate, val percent: Double, val easy: Boolean, val slower: Double)
