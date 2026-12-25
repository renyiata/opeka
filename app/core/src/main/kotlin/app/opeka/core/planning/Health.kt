package app.opeka.core.planning

import java.time.LocalDate
import kotlin.math.ceil
import kotlinx.serialization.Serializable

/**
 * Injury, illness and breaks: what they change in the plan (PAIN-1 to PAIN-4, STR-9, P41 and P42). Only calculations,
 * as in the server's health.py.
 */
@Serializable
data class Injury(
    /** As in "because of your left knee". */
    val name: String,
    val location: String?,
    /** Oldest first, one a day, from the day it was logged for. A day without one keeps the last. */
    val ratings: List<Pair<Day, Int>>,
    /** The sports I cut short because of it, and when. */
    val stopped: List<Pair<String, Day>> = emptyList(),
    val cleared: Day? = null,
) {
    /** Since when it has been low enough without a higher rating. Null if it isn't. */
    fun lowSince(rule: InjuryRule): LocalDate? =
        ratings.fold(null as LocalDate?) { found, (day, rating) -> if (rating > rule.healedAtMost) null else found ?: day }

    /** PAIN-4: the day it was low for long enough. It needs a rating on that day or later: no answer heals nothing. */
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
    /** Or chest symptoms. Then I have to be cleared too. */
    val fever: Boolean = false,
    val cleared: Day? = null,
)

/** I stopped for an injury or illness that I haven't logged yet. */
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

/** A break in one sport: from the first missed workout to the day I trained it again, or to today. */
@Serializable
data class Away(val sport: String, val missed: Day, val back: Day) {
    val days get() = daysBetween(missed, back)

    fun isLong(rule: BreakRule) = days > rule.longAfterDays

    /** More than a few days, so it changes the volume. */
    fun isReal(rule: BreakRule) = days > rule.fullVolumeDays

    fun slower(rule: BreakRule): Double = rule.slowerPercentFromDays.filterKeys { it <= days }.values.maxOrNull() ?: 0.0

    /** The table in "Returning from a break". */
    fun stages(rule: BreakRule): List<BreakStage> {
        if (!isReal(rule)) return listOf(BreakStage(sport, back, back.plusDays(days.toLong()), 100.0, easy = true, slower = 0.0))
        val part = if (isLong(rule)) rule.long else rule.medium
        var length = ceil((days * part.stageShare).rounded(2)).toInt()
        if (isLong(rule)) length = minOf(length, checkNotNull(rule.long.stageMaxWeeks) * 7)
        var start = back
        return part.volumePercent.map { percent ->
            val until = start.plusDays(length.toLong())
            // After a long one, hard work waits for the test.
            BreakStage(sport, start, until, percent, isLong(rule) || percent < rule.hardFromVolumePercent, slower(rule)).also { start = until }
        }
    }
}

/** [kind] `hard`: no hard workouts. `growth`: no increases. `test`: no test. [until] is not included. */
data class Span(val kind: String, val sport: String, val start: LocalDate, val until: LocalDate, val reason: String) {
    fun covers(kind: String, sport: String, first: LocalDate, end: LocalDate) =
        this.kind == kind && (this.sport == sport || this.sport == ALL) && start < end && first < until

    companion object {
        const val ALL = "all"
    }
}

/** Part of the way back after a break. */
data class BreakStage(val sport: String, val start: LocalDate, val until: LocalDate, val percent: Double, val easy: Boolean, val slower: Double)
